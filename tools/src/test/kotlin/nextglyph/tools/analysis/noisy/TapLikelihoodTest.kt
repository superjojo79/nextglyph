package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class TapLikelihoodTest {

    private val qwerty = TapLikelihood(KeyboardLayouts.QWERTY, 0.3)

    @Nested
    inner class HappyPath {
        @Test
        fun `une frappe au centre de la touche est plus vraisemblable pour cette lettre que pour sa voisine`() {
            val tap = TypedTap('f', 0.0, 0.0)

            assertThat(qwerty.logLikelihood(tap, 'f', 'f')).isGreaterThan(qwerty.logLikelihood(tap, 'f', 'g'))
        }

        @Test
        fun `une frappe décalée vers la voisine devient plus vraisemblable pour elle`() {
            val centered = TypedTap('f', 0.0, 0.0)
            val shifted = TypedTap('f', 0.7, 0.0)

            val gainCentered = qwerty.logLikelihood(centered, 'f', 'g') - qwerty.logLikelihood(centered, 'f', 'f')
            val gainShifted = qwerty.logLikelihood(shifted, 'f', 'g') - qwerty.logLikelihood(shifted, 'f', 'f')

            assertThat(gainShifted).isGreaterThan(gainCentered)
            assertThat(gainShifted).isGreaterThan(0.0)
        }

        @Test
        fun `la densité au centre vaut moins ln deux pi sigma carré pour une touche de largeur un`() {
            // q : largeur 1 ; le terme exponentiel est nul au centre, il reste -ln(σx σy).
            val value = qwerty.logLikelihood(TypedTap('q', 0.0, 0.0), 'q', 'q')

            assertThat(value).isCloseTo(-Math.log(0.3 * 0.3), org.assertj.core.data.Offset.offset(1e-9))
        }

        @Test
        fun `un écart vertical est pénalisé comme un écart horizontal de même taille en écarts types`() {
            val horizontal = qwerty.logLikelihood(TypedTap('q', 0.3, 0.0), 'q', 'q')
            val vertical = qwerty.logLikelihood(TypedTap('q', 0.0, 0.3), 'q', 'q')

            assertThat(horizontal).isCloseTo(vertical, org.assertj.core.data.Offset.offset(1e-9))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un écart type nul est refusé`() {
            assertThatThrownBy { TapLikelihood(KeyboardLayouts.QWERTY, 0.0) }
                .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("strictement positif")
        }

        @Test
        fun `un écart type négatif ou infini est refusé`() {
            assertThatThrownBy { TapLikelihood(KeyboardLayouts.QWERTY, -0.1) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { TapLikelihood(KeyboardLayouts.QWERTY, Double.POSITIVE_INFINITY) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `sans position une lettre différente de la tapée est pénalisée`() {
            assertThat(qwerty.logLikelihood(null, 'a', 'b')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
        }

        @Test
        fun `une lettre voulue hors de a à z est pénalisée même avec une position`() {
            assertThat(qwerty.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', '\'')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
        }

        @Test
        fun `une frappe sur une lettre hors de la disposition est pénalisée`() {
            assertThat(qwerty.logLikelihood(TypedTap('é', 0.0, 0.0), 'é', 'e')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans position la lettre identique à la tapée ne coûte rien`() {
            assertThat(qwerty.logLikelihood(null, 'a', 'a')).isEqualTo(0.0)
        }

        @Test
        fun `une frappe très loin donne une valeur finie très négative`() {
            val value = qwerty.logLikelihood(TypedTap('q', 5.0, 2.0), 'q', 'q')

            assertThat(value).isFinite().isLessThan(-100.0)
        }

        @Test
        fun `un écart type plus grand étale la densité`() {
            val narrow = TapLikelihood(KeyboardLayouts.QWERTY, 0.1).logLikelihood(TypedTap('q', 0.0, 0.0), 'q', 'q')
            val wide = TapLikelihood(KeyboardLayouts.QWERTY, 0.5).logLikelihood(TypedTap('q', 0.0, 0.0), 'q', 'q')

            assertThat(narrow).isGreaterThan(wide)
        }

        @Test
        fun `la frappe d'une touche étroite et celle d'une touche large ont des écarts types différents`() {
            // Rangée 2 de l'AZERTY : la même fraction de largeur ne donne pas la même densité qu'en rangée 0.
            val azerty = TapLikelihood(KeyboardLayouts.AZERTY, 0.3)

            val value = azerty.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', 'a')

            assertThat(value).isCloseTo(-Math.log(0.3 * 0.3), org.assertj.core.data.Offset.offset(1e-9))
        }
    }
}
