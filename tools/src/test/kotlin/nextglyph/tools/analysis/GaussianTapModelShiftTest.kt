package nextglyph.tools.analysis

import nextglyph.engine.layout.KeyboardLayouts
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

class GaussianTapModelShiftTest {
    private val exact = GaussianTapModel(KeyboardLayouts.QWERTY, 0.0)

    @Nested
    inner class HappyPath {
        @Test
        fun `un décalage d'une touche vers la droite tombe sur la voisine`() {
            val tap = exact.tap('f', Random(1), 1.0, 0.0)!!

            assertThat(tap.letter).isEqualTo('g')
            assertThat(tap.dx).isEqualTo(0.0)
        }

        @Test
        fun `un décalage d'une touche vers la gauche tombe sur l'autre voisine`() {
            assertThat(exact.tap('f', Random(1), -1.0, 0.0)!!.letter).isEqualTo('d')
        }

        @Test
        fun `un décalage d'une rangée vers le haut tombe sur la rangée du dessus`() {
            assertThat(exact.tap('f', Random(1), 0.0, -1.0)!!.letter).isIn('r', 't', 'e')
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une lettre hors disposition n'a pas de frappe même décalée`() {
            assertThat(exact.tap('é', Random(1), 0.5, 0.5)).isNull()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans décalage la frappe est celle de la touche et centrée quand σ est nul`() {
            val tap = exact.tap('f', Random(1))!!

            assertThat(tap.letter).isEqualTo('f')
            assertThat(tap.dx).isEqualTo(0.0)
            assertThat(tap.dy).isEqualTo(0.0)
        }

        @Test
        fun `un petit décalage reste dans la touche et se lit dans dx`() {
            val tap = exact.tap('f', Random(1), 0.3, 0.0)!!

            assertThat(tap.letter).isEqualTo('f')
            assertThat(tap.dx).isEqualTo(0.3, org.assertj.core.data.Offset.offset(1e-9))
        }
    }
}
