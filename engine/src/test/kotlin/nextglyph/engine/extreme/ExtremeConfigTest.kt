package nextglyph.engine.extreme

import nextglyph.engine.predict.Prudence
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeConfigTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `les valeurs par défaut sont celles du prototype`() {
            val config = ExtremeConfig()

            assertThat(config.epsilonCautious).isEqualTo(0.0001)
            assertThat(config.epsilonNormal).isEqualTo(0.0002)
            assertThat(config.epsilonBold).isEqualTo(0.0005)
            assertThat(config.labelGrowthBase).isEqualTo(0.3f)
            assertThat(config.labelGrowthSlope).isEqualTo(0.4f)
            assertThat(config.inactiveLabelScale).isEqualTo(0.9f)
        }

        @Test
        fun `les ε par défaut valent 0,0001, 0,0002 et 0,0005`() {
            val config = ExtremeConfig()

            assertThat(config.epsilon(Prudence.CAUTIOUS)).isEqualTo(0.0001)
            assertThat(config.epsilon(Prudence.NORMAL)).isEqualTo(0.0002)
            assertThat(config.epsilon(Prudence.BOLD)).isEqualTo(0.0005)
        }

        @Test
        fun `le profil, le décodeur et le débordement viennent de Calme renforcé`() {
            val config = ExtremeConfig()

            assertThat(config.profile).isEqualTo(config.adaptation.calmReinforced)
            assertThat(config.decoder).isEqualTo(config.adaptation.decoder)
            assertThat(config.overflow).isEqualTo(config.adaptation.calmReinforcedDisplacement)
        }

        @Test
        fun `la croissance maximale du libellé suit la formule`() {
            val config = ExtremeConfig(labelGrowthBase = 0.3f, labelGrowthSlope = 0.4f)

            assertThat(config.maxLabelGrowth).isCloseTo(config.profile.labelStrength * 0.7f, within(1e-6f))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `des ε décroissants sont refusés`() {
            assertThatThrownBy { ExtremeConfig(epsilonCautious = 0.01, epsilonNormal = 0.002) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ExtremeConfig(epsilonNormal = 0.01, epsilonBold = 0.005) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un ε négatif ou égal à 1 est refusé`() {
            assertThatThrownBy { ExtremeConfig(epsilonCautious = -0.1) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ExtremeConfig(epsilonBold = 1.0) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une croissance négative ou infinie est refusée`() {
            assertThatThrownBy { ExtremeConfig(labelGrowthBase = -0.1f) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ExtremeConfig(labelGrowthSlope = -0.1f) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ExtremeConfig(labelGrowthBase = Float.POSITIVE_INFINITY) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ExtremeConfig(labelGrowthSlope = Float.POSITIVE_INFINITY) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une échelle de libellé inactif hors de 0 exclu à 1 inclus est refusée`() {
            assertThatThrownBy { ExtremeConfig(inactiveLabelScale = 0f) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ExtremeConfig(inactiveLabelScale = 1.1f) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `des ε égaux et nuls sont acceptés`() {
            val config = ExtremeConfig(epsilonCautious = 0.0, epsilonNormal = 0.0, epsilonBold = 0.0)

            assertThat(config.epsilon(Prudence.BOLD)).isZero()
        }

        @Test
        fun `une croissance nulle et une échelle de 1 sont acceptées`() {
            val config = ExtremeConfig(labelGrowthBase = 0f, labelGrowthSlope = 0f, inactiveLabelScale = 1f)

            assertThat(config.maxLabelGrowth).isZero()
        }

        @Test
        fun `un ε audacieux juste sous 1 est accepté`() {
            assertThat(ExtremeConfig(epsilonBold = 0.999).epsilon(Prudence.BOLD)).isEqualTo(0.999)
        }
    }
}
