package nextglyph.tools.analysis.glide

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.exp
import kotlin.math.ln

class GlideColumnsTest {

    /** Trois points, deux touches ; chaque ligne : blanc, touche 0, touche 1. */
    private val rows = listOf(
        doubleArrayOf(0.2, 0.7, 0.1),
        doubleArrayOf(0.5, 0.2, 0.3),
        doubleArrayOf(0.1, 0.3, 0.6),
    )

    private fun columns(bonus: Double = 0.0, rows: List<DoubleArray> = this.rows) =
        LearnedColumns(rows.map { row -> DoubleArray(row.size) { ln(row[it]) } }, bonus)

    /** Somme de tous les alignements de [keys] sur les points `0..last`, par énumération. */
    private fun enumerate(keys: List<Int>, last: Int): Double {
        var total = 0.0
        fun walk(t: Int, path: List<Int>, p: Double) {
            if (t > last) {
                val read = path.filterIndexed { i, s -> s != 0 && (i == 0 || path[i - 1] != s) }.map { it - 1 }
                if (read == keys) total += p
                return
            }
            for (s in rows[t].indices) walk(t + 1, path + s, p * rows[t][s])
        }
        walk(0, emptyList(), 1.0)
        return total
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `chaque colonne est la somme de tous les alignements`() {
            val columns = columns()

            val first = columns.first(0)
            val second = columns.extend(first, 0, 1)
            val third = columns.extend(second, 1, 0)

            for (t in rows.indices) {
                assertThat(first[t]).isCloseTo(enumerate(listOf(0), t), offset(1e-12))
                assertThat(second[t]).isCloseTo(enumerate(listOf(0, 1), t), offset(1e-12))
                assertThat(third[t]).isCloseTo(enumerate(listOf(0, 1, 0), t), offset(1e-12))
            }
        }

        @Test
        fun `le coût est pris au dernier point et le plancher au meilleur`() {
            val column = doubleArrayOf(0.1, 0.5, 0.25)

            assertThat(columns().cost(column)).isCloseTo(-ln(0.25), offset(1e-12))
            assertThat(columns().floor(column)).isCloseTo(-ln(0.5), offset(1e-12))
        }

        @Test
        fun `le bonus est retiré à chaque touche après la première`() {
            val plain = columns()
            val favoured = columns(bonus = 0.7)

            assertThat(favoured.first(0)).containsExactly(plain.first(0), offset(1e-12))
            val gain = exp(0.7)
            val expected = plain.extend(plain.first(0), 0, 1).map { it * gain }.toDoubleArray()
            assertThat(favoured.extend(favoured.first(0), 0, 1)).containsExactly(expected, offset(1e-12))
        }

        @Test
        fun `le décodeur propose le mot que lit le modèle`() {
            val set = GlideFixtures.set("en", "as" to 10L, "hello" to 10L, "help" to 10L)
            val network = GlideNetwork.load(GlideFixtures.tinyModel())
            val trace = GlideFixtures.ideal("help")
            val decoder = GlideDecoder(set, GlideFixtures.layout, GlideConfig(startRadius = 20.0, endRadius = 20.0, margin = 1e3), network = network)

            val found = decoder.decode(trace).associateBy { it.key }

            val columns = LearnedColumns(network.logProbabilities(trace, List(26) { GlideFixtures.layout.centre(it) }), GlideConfig().keyBonus)
            val expected = columns.cost(columns.extend(columns.first(0), 0, 's' - 'a'))
            assertThat(found.getValue("as").spatial).isCloseTo(expected, offset(1e-9))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une touche impossible a un coût infini`() {
            val columns = columns(rows = listOf(doubleArrayOf(0.5, 0.5, 0.0), doubleArrayOf(0.5, 0.5, 0.0)))

            assertThat(columns.cost(columns.first(1))).isEqualTo(Double.POSITIVE_INFINITY)
            assertThat(columns.floor(columns.first(1))).isEqualTo(Double.POSITIVE_INFINITY)
        }

        @Test
        fun `une touche hors de la disposition est refusée`() {
            assertThatThrownBy { columns().first(2) }.isInstanceOf(IndexOutOfBoundsException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une touche répétée garde la même colonne`() {
            val first = columns().first(1)

            assertThat(columns().extend(first, 1, 1)).isSameAs(first)
        }

        @Test
        fun `un mot plus long que le tracé est impossible`() {
            val columns = columns()
            var column = columns.first(0)
            for ((a, b) in listOf(0 to 1, 1 to 0, 0 to 1)) column = columns.extend(column, a, b)

            assertThat(column).containsOnly(0.0)
        }
    }
}
