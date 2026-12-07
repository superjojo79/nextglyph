package nextglyph.tools.analysis.extreme

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeBoundsTest {

    private fun refused(block: () -> Unit) {
        assertThatThrownBy { block() }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `la configuration par défaut garde son cache et son ε Normale`() {
            val config = ExtremeConfig()

            assertThat(config.cacheSize).isEqualTo(400_000)
            assertThat(config.normalIndex).isEqualTo(1)
        }

        @Test
        fun `un quantile est lu à la borne basse de la classe atteinte`() {
            val histogram = Histogram(0.5, 4).apply { listOf(0.1, 0.6, 1.1, 99.0).forEach(::add) }

            assertThat(histogram.quantile(0.5)).isEqualTo(0.5)
            assertThat(histogram.quantile(0.75)).isEqualTo(1.0)
            assertThat(histogram.quantile(1.0)).isEqualTo(1.5)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `les ε hors de leur intervalle sont refusés`() {
            refused { ExtremeConfig(epsilons = emptyList()) }
            refused { ExtremeConfig(epsilons = listOf(-0.1, 0.002)) }
            refused { ExtremeConfig(epsilons = listOf(1.0, 0.002)) }
            refused { ExtremeConfig(normalEpsilon = 0.5) }
        }

        @Test
        fun `les écarts types et les échantillons invalides sont refusés`() {
            refused { ExtremeConfig(sigmas = emptyList()) }
            refused { ExtremeConfig(sigmas = listOf(-0.1)) }
            refused { ExtremeConfig(sigmas = listOf(Double.POSITIVE_INFINITY)) }
            refused { ExtremeConfig(samplePercent = 0) }
            refused { ExtremeConfig(samplePercent = 101) }
            refused { ExtremeConfig(mixedSamplePercent = 0) }
            refused { ExtremeConfig(mixedSamplePercent = 101) }
        }

        @Test
        fun `un histogramme ou une valeur invalides sont refusés`() {
            refused { Histogram(0.0, 1) }
            refused { Histogram(Double.POSITIVE_INFINITY, 1) }
            refused { Histogram(1.0, 0) }
            refused { Histogram(1.0, 1).add(-1.0) }
            refused { Histogram(1.0, 1).add(Double.NaN) }
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les bornes incluses de la configuration sont acceptées`() {
            val config = ExtremeConfig(
                epsilons = listOf(0.0),
                normalEpsilon = 0.0,
                sigmas = listOf(0.0),
                samplePercent = 1,
                mixedSamplePercent = 100,
            )

            assertThat(config.normalIndex).isZero()
            assertThat(ExtremeConfig(samplePercent = 100, mixedSamplePercent = 1).samplePercent).isEqualTo(100)
        }

        @Test
        fun `un histogramme d'une classe accepte zéro`() {
            val histogram = Histogram(1.0, 1)
            histogram.add(0.0)

            assertThat(histogram.count).isEqualTo(1)
            assertThat(histogram.quantile(0.0)).isZero()
        }

        @Test
        fun `le quantile zéro saute les classes vides`() {
            val histogram = Histogram(2.0, 5).apply { add(4.5) }

            assertThat(histogram.quantile(0.0)).isEqualTo(4.0)
        }
    }
}
