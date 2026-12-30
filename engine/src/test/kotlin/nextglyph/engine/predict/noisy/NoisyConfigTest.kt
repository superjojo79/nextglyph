package nextglyph.engine.predict.noisy

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.ln

/** Réglages du décodeur à canal bruité (issue #104). */
class NoisyConfigTest {

    private fun refused(build: () -> NoisyConfig) = assertThatThrownBy { build() }.isInstanceOf(IllegalArgumentException::class.java)

    @Nested
    inner class HappyPath {
        @Test
        fun `les valeurs par défaut sont celles de la mesure NC2`() {
            val config = NoisyConfig()

            assertThat(config.enabled).isTrue()
            assertThat(config.maxErrors).isEqualTo(2)
            assertThat(config.sigma).isEqualTo(0.30)
            assertThat(config.omissionCost).isEqualTo(ln(0.008))
            assertThat(config.insertionCost).isEqualTo(ln(0.008))
            assertThat(config.transpositionCost).isEqualTo(ln(0.004))
            assertThat(config.oovPrior).isEqualTo(0.03)
            assertThat(config.contextWeight).isEqualTo(0.7)
            assertThat(config.judgeWeight).isEqualTo(0.5)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `les valeurs hors domaine sont refusées`() {
            refused { NoisyConfig(maxErrors = -1) }
            refused { NoisyConfig(judgeWeight = -0.1) }
            refused { NoisyConfig(judgeWeight = 1.1) }
            refused { NoisyConfig(sigma = 0.0) }
            refused { NoisyConfig(sigma = Double.NaN) }
            refused { NoisyConfig(omissionCost = 0.0) }
            refused { NoisyConfig(insertionCost = 0.0) }
            refused { NoisyConfig(transpositionCost = 0.0) }
            refused { NoisyConfig(oovPrior = 0.0) }
            refused { NoisyConfig(oovPrior = 1.0) }
            refused { NoisyConfig(contextWeight = -0.1) }
            refused { NoisyConfig(contextWeight = 1.1) }
            refused { NoisyConfig(followers = 0) }
            refused { NoisyConfig(calibrationWords = 0) }
            refused { NoisyConfig(minLength = 0) }
            refused { NoisyConfig(minLength = 5, maxLength = 4) }
            refused { NoisyConfig(beam = 0) }
            refused { NoisyConfig(nodeBudget = 0) }
            refused { NoisyConfig(cacheLimit = 0) }
            refused { NoisyConfig(extremeSoloThreshold = -0.1) }
            refused { NoisyConfig(extremeSoloThreshold = 1.1) }
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les bornes incluses sont acceptées`() {
            assertThat(NoisyConfig(maxErrors = 0, contextWeight = 0.0, followers = 1, calibrationWords = 1, minLength = 1, maxLength = 1, beam = 1, nodeBudget = 1, cacheLimit = 1).maxErrors).isZero()
            assertThat(NoisyConfig(extremeSoloThreshold = 0.0).extremeSoloThreshold).isZero()
            assertThat(NoisyConfig(extremeSoloThreshold = 1.0).extremeSoloThreshold).isEqualTo(1.0)
            assertThat(NoisyConfig(contextWeight = 1.0).contextWeight).isEqualTo(1.0)
            assertThat(NoisyConfig(judgeWeight = 0.0).judgeWeight).isZero()
            assertThat(NoisyConfig(judgeWeight = 1.0).judgeWeight).isEqualTo(1.0)
        }
    }
}
