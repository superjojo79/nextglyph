package nextglyph.engine.training

import nextglyph.engine.extreme.ExtremeTapInfo
import nextglyph.engine.extreme.TapCells
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.session.TapOffset
import nextglyph.engine.stats.TypingStats

/**
 * Une frappe de lettre publiée par le clavier dans un champ d'entraînement : position, lettre **réellement décodée** et,
 * en mode extrême, si elle est informative (règles d'apprentissage du §5.15). Elle ne vit qu'en mémoire, le temps de
 * la phrase.
 */
class TrainingTap(val cells: TapCells, val x: Float, val y: Float, val decoded: Char, val informative: Boolean) {
    companion object {
        /** Frappe du mode extrême. */
        fun extreme(tap: ExtremeTapInfo): TrainingTap = TrainingTap(tap.cells, tap.x, tap.y, tap.decoded, tap.informative)

        /** Frappe sur le clavier normal : toutes les frappes de lettres renseignent. */
        fun normal(cells: KeyCells, x: Float, y: Float, decoded: Char): TrainingTap = TrainingTap(cells, x, y, decoded, true)
    }
}

/** Cases des lettres du clavier normal dans la géométrie au repos [geometry]. */
class KeyCells(val geometry: KeyboardGeometry) : TapCells {
    override fun offsetOf(letter: Char, x: Float, y: Float): TapOffset? {
        val rect = geometry.rows.asSequence().flatten()
            .firstOrNull { it.key.kind == KeyKind.LETTER && it.key.label.singleOrNull() == letter } ?: return null
        return TapOffset.of(x, y, rect)
    }
}

/** Mot attendu (forme comparée) et frappes du mot tapé à la même longueur, `null` pour une lettre sans frappe. */
class CalibrationWord(val expected: String, val taps: List<TrainingTap?>)

/**
 * Mesure d'une phrase recopiée. Ne garde que des nombres, sauf [words], qui sert à la calibration puis est oublié.
 *
 * @property typedChars caractères du texte final, sans dépasser le texte comparé augmenté de la ponctuation de la phrase.
 * @property durationMs de la première frappe à la dernière modification, chaque intervalle plafonné à 5 s.
 * @property errors caractères faux restés dans le texte, plus ceux qui ont été effacés.
 * @property comparedChars base de la part d'erreurs : caractères attendus, plus les faux effacés.
 * @property letterAttempts par lettre attendue `a`–`z` : nombre de fois où elle a été tapée, ou aurait dû l'être.
 * @property letterMisses par lettre attendue : nombre de fois où elle a été manquée, corrigée ou non.
 */
class AttemptOutcome(
    val typedChars: Int,
    val durationMs: Long,
    val errors: Int,
    val comparedChars: Int,
    val letterAttempts: IntArray,
    val letterMisses: IntArray,
    val words: List<CalibrationWord>,
)

/**
 * Recopie d'une phrase : suit le texte du champ à chaque changement, avec les frappes que le clavier publie. Rien n'est
 * forcé vers la phrase attendue ; elle ne sert qu'à compter et à étiqueter.
 *
 * @param clock horloge monotone, en millisecondes.
 */
class SentenceAttempt(expected: String, private val clock: () -> Long) {

    private val expectedText = FoldedText.of(expected).text.trimEnd()

    // Ce que la phrase compte en plus de sa forme comparée : ponctuation, apostrophes, traits d'union.
    private val punctuation = (expected.trim().length - expectedText.length).coerceAtLeast(0)

    /** Dernier texte reçu. */
    var text: String = ""
        private set

    private val charTaps = ArrayList<TrainingTap?>()
    private val pending = ArrayDeque<TrainingTap>()
    private var lastAt: Long? = null
    private var activeMs = 0L
    private var corrected = 0

    // Fautes apparues en effaçant des lettres justes au milieu du texte : les réparer n'est pas corriger.
    private var excused = 0
    private val attempts = IntArray(LETTERS)
    private val misses = IntArray(LETTERS)

    /**
     * Vrai dès qu'un changement a inséré d'un coup au moins deux lettres ou chiffres (collage, glisser-déposer,
     * remplissage) : le clavier, sans correction ni complétion dans ce champ, n'en ajoute jamais qu'un. La phrase ne
     * donne alors aucune mesure.
     */
    var bulkInserted: Boolean = false
        private set

    /** Vrai si moins de la moitié de la phrase est tapée : la mesurer ferait disparaître ses erreurs de la séance. */
    val incomplete: Boolean get() = FoldedText.of(text).text.trimEnd().length * 2 < expectedText.length

    /** Vrai dès la première frappe : le chronomètre tourne. */
    val started: Boolean get() = lastAt != null

    /** Frappe annoncée par le clavier, avant le texte qu'elle produit. */
    fun onTap(tap: TrainingTap) {
        if (lastAt == null) lastAt = clock()
        pending.addLast(tap)
        while (pending.size > MAX_PENDING) pending.removeFirst()
    }

    /** Nouveau contenu du champ. */
    fun onText(next: String) {
        if (next == text) return
        tick()
        val common = minOf(text.length, next.length)
        var head = 0
        while (head < common && text[head] == next[head]) head++
        var tail = 0
        while (tail < common - head && text[text.lastIndex - tail] == next[next.lastIndex - tail]) tail++
        val inserted = next.substring(head, next.length - tail)
        if (inserted.count(Char::isLetterOrDigit) >= BULK) bulkInserted = true
        countCorrections(next, deletion = inserted.isEmpty())
        // Les caractères d'avant et d'après la zone modifiée gardent leur frappe.
        val rest = charTaps.takeLast(tail)
        charTaps.subList(head, charTaps.size).clear()
        for (c in inserted) charTaps += takeTap(c)
        charTaps.addAll(rest)
        text = next
    }

