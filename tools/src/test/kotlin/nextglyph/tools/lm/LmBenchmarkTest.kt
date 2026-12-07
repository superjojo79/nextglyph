package nextglyph.tools.lm

import nextglyph.engine.lm.*
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class LmBenchmarkTest {

    private val benchmark = LmBenchmark(NeuralLm.load(tinyModel()))

    private val trace = listOf("S", "W\tab\tab|a", "L\tab|a", "E\tab|a", "A\tab", "W\ta\tab|a", "E\ta|ab", "A\ta")

    @Nested
    inner class HappyPath {
        @Test
        fun `chaque étape de la trace donne une mesure`() {
            val result = benchmark.run(trace, passes = 2)

            assertThat(result.start).hasSize(2)
            assertThat(result.letters).hasSize(1)
            assertThat(result.space).hasSize(2)
            assertThat(result.append).hasSize(2)
            assertThat(result.perWord).hasSize(2)
            assertThat(result.perWord[0]).isGreaterThanOrEqualTo(result.append[0])
        }

        @Test
        fun `le rapport nomme chaque étape`() {
            val text = LmBenchmark.render(benchmark.run(trace))

            assertThat(text).contains("premiere lettre", "chaque lettre", "espace", "contexte", "total par mot")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une ligne inconnue est refusée`() {
            assertThatThrownBy { benchmark.run(listOf("S", "X\tab")) }.hasMessageContaining("inconnue")
        }

        @Test
        fun `il faut au moins une passe et un quantile valide`() {
            assertThatThrownBy { benchmark.run(trace, passes = 0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { LmBenchmark.millis(listOf(1L), 1.5) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une trace vide ne donne aucune mesure`() {
            val result = benchmark.run(emptyList())

            assertThat(result.perWord).isEmpty()
            assertThat(LmBenchmark.millis(emptyList(), 0.5)).isZero()
        }

        @Test
        fun `les quantiles extrêmes restent dans les valeurs mesurées`() {
            val nanos = listOf(3_000_000L, 1_000_000L, 2_000_000L)

            assertThat(LmBenchmark.millis(nanos, 0.0)).isEqualTo(1.0)
            assertThat(LmBenchmark.millis(nanos, 1.0)).isEqualTo(3.0)
        }
    }
}
