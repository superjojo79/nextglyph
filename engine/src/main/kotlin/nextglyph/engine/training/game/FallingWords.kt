package nextglyph.engine.training.game

import nextglyph.engine.training.FoldedText
import nextglyph.engine.training.TrainingSentence
import java.util.Locale
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Un mot à faire tomber.
 *
 * @property shown tel qu'il s'affiche, en minuscules avec ses accents.
 * @property typed les lettres à taper : sans accents, de `a` à `z`.
 */
data class PoolWord(val shown: String, val typed: String) {
    /** Nombre de caractères de [shown] couverts par [letters] lettres tapées (« œ » en vaut deux). */
    fun shownLength(letters: Int): Int {
        var covered = 0
        var length = 0
        while (length < shown.length && covered < letters) {
            covered += FoldedText.plain(shown[length]).length
            length++
        }
        return length
    }
}
/** Les mots du jeu « mots qui tombent » (#109), tirés des seules phrases du projet. */
object WordPool {
    const val MIN_LETTERS: Int = 3
    const val MAX_LETTERS: Int = 8

    /** Une apostrophe ou un trait d'union reste dans son mot, qui est alors écarté. */
    private val SEPARATORS = Regex("[^\\p{L}\\p{M}\\p{N}'’ʼ\\-‐‑]+")
    private const val JOINERS = "'’ʼ-‐‑"

    /**
     * Les mots de 3 à 8 lettres, sans doublon, dans l'ordre des phrases. Sont écartés les mots à apostrophe ou trait
     * d'union, ceux qui ont un chiffre, et les noms propres reconnaissables (majuscule ailleurs qu'en début de phrase).
     */
    fun of(sentences: List<TrainingSentence>): List<PoolWord> {
        val words = LinkedHashMap<String, PoolWord>()
        for (sentence in sentences) {
            val tokens = sentence.text.split(SEPARATORS).filter { it.isNotEmpty() }
            tokens.forEachIndexed { index, token ->
                if (token.any { it in JOINERS }) return@forEachIndexed
                if (index > 0 && token.first().isUpperCase()) return@forEachIndexed
                val typed = token.map(FoldedText::plain).joinToString("")
                if (typed.length !in MIN_LETTERS..MAX_LETTERS || typed.any { it !in 'a'..'z' }) return@forEachIndexed
                words.getOrPut(typed) { PoolWord(token.lowercase(Locale.ROOT), typed) }
            }
        }
        return words.values.toList()
    }
}

/**
 * Tirage des mots, avec une graine injectée. Les mots aux lettres rares (dans le lot) sortent plus souvent : ce sont
 * les cases de la grille qu'on apprend le moins en tapant des phrases.
 */
class WordDraw(private val pool: List<PoolWord>, private val random: Random) {

    private val weights: DoubleArray
    private val recent = ArrayList<PoolWord>(RECENT + 1)

    init {
        val counts = IntArray(Char.MAX_VALUE.code.coerceAtMost(LAST_LETTER) + 1)
        var total = 0
        for (word in pool) {
            for (c in word.typed) {
                counts[c.code]++
                total++
            }
        }
        // Moyenne des raretés des lettres ; la racine modère le biais, pour que quelques mots ne reviennent pas sans cesse.
        weights = DoubleArray(pool.size) { i ->
            val typed = pool[i].typed
            typed.sumOf { sqrt(total.toDouble() / counts[it.code]) } / typed.length
        }
    }

    /**
     * Un mot dont la première lettre n'est celle d'aucun des mots [busy] : la cible d'une frappe reste claire. Les
     * derniers mots tirés sont évités tant qu'il en reste d'autres. `null` s'il n'y en a aucun.
     */
    fun next(busy: List<FallingWord>): PoolWord? {
        val word = pick(busy, avoidRecent = true) ?: pick(busy, avoidRecent = false) ?: return null
        recent.add(word)
        if (recent.size > RECENT) recent.removeAt(0)
        return word
    }

    // Sans liste intermédiaire : appelé depuis la boucle de jeu.
    private fun pick(busy: List<FallingWord>, avoidRecent: Boolean): PoolWord? {
        var total = 0.0
        for (i in pool.indices) if (eligible(pool[i], busy, avoidRecent)) total += weights[i]
        if (total <= 0.0) return null
        var left = random.nextDouble() * total
        var last: PoolWord? = null
        for (i in pool.indices) {
            if (!eligible(pool[i], busy, avoidRecent)) continue
            last = pool[i]
            left -= weights[i]
            if (left < 0.0) break
        }
        return last
    }

    private fun eligible(word: PoolWord, busy: List<FallingWord>, avoidRecent: Boolean): Boolean {
        if (avoidRecent && word in recent) return false
        for (i in busy.indices) if (busy[i].word.typed[0] == word.typed[0]) return false
        return true
    }

    private companion object {
        const val RECENT = 8
        const val LAST_LETTER = 'z'.code
    }
}