    /** Ajoute au temps de frappe l'intervalle écoulé, plafonné : une pause n'est pas de la saisie (§15.4). */
    private fun tick() {
        val now = clock()
        activeMs += minOf(now - (lastAt ?: now), TypingStats.PAUSE_MS)
        lastAt = now
    }

    /** La frappe qui a produit [c], si elle est en attente ; les frappes plus anciennes, restées sans effet, sont oubliées. */
    private fun takeTap(c: Char): TrainingTap? {
        val letter = FoldedText.plain(c).singleOrNull() ?: return null
        val index = pending.indexOfFirst { it.decoded == letter }
        if (index < 0) return null
        repeat(index) { pending.removeFirst() }
        return pending.removeFirst()
    }

    /**
     * Fautes que ce changement fait disparaître, effacées ou réparées au curseur : elles comptent comme erreurs, même
     * corrigées. C'est la baisse de la distance au début de la phrase attendue qui est comptée, pour qu'une lettre
     * insérée au milieu ne fasse pas recompter les fautes qui la suivent.
     */
    private fun countCorrections(next: String, deletion: Boolean) {
        val before = typedSoFar(text)
        val after = typedSoFar(next)
        val change = after.distance - before.distance
        if (change > 0 && deletion) excused += change
        if (change >= 0) return
        val forgiven = minOf(excused, -change)
        excused -= forgiven
        val fixed = -change - forgiven
        corrected += fixed
        val remaining = after.steps.filter { it.kind != EditKind.MATCH }.map { it.expectedIndex }.toSet()
        before.steps
            .filter { it.kind != EditKind.MATCH && it.expectedIndex >= 0 && it.expectedIndex !in remaining }
            .take(fixed)
            .forEach { countMiss(it.expectedIndex) }
    }

    private fun typedSoFar(raw: String): Alignment = Alignment.prefix(expectedText, FoldedText.of(raw).text.trimEnd())

    private fun countMiss(expectedIndex: Int) {
        val letter = expectedText[expectedIndex]
        if (letter !in 'a'..'z') return
        attempts[letter - 'a']++
        misses[letter - 'a']++
    }
    /** Mesure de la phrase telle qu'elle est ; `null` si rien n'a été tapé ou si du texte a été inséré en bloc. */
    fun finish(): AttemptOutcome? {
        if (bulkInserted) return null
        val folded = FoldedText.of(text)
        val typed = folded.text.trimEnd()
        if (typed.isEmpty()) return null
        val alignment = Alignment.whole(expectedText, typed)
        val letterAttempts = attempts.copyOf()
        val letterMisses = misses.copyOf()
        for (step in alignment.steps) {
            if (step.expectedIndex < 0) continue
            val letter = expectedText[step.expectedIndex]
            if (letter !in 'a'..'z') continue
            letterAttempts[letter - 'a']++
            if (step.kind != EditKind.MATCH) letterMisses[letter - 'a']++
        }
        return AttemptOutcome(
            // La ponctuation et les espaces répétées, ignorées par la comparaison, n'ajoutent pas de vitesse.
            typedChars = minOf(text.trim().length, typed.length + punctuation),
            durationMs = activeMs,
            errors = alignment.distance + corrected,
            comparedChars = expectedText.length + corrected,
            letterAttempts = letterAttempts,
            letterMisses = letterMisses,
            words = calibrationWords(folded, typed),
        )
    }

    /** Aligne les mots tapés sur les mots attendus et ne garde que les paires de même longueur. */
    private fun calibrationWords(folded: FoldedText, typed: String): List<CalibrationWord> {
        val expected = expectedText.split(' ')
        val words = ArrayList<IntRange>()
        var from = 0
        for (word in typed.split(' ')) {
            words += from until from + word.length
            from += word.length + 1
        }
        return pairs(expected, words.map { typed.substring(it) }).mapNotNull { (e, t) ->
            val range = words[t]
            if (expected[e].length != range.last - range.first + 1) return@mapNotNull null
            CalibrationWord(expected[e], range.map { charTaps[folded.sourceOf(it)] })
        }
    }

    /** Paires (mot attendu, mot tapé) d'un alignement de coût minimal : un mot sauté ou ajouté ne décale pas les autres. */
    private fun pairs(expected: List<String>, typed: List<String>): List<Pair<Int, Int>> {
        fun difference(e: Int, t: Int): Double =
            Alignment.whole(expected[e], typed[t]).distance.toDouble() / maxOf(expected[e].length, typed[t].length, 1)

        val cost = Array(expected.size + 1) { DoubleArray(typed.size + 1) }
        for (i in 0..expected.size) cost[i][0] = i.toDouble()
        for (j in 0..typed.size) cost[0][j] = j.toDouble()
        for (i in 1..expected.size) {
            for (j in 1..typed.size) {
                cost[i][j] = minOf(cost[i - 1][j - 1] + difference(i - 1, j - 1), cost[i - 1][j] + 1, cost[i][j - 1] + 1)
            }
        }
        val pairs = ArrayList<Pair<Int, Int>>()
        var i = expected.size
        var j = typed.size
        while (i > 0 && j > 0) {
            if (cost[i][j] == cost[i - 1][j - 1] + difference(i - 1, j - 1)) {
                pairs += --i to --j
            } else if (cost[i][j] == cost[i - 1][j] + 1) {
                i--
            } else {
                j--
            }
        }
        return pairs.asReversed()
    }

    private companion object {
        const val LETTERS = 26
        const val BULK = 2
        const val MAX_PENDING = 32
    }
}
