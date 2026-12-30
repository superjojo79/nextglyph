package nextglyph.engine.training.game

import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.training.FoldedText
import java.text.Normalizer
import java.util.Locale

enum class DictationVerdict {
    /** Écrit comme attendu. */
    EXACT,

    /** Juste aux accents (ou ligatures) près : accepté, la bonne orthographe est montrée. */
    ACCENTS,
    WRONG,
    SKIPPED,
}

/** La réponse donnée à un mot. Ne vit que le temps de la séance. */
class DictationAnswer(val item: DictationItem, val typed: String, val verdict: DictationVerdict, val points: Int) {
    val correct: Boolean get() = verdict == DictationVerdict.EXACT || verdict == DictationVerdict.ACCENTS
}

/** Ce qu'une modification du champ a fait. */
enum class DictationTyped {
    /** La saisie continue. */
    NOTHING,

    /** Plusieurs lettres d'un coup : ce n'est pas de la frappe. */
    BULK,

    /** Une espace a validé le mot. */
    ANSWERED,

    /** En pause ou séance finie. */
    IGNORED,
}

/**
 * Une séance de dictée (#110) : un mot après l'autre, validé par une espace ou Entrée. Le chronomètre d'un mot part
 * quand la voix l'a dit une première fois ou que son écoute est coupée ([startClock], [heard]), jamais à volume nul,
 * et s'arrête en pause. Un mot dont le chronomètre n'est pas parti n'a pas de bonus. Sans Android ni horloge système.
 *
 * Non thread-safe : fil de l'interface.
 *
 * @param spellings graphies américaines et britanniques, admises toutes les deux ; `null` hors de l'anglais.
 * @param clock horloge monotone, en millisecondes.
 */
class DictationSession(
    val items: List<DictationItem>,
    private val spellings: SpellingVariants? = null,
    private val clock: () -> Long,
) {

    private val given = ArrayList<DictationAnswer>(items.size)
    val answers: List<DictationAnswer> get() = given

    var score: Int = 0
        private set

    /** Saisie du mot en cours. */
    var input: String = ""
        private set

    /** Vrai une fois le mot en cours entendu en entier : il n'est plus redit de lui-même. */
    var heard: Boolean = false
        private set

    /** Vrai une fois le chronomètre du mot en cours parti, même s'il est arrêté par une pause. */
    private var timed = false

    var paused: Boolean = false
        private set

    private var spentMs = 0L
    private var since: Long? = null

    /** Rang du mot en cours, à partir de 0. */
    val index: Int get() = given.size

    val over: Boolean get() = index >= items.size

    val current: DictationItem? get() = items.getOrNull(index)

    val correct: Int get() = given.count { it.correct }

    init {
        require(items.isNotEmpty()) { "Aucun mot à dicter." }
    }

    /** La voix a fini de dire le mot de rang [rank] et sa phrase. Sans effet s'il n'était pas [audible] (volume nul). */
    fun heard(rank: Int, audible: Boolean = true) {
        if (rank != index || over || !audible) return
        heard = true
        startClock(rank)
    }

    /**
     * Le mot de rang [rank] a été dit une première fois, ou son écoute a été coupée : le chronomètre part, sinon
     * « Réécouter » avant la fin donnerait un temps illimité. Une fois par mot, et pas à volume nul.
     */
    fun startClock(rank: Int, audible: Boolean = true) {
        if (rank != index || over || timed || !audible) return
        timed = true
        if (!paused) since = clock()
    }

    fun pause() {
        spentMs = elapsed()
        since = null
        paused = true
    }

    fun resume() {
        paused = false
        if (timed && since == null) since = clock()
    }

    /** Le contenu du champ vient de changer. */
    fun type(raw: String): DictationTyped {
        if (over || paused) {
            input = ""
            return DictationTyped.IGNORED
        }
        if (raw.isBlank()) {
            input = ""
            return DictationTyped.NOTHING
        }
        if (raw.count(Char::isLetterOrDigit) - input.count(Char::isLetterOrDigit) > 1) {
            input = ""
            return DictationTyped.BULK
        }
        input = raw
        if (!raw.last().isWhitespace()) return DictationTyped.NOTHING
        submit()
        return DictationTyped.ANSWERED
    }

    /** Valide la saisie (Entrée) ; faux si elle est vide. */
    fun submit(): Boolean {
        val item = current ?: return false
        val typed = input.trim()
        if (paused || typed.isEmpty()) return false
        val verdict = judge(item, typed)
        val points = if (verdict == DictationVerdict.EXACT || verdict == DictationVerdict.ACCENTS) points(item) else 0
        answer(DictationAnswer(item, typed, verdict, points))
        return true
    }

    /** Passe le mot en cours. */
    fun skip(): Boolean {
        val item = current ?: return false
        if (paused) return false
        answer(DictationAnswer(item, "", DictationVerdict.SKIPPED, 0))
        return true
    }

    private fun answer(answer: DictationAnswer) {
        given += answer
        score += answer.points
        input = ""
        heard = false
        timed = false
        spentMs = 0
        since = null
    }

    private fun elapsed(): Long = spentMs + (since?.let { clock() - it } ?: 0L)

    /** Les graphies admises d'un mot : celle de la phrase, et l'américaine ou la britannique si elle diffère. */
    private fun accepted(word: String): List<String> =
        listOfNotNull(word, spellings?.toAmerican(word), spellings?.localize(word)).distinct()

    private fun judge(item: DictationItem, typed: String): DictationVerdict {
        val folded = FoldedText.of(typed).text.trim()
        val matches = accepted(item.word).filter { FoldedText.of(it).text.trim() == folded }
        return when {
            matches.isEmpty() -> DictationVerdict.WRONG
            matches.any { spelled(it) == spelled(typed) } -> DictationVerdict.EXACT
            else -> DictationVerdict.ACCENTS
        }
    }

    private fun spelled(word: String): String = Normalizer.normalize(word.lowercase(Locale.ROOT), Normalizer.Form.NFC)

    /** 100 points, plus jusqu'à 100 de rapidité : rien au-delà de 2 s et 0,8 s par lettre après la prononciation. */
    private fun points(item: DictationItem): Int {
        // Mot jamais dit (volume nul, voix en panne) : aucun temps à mesurer, donc aucune rapidité à récompenser.
        if (!timed) return POINTS.toInt()
        val allowed = BASE_MS + LETTER_MS * item.typed.length
        val bonus = (POINTS * (allowed - elapsed()) / allowed).coerceIn(0L, POINTS)
        return (POINTS + bonus).toInt()
    }

    private companion object {
        const val POINTS = 100L
        const val BASE_MS = 2000L
        const val LETTER_MS = 800L
    }
}
