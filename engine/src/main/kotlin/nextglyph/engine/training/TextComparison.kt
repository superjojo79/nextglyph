package nextglyph.engine.training

import java.text.Normalizer
import java.util.Locale

/**
 * Forme comparée d'un texte : minuscules sans accents, ligatures dépliées, apostrophes et traits d'union retirés,
 * toute autre ponctuation ou suite d'espaces réduite à une espace, sans espace en tête. L'entraînement mesure la
 * frappe des lettres sans correction automatique : ni les majuscules, ni les accents, ni la ponctuation ne comptent.
 *
 * @property text la forme comparée.
 * @property source pour chaque caractère de [text], l'index du caractère d'origine.
 */
class FoldedText private constructor(val text: String, private val source: IntArray) {

    /** Index, dans le texte d'origine, du caractère [index] de [text]. */
    fun sourceOf(index: Int): Int = source[index]

    companion object {
        private const val IGNORED = "'’‘ʼ-‐‑"
        private val MARKS = Regex("\\p{Mn}+")

        fun of(raw: CharSequence): FoldedText {
            val out = StringBuilder()
            val from = ArrayList<Int>(raw.length)
            for (i in raw.indices) {
                if (raw[i] in IGNORED) continue
                val plain = plain(raw[i])
                if (plain.isEmpty()) {
                    if (out.isNotEmpty() && out.last() != ' ' && Character.getType(raw[i]) != Character.NON_SPACING_MARK.toInt()) {
                        out.append(' ')
                        from += i
                    }
                } else {
                    for (c in plain) {
                        out.append(c)
                        from += i
                    }
                }
            }
            return FoldedText(out.toString(), from.toIntArray())
        }

        /** Lettres et chiffres de [c] sans majuscule ni accent ; vide pour tout autre caractère. */
        fun plain(c: Char): String {
            val lower = c.toString().lowercase(Locale.ROOT)
            val expanded = when (lower) {
                "œ" -> "oe"
                "æ" -> "ae"
                else -> MARKS.replace(Normalizer.normalize(lower, Normalizer.Form.NFD), "")
            }
            return expanded.filter { it.isLetterOrDigit() }
        }
    }
}

/** Une opération de l'alignement d'un texte tapé sur le texte attendu. */
enum class EditKind { MATCH, SUBSTITUTION, OMISSION, INSERTION }

/**
 * @property expectedIndex index dans l'attendu, ou -1 pour une insertion.
 * @property typedIndex index dans le tapé ; pour une omission, celui du caractère tapé qui suit.
 */
data class EditStep(val kind: EditKind, val expectedIndex: Int, val typedIndex: Int)

/** Alignement à distance d'édition minimale. */
class Alignment private constructor(val distance: Int, val steps: List<EditStep>) {

    companion object {
        /** Aligne [typed] sur tout [expected]. */
        fun whole(expected: String, typed: String): Alignment = align(expected, typed, prefix = false)

        /**
         * Aligne [typed], une saisie en cours, sur le début de [expected] qui lui ressemble le plus (à égalité, la
         * longueur la plus proche de celle de [typed]) : ce qui reste à taper n'est pas une erreur.
         */
        fun prefix(expected: String, typed: String): Alignment = align(expected, typed, prefix = true)

        private fun align(expected: String, typed: String, prefix: Boolean): Alignment {
            val n = expected.length
            val m = typed.length
            val cost = Array(n + 1) { IntArray(m + 1) }
            for (i in 0..n) cost[i][0] = i
            for (j in 0..m) cost[0][j] = j
            for (i in 1..n) {
                for (j in 1..m) {
                    val diagonal = cost[i - 1][j - 1] + if (expected[i - 1] == typed[j - 1]) 0 else 1
                    cost[i][j] = minOf(diagonal, cost[i - 1][j] + 1, cost[i][j - 1] + 1)
                }
            }
            var end = n
            if (prefix) {
                end = (0..n).minWith(compareBy<Int> { cost[it][m] }.thenBy { kotlin.math.abs(it - m) })
            }
            val steps = ArrayList<EditStep>()
            var i = end
            var j = m
            while (i > 0 || j > 0) {
                val same = i > 0 && j > 0 && expected[i - 1] == typed[j - 1]
                if (i > 0 && j > 0 && cost[i][j] == cost[i - 1][j - 1] + if (same) 0 else 1) {
                    i--
                    j--
                    steps += EditStep(if (same) EditKind.MATCH else EditKind.SUBSTITUTION, i, j)
                } else if (i > 0 && cost[i][j] == cost[i - 1][j] + 1) {
                    i--
                    steps += EditStep(EditKind.OMISSION, i, j)
                } else {
                    j--
                    steps += EditStep(EditKind.INSERTION, -1, j)
                }
            }
            steps.reverse()
            return Alignment(cost[end][m], steps)
        }
    }
}
