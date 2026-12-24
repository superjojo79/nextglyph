package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideDecoding
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GlideConfigTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `le réglage témoin élargit tous les élagages`() {
            val config = GlideConfig()

            val wide = config.wide()

            assertThat(wide.beam).isEqualTo(config.beam * 8)
            assertThat(wide.budget).isEqualTo(config.budget * 16)
            assertThat(wide.margin).isEqualTo(config.margin * 2)
            assertThat(wide.startRadius).isEqualTo(config.startRadius * 2)
            assertThat(wide.endRadius).isEqualTo(config.endRadius * 2)
            assertThat(wide.keyWeight).isEqualTo(config.keyWeight)
        }

        @Test
        fun `les réglages du décodage sont repris tels quels`() {
            val config = GlideConfig.learned()

            assertThat(config.decoding()).isEqualTo(GlideDecoding())
            assertThat(GlideConfig(points = 5, beam = 7, budget = 8, rescored = 9, lambda = 0.1, margin = 2.0).decoding())
                .isEqualTo(GlideDecoding(5, 0.7, 0.4, 0.5, 2.0, 2.0, 7, 2.0, 8, 9, 0.1))
        }

        @Test
        fun `le tirage a une graine fixe`() {
            assertThat(GlideConfig().seed).isEqualTo(20261222L)
            assertThat(GlideConfig(lambda = 1.0).lambda).isEqualTo(1.0)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `chaque paramètre invalide est refusé`() {
            val invalid = listOf<() -> GlideConfig>(
                { GlideConfig(points = 1) },
                { GlideConfig(columns = 0) },
                { GlideConfig(rows = 0) },
                { GlideConfig(rowAspect = 0.0) },
                { GlideConfig(keyWeight = 0.0) },
                { GlideConfig(keyBonus = -0.1) },
                { GlideConfig(keyBonus = Double.POSITIVE_INFINITY) },
                { GlideConfig(keyBonus = Double.NaN) },
                { GlideConfig(spatialScale = Double.POSITIVE_INFINITY) },
                { GlideConfig(priorWeight = -0.1) },
                { GlideConfig(priorWeight = Double.POSITIVE_INFINITY) },
                { GlideConfig(startRadius = 0.0) },
                { GlideConfig(endRadius = 0.0) },
                { GlideConfig(beam = 0) },
                { GlideConfig(margin = 0.0) },
                { GlideConfig(budget = 0) },
                { GlideConfig(rescored = 0) },
                { GlideConfig(lambda = 1.1) },
                { GlideConfig(plausibleDistance = 0.0) },
                { GlideConfig(replicates = 0) },
                { GlideConfig(threads = 0) },
            )

            for (create in invalid) assertThatThrownBy { create() }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `accepte les valeurs limites admises`() {
            val config = GlideConfig(points = 2, columns = 1, rows = 1, priorWeight = 0.0, keyBonus = 0.0, beam = 1, budget = 1, rescored = 1, lambda = 0.0, replicates = 1, threads = 1)

            assertThat(config.points).isEqualTo(2)
            assertThat(config.priorWeight).isZero()
        }
    }
}
