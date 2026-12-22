package nextglyph.tools.analysis.glide

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GlideStatisticsTest {

    private fun outcome(session: String, rank: Int, target: String = "mot", top: String? = "mot") =
        GlideOutcome(GlideSample(session, target, null, emptyList(), true), rank, rank, top, false)

    private val mixed = List(10) { outcome("a", 1) } + List(10) { outcome("b", 0) } + List(4) { outcome("c", if (it < 3) 1 else 0) }

    private fun proportion(outcomes: List<GlideOutcome>, seed: Long = 1) =
        GlideStatistics.proportion(outcomes, 1_000, seed) { it.contextRank == 1 }

    @Nested
    inner class HappyPath {
        @Test
        fun `la proportion porte sur les saisies et l'intervalle sur les sessions`() {
            val result = proportion(mixed)

            assertThat(result.value).isEqualTo(13.0 / 24)
            assertThat(result.count).isEqualTo(24)
            // Trois sessions seulement : des tirages « tout b » ou « tout a » sont dans les 2,5 % extrêmes.
            assertThat(result.low).isZero()
            assertThat(result.high).isEqualTo(1.0)
        }

        @Test
        fun `la même graine redonne le même intervalle`() {
            val outcomes = (0 until 200).map { outcome("s${it % 20}", if (it % 7 == 0 || it % 20 < 5) 0 else 1) }

            assertThat(proportion(outcomes)).isEqualTo(proportion(outcomes))
            assertThat(proportion(outcomes.reversed())).isEqualTo(proportion(outcomes))
            val result = proportion(outcomes)
            assertThat(result.low).isLessThan(result.value)
            assertThat(result.high).isGreaterThan(result.value)
        }

        @Test
        fun `donne le top-1 trié des sessions assez grandes`() {
            assertThat(GlideStatistics.perSession(mixed, 10)).containsExactly(0.0, 1.0)
            assertThat(GlideStatistics.perSession(mixed, 4)).containsExactly(0.0, 0.75, 1.0)
        }

        @Test
        fun `les confusions sont agrégées et triées`() {
            val outcomes = List(3) { outcome("a", 2, "b", "c") } + List(4) { outcome("b", 0, "d", "e") } +
                List(3) { outcome("c", 0, "a", "z") } + List(3) { outcome("c", 0, "a", "y") } +
                List(2) { outcome("c", 0, "f", "g") } + List(5) { outcome("c", 1, "h", "h") } + List(5) { outcome("c", 0, "i", null) }

            assertThat(GlideStatistics.confusions(outcomes, 3))
                .containsExactly(("d" to "e") to 4, ("a" to "y") to 3, ("a" to "z") to 3, ("b" to "c") to 3)
        }

        @Test
        fun `la part est nulle sans saisie et compte les seules saisies justes`() {
            val outcomes = listOf(1, 0, 3).map { GlideOutcome(GlideSample("s", "mot", null, emptyList(), true), it, it, null, false) }

            assertThat(GlideStatistics.share(outcomes) { it.rank == 1 }).isEqualTo(1.0 / 3)
            assertThat(GlideStatistics.share(emptyList()) { true }).isZero()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse un quantile sans valeur ou hors bornes et aucun tirage`() {
            assertThatThrownBy { GlideStatistics.quantile(DoubleArray(0), 0.5) }.hasMessageContaining("Aucune")
            assertThatThrownBy { GlideStatistics.quantile(doubleArrayOf(1.0), 1.5) }.hasMessageContaining("quantile")
            assertThatThrownBy { GlideStatistics.proportion(mixed, 0, 1) { true } }.hasMessageContaining("tirage")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les quantiles extrêmes sont le minimum et le maximum`() {
            val values = doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0)

            assertThat(listOf(0.0, 0.5, 1.0).map { GlideStatistics.quantile(values, it) }).containsExactly(1.0, 3.0, 5.0)
        }

        @Test
        fun `aucune saisie donne une proportion vide`() {
            assertThat(proportion(emptyList())).isEqualTo(Proportion(0.0, 0.0, 0.0, 0))
        }

        @Test
        fun `une seule session a un intervalle réduit à sa valeur`() {
            val result = proportion(List(4) { outcome("a", if (it == 0) 0 else 1) })

            assertThat(listOf(result.value, result.low, result.high)).containsOnly(0.75)
        }
    }
}
