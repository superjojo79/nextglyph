package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.Point
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GlideEvaluationTest {

    private val set = GlideFixtures.set("en", "as" to 100L, "ass" to 10L, "hello" to 50L)
    private val model = GlideFixtures.model("big ass", "big ass")
    private val evaluation = GlideEvaluation(set, GlideFixtures.layout, model, GlideFixtures.config())

    private fun clock(vararg steps: Long): () -> Long {
        var now = 0L
        var calls = 0
        return {
            if (calls % 2 == 1) now += steps[(calls / 2) % steps.size]
            calls++
            now
        }
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `donne le rang sans et avec contexte, dans l'ordre des saisies`() {
            val samples = listOf(GlideFixtures.sample("ass", previous = "big"), GlideFixtures.sample("hello"), GlideFixtures.sample("as"))

            val outcomes = evaluation.evaluate(samples)

            assertThat(outcomes.map { it.sample.target }).containsExactly("ass", "hello", "as")
            assertThat(outcomes.map { it.rank }).containsExactly(2, 1, 1)
            assertThat(outcomes.map { it.contextRank }).containsExactly(1, 1, 1)
            assertThat(outcomes.map { it.contextTop }).containsExactly("ass", "hello", "as")
            assertThat(outcomes.map { it.exhausted }).containsOnly(false)
        }

        @Test
        fun `sans modèle le contexte ne change rien`() {
            val plain = GlideEvaluation(set, GlideFixtures.layout, null, GlideFixtures.config())

            val outcome = plain.evaluate(listOf(GlideFixtures.sample("ass", previous = "big"))).single()

            assertThat(outcome.contextRank).isEqualTo(2)
        }

        @Test
        fun `la latence écarte l'échauffement et rend médiane et p95`() {
            val latency = evaluation.latency(listOf(GlideFixtures.sample("as")), warmUp = 3, measured = 3, clock = clock(5_000_000, 1_000_000, 2_000_000))

            assertThat(latency).isEqualTo(Latency(2.0, 5.0, 3))
        }

        @Test
        fun `une seule mesure sans échauffement suffit`() {
            val latency = evaluation.latency(listOf(GlideFixtures.sample("as")), warmUp = 0, measured = 1, clock = clock(3_000_000))

            assertThat(latency).isEqualTo(Latency(3.0, 3.0, 1))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse une mesure sans répétition ou un échauffement négatif`() {
            assertThatThrownBy { evaluation.latency(emptyList(), measured = 0) }.hasMessageContaining("mesure")
            assertThatThrownBy { evaluation.latency(emptyList(), warmUp = -1) }.hasMessageContaining("Échauffement")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `aucune saisie ne donne aucun résultat`() {
            assertThat(evaluation.evaluate(emptyList())).isEmpty()
            assertThat(evaluation.latency(emptyList())).isEqualTo(Latency(0.0, 0.0, 0))
        }

        @Test
        fun `un mot que le décodeur ne propose pas a le rang zéro`() {
            val sample = GlideSample("s", "zz", null, List(4) { Point(50.0, 50.0) }, false)

            val outcome = evaluation.evaluate(listOf(sample)).single()

            assertThat(listOf(outcome.rank, outcome.contextRank)).containsExactly(0, 0)
            assertThat(outcome.contextTop).isNull()
        }

        @Test
        fun `la latence par défaut mesure deux mille décodages`() {
            assertThat(evaluation.latency(listOf(GlideFixtures.sample("as"))).count).isEqualTo(2_000)
        }
    }
}
