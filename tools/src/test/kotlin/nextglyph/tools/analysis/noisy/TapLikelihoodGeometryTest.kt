package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class TapLikelihoodGeometryTest {
    private val qwerty = TapLikelihood(KeyboardLayouts.QWERTY, 0.3)

    @Nested
    inner class HappyPath {
        @Test
        fun `la position relative à la lettre voulue se mesure en largeurs de touche`() {
            val same = qwerty.relativeTo(TypedTap('f', 0.3, 0.1), 'f')!!
            val neighbour = qwerty.relativeTo(TypedTap('f', 0.3, 0.1), 'g')!!

            assertThat(same.first).isCloseTo(0.3, Offset.offset(1e-9))
            assertThat(same.second).isCloseTo(0.1, Offset.offset(1e-9))
            assertThat(neighbour.first).isCloseTo(-0.7, Offset.offset(1e-9))
        }

        @Test
        fun `la distance entre deux touches voisines d'une rangée vaut une touche`() {
            assertThat(qwerty.distance('f', 'g')).isCloseTo(1.0, Offset.offset(1e-9))
            assertThat(qwerty.distance('g', 'f')).isCloseTo(1.0, Offset.offset(1e-9))
        }

        @Test
        fun `une touche de la rangée du dessus est à une rangée et un demi de large`() {
            val d = qwerty.distance('f', 't')!!

            assertThat(d).isBetween(1.0, 1.5)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans position ou hors de la disposition la position relative est inconnue`() {
            assertThat(qwerty.relativeTo(null, 'f')).isNull()
            assertThat(qwerty.relativeTo(TypedTap('é', 0.0, 0.0), 'f')).isNull()
            assertThat(qwerty.relativeTo(TypedTap('f', 0.0, 0.0), '\'')).isNull()
        }

        @Test
        fun `la distance d'un caractère hors a à z est inconnue`() {
            assertThat(qwerty.distance('f', '\'')).isNull()
            assertThat(qwerty.distance('é', 'f')).isNull()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la distance d'une touche à elle-même est nulle`() {
            assertThat(qwerty.distance('a', 'a')).isEqualTo(0.0)
        }

        @Test
        fun `les lettres a et z sont dans la disposition`() {
            assertThat(qwerty.distance('a', 'z')).isNotNull()
            assertThat(qwerty.relativeTo(TypedTap('z', 0.0, 0.0), 'a')).isNotNull()
        }
    }
}
