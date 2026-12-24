package nextglyph.engine.glide

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GlideDecodingTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `les réglages par défaut sont ceux de l'encodeur appris`() {
            val config = GlideDecoding()

            assertThat(listOf(config.points, config.beam, config.budget, config.rescored)).containsExactly(64, 600, 100_000, 50)
            assertThat(listOf(config.keyBonus, config.spatialScale, config.priorWeight, config.startRadius, config.endRadius, config.margin, config.lambda))
                .containsExactly(1.0, 1.0, 0.7, 3.0, 3.0, 15.0, 0.7)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `chaque paramètre invalide est refusé`() {
            val invalid = listOf<() -> GlideDecoding>(
                { GlideDecoding(points = 1) },
                { GlideDecoding(keyBonus = -0.1) },
                { GlideDecoding(keyBonus = Double.POSITIVE_INFINITY) },
                { GlideDecoding(spatialScale = 0.0) },
                { GlideDecoding(spatialScale = Double.POSITIVE_INFINITY) },
                { GlideDecoding(priorWeight = -0.1) },
                { GlideDecoding(priorWeight = Double.POSITIVE_INFINITY) },
                { GlideDecoding(startRadius = 0.0) },
                { GlideDecoding(endRadius = 0.0) },
                { GlideDecoding(beam = 0) },
                { GlideDecoding(margin = 0.0) },
                { GlideDecoding(budget = 0) },
                { GlideDecoding(rescored = 0) },
                { GlideDecoding(lambda = -0.1) },
                { GlideDecoding(lambda = 1.1) },
            )

            for (create in invalid) assertThatThrownBy { create() }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `accepte les valeurs limites admises`() {
            val config = GlideDecoding(points = 2, keyBonus = 0.0, priorWeight = 0.0, beam = 1, budget = 1, rescored = 1, lambda = 0.0)

            assertThat(config.points).isEqualTo(2)
            assertThat(GlideDecoding(lambda = 1.0).lambda).isEqualTo(1.0)
        }
    }
}
