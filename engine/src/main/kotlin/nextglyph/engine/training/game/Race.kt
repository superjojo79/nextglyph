package nextglyph.engine.training.game

import nextglyph.engine.stats.TypingStats
import nextglyph.engine.training.FoldedText
import nextglyph.engine.training.SentenceAttempt
import nextglyph.engine.training.TrainingScore
import kotlin.math.roundToInt

/**
 * Une course terminée : la phrase est entièrement juste.
 *
 * @property durationMs de la première lettre à la dernière, sans plafond.
 * @property errors caractères faux effacés ou réparés en route.
 * @property comparedChars caractères de la phrase, plus les faux effacés.
 * @property interrupted vrai après une pause ou une sortie de l'écran : la course ne vaut pas un record.
 * @property netWordMs temps de chaque mot, corrections comprises (temps mesuré divisé par la part de frappes justes).
 */
class RaceResult(
    val durationMs: Long,
    val errors: Int,
    val comparedChars: Int,
    val interrupted: Boolean,
    val netWordMs: List<Int>,
    val score: TrainingScore,
) {
    /** Temps comparé au record : à phrase égale, l'ordre inverse de la vitesse nette. */
    val netMs: Long get() = netWordMs.sumOf { it.toLong() }

    val errorRate: Double get() = errors.toDouble() / comparedChars
}

/**
 * Course contre la montre sur une phrase : le temps part au premier caractère qui compte et s'arrête quand le texte est celui de
 * la phrase (majuscules, accents et ponctuation ignorés, comme à l'entraînement). Ne garde que des instants en
 * mémoire ; rien n'est appris. Socle des jeux (#108 à #110).
 *
 * @param clock horloge monotone, en millisecondes.
 * @throws IllegalArgumentException si la phrase n'a aucun mot ou en a plus de [MAX_WORDS].
 */
class Race(sentence: String, private val clock: () -> Long) {

    private val target = FoldedText.of(sentence).text.trimEnd()

    // Fin (exclue) de chaque mot dans la forme comparée.
    private val ends: IntArray

    /** Mesure du texte : fautes corrigées et insertions en bloc. */
    val attempt = SentenceAttempt(sentence, clock)

    init {
        val words = target.split(' ')
        require(target.isNotEmpty() && words.size <= MAX_WORDS) { "Une course porte sur 1 à $MAX_WORDS mots : « $sentence »." }
        var end = -1
        ends = IntArray(words.size) { i ->
            end += words[i].length + 1
            end
        }
    }

    private val marks = LongArray(ends.size) { NOT_TYPED }
    private var startedAt: Long? = null
    private var lastAt = 0L
    private var typedLength = 0

    /** Vrai après une pause de plus de 5 s entre deux changements, ou un appel à [interrupt]. */
    var interrupted: Boolean = false
        private set

    /** Vrai quand la phrase est juste : la course est finie, le texte n'est plus suivi. */
    var complete: Boolean = false
        private set

    val wordCount: Int get() = ends.size

    /** Mots justes depuis le début de la phrase. */
    val wordsDone: Int get() = marks.count { it != NOT_TYPED }

    /** Vrai si le texte est aussi long que la phrase sans lui être égal : il reste une faute à corriger. */
    val mistaken: Boolean get() = !complete && typedLength >= target.length

    val started: Boolean get() = startedAt != null

    /** Temps écoulé depuis la première lettre, figé à l'arrivée. */
    val elapsedMs: Long
        get() {
            val start = startedAt ?: return 0
            return (if (complete) lastAt else clock()) - start
        }

    /** La course ne vaudra pas de record (écran quitté en route). */
    fun interrupt() {
        if (started && !complete) interrupted = true
    }

    /** Nouveau contenu du champ. */
    fun onText(text: String) {
        if (complete || text == attempt.text) return
        attempt.onText(text)
        val typed = FoldedText.of(text).text
        // Une ponctuation ou une espace seule ne lance pas le chronomètre : elle ne compte dans aucun mot.
        if (startedAt == null && typed.isBlank()) return
        val now = clock()
        if (startedAt == null) startedAt = now else if (now - lastAt > TypingStats.PAUSE_MS) interrupted = true
        lastAt = now
        typedLength = typed.trimEnd().length
        for ((i, end) in ends.withIndex()) {
            val right = typed.length >= end && typed.regionMatches(0, target, 0, end) && (typed.length == end || typed[end] == ' ')
            if (!right) marks[i] = NOT_TYPED else if (marks[i] == NOT_TYPED) marks[i] = now
        }
        complete = typed.trimEnd() == target && !attempt.bulkInserted
    }

    /** La course terminée, ou `null` tant que la phrase n'est pas juste. */
    fun result(): RaceResult? {
        if (!complete) return null
        val outcome = checkNotNull(attempt.finish())
        val start = checkNotNull(startedAt)
        val penalty = outcome.comparedChars.toDouble() / (outcome.comparedChars - outcome.errors)
        var previous = start
        val netWordMs = marks.map { mark ->
            val ms = ((mark - previous) * penalty).coerceAtMost(MAX_WORD_MS.toDouble()).roundToInt()
            previous = mark
            ms
        }
        val duration = lastAt - start
        // La première lettre lance le chronomètre : elle n'entre pas dans la vitesse, comme à l'entraînement.
        val speed = if (duration == 0L) 0.0 else (target.length - 1) / CHARS_PER_WORD / (duration / MS_PER_MINUTE)
        return RaceResult(
            durationMs = duration,
            errors = outcome.errors,
            comparedChars = outcome.comparedChars,
            interrupted = interrupted,
            netWordMs = netWordMs,
            score = TrainingScore(speed, outcome.errors.toDouble() / outcome.comparedChars),
        )
    }

    companion object {
        const val MAX_WORDS = 64
        const val MAX_WORD_MS = 600_000
        private const val NOT_TYPED = -1L
        private const val CHARS_PER_WORD = 5.0
        private const val MS_PER_MINUTE = 60_000.0
    }
}

/** Le record rejoué : [wordMs] donne le temps de chacun de ses mots. */
class Ghost(val wordMs: List<Int>) {

    val totalMs: Long = wordMs.sumOf { it.toLong() }

    /** Mots que le record avait finis après [elapsedMs]. */
    fun wordsAt(elapsedMs: Long): Int {
        var end = 0L
        return wordMs.takeWhile {
            end += it
            end <= elapsedMs
        }.size
    }

    /** Avancement du record de 0 à 1, chaque mot comptant autant, au rythme propre à chacun. */
    fun progressAt(elapsedMs: Long): Double {
        val elapsed = elapsedMs.coerceAtLeast(0)
        val done = wordsAt(elapsed)
        if (done == wordMs.size) return 1.0
        // Le mot en cours a un temps non nul : sinon il serait déjà compté.
        val before = wordMs.take(done).sumOf { it.toLong() }
        val within = (elapsed - before).toDouble() / wordMs[done]
        return (done + within) / wordMs.size
    }
}
