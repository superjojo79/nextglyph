package nextglyph.ime.view

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class LabelFitTest {

    private val eps = offset(1e-6f)

    @Nested
    inner class HappyPath {

        @Test
        fun `un signe étroit reste centré à sa place dans le coin`() {
            assertThat(LabelFit.cornerCenter(100f, 10f, 16f, 3f)).isEqualTo(84f)
        }

        @Test
        fun `un libellé large qui monte jusqu'au signe du coin le touche`() {
            assertThat(LabelFit.reachesCorner(2f, 40f, 8f, 30f, 36f, 12f, 1f)).isTrue()
        }

        @Test
        fun `un libellé qui tient dans la largeur n'est pas réduit`() {
            assertThat(LabelFit.scale(100f, 60f)).isEqualTo(1f)
            assertThat(LabelFit.scale(100f, 60f, 0.6f)).isEqualTo(1f)
        }

        @Test
        fun `un libellé trop large est réduit au rapport largeur disponible sur largeur mesurée`() {
            assertThat(LabelFit.scale(50f, 100f)).isCloseTo(0.5f, eps)
            assertThat(LabelFit.scale(40f, 50f, 0.6f)).isCloseTo(0.8f, eps)
        }

        @Test
        fun `le plancher remplace le rapport quand celui-ci passe en dessous`() {
            assertThat(LabelFit.scale(20f, 100f, 0.6f)).isEqualTo(0.6f)
        }

        @Test
        fun `le rapport l'emporte sur le plancher quand il lui est supérieur`() {
            assertThat(LabelFit.scale(80f, 100f, 0.6f)).isCloseTo(0.8f, eps)
        }

        @Test
        fun `sans plancher, le libellé est réduit à la largeur disponible`() {
            assertThat(LabelFit.scale(10f, 100f)).isCloseTo(0.1f, eps)
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `un signe sans largeur reste à sa place dans le coin`() {
            assertThat(LabelFit.cornerCenter(100f, 0f, 16f, 3f)).isEqualTo(84f)
        }

        @Test
        fun `un libellé ou un signe sans encre ne touche rien`() {
            assertThat(LabelFit.reachesCorner(20f, 20f, 8f, 10f, 36f, 12f, 1f)).isFalse()
            assertThat(LabelFit.reachesCorner(2f, 40f, 8f, 30f, 30f, 12f, 1f)).isFalse()
        }

        @ParameterizedTest
        @ValueSource(floats = [0f, -1f])
        fun `une largeur mesurée nulle ou négative n'est pas réduite`(measured: Float) {
            assertThat(LabelFit.scale(50f, measured)).isEqualTo(1f)
            assertThat(LabelFit.scale(50f, measured, 0.6f)).isEqualTo(1f)
        }

        @ParameterizedTest
        @ValueSource(floats = [0f, -10f])
        fun `une largeur disponible nulle ou négative rend le plancher`(available: Float) {
            assertThat(LabelFit.scale(available, 100f)).isEqualTo(0f)
            assertThat(LabelFit.scale(available, 100f, 0.6f)).isEqualTo(0.6f)
        }

        @Test
        fun `un plancher négatif est traité comme nul`() {
            assertThat(LabelFit.scale(50f, 100f, -1f)).isCloseTo(0.5f, eps)
            assertThat(LabelFit.scale(0f, 100f, -1f)).isEqualTo(0f)
        }

        @Test
        fun `un plancher supérieur à 1 n'agrandit jamais le libellé`() {
            assertThat(LabelFit.scale(50f, 100f, 2f)).isEqualTo(1f)
            assertThat(LabelFit.scale(100f, 50f, 2f)).isEqualTo(1f)
        }

        @Test
        fun `un plancher indéfini est traité comme nul`() {
            assertThat(LabelFit.scale(50f, 100f, Float.NaN)).isCloseTo(0.5f, eps)
        }

        @Test
        fun `des mesures indéfinies ne réduisent pas le libellé`() {
            assertThat(LabelFit.scale(50f, Float.NaN)).isEqualTo(1f)
            assertThat(LabelFit.scale(Float.NaN, 100f)).isEqualTo(1f)
            assertThat(LabelFit.scale(Float.NaN, 100f, 0.6f)).isEqualTo(1f)
        }

        @Test
        fun `une largeur mesurée infinie rend le plancher`() {
            assertThat(LabelFit.scale(50f, Float.POSITIVE_INFINITY)).isEqualTo(0f)
            assertThat(LabelFit.scale(50f, Float.POSITIVE_INFINITY, 0.6f)).isEqualTo(0.6f)
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `un signe large est rentré pour ne pas dépasser le bord droit`() {
            assertThat(LabelFit.cornerCenter(100f, 26f, 16f, 3f)).isEqualTo(84f)
            assertThat(LabelFit.cornerCenter(100f, 52f, 16f, 3f)).isEqualTo(71f)
        }

        @Test
        fun `à l'écart exact le libellé ne touche pas le coin`() {
            assertThat(LabelFit.reachesCorner(2f, 29f, 8f, 30f, 36f, 12f, 1f)).isFalse()
            assertThat(LabelFit.reachesCorner(2f, 40f, 13f, 30f, 36f, 12f, 1f)).isFalse()
            assertThat(LabelFit.reachesCorner(36f, 40f, 8f, 30f, 36f, 12f, 1f)).isFalse()
        }

        @Test
        fun `une largeur mesurée égale à la largeur disponible n'est pas réduite`() {
            assertThat(LabelFit.scale(100f, 100f)).isEqualTo(1f)
            assertThat(LabelFit.scale(100f, 100f, 0.6f)).isEqualTo(1f)
        }

        @Test
        fun `un pixel de dépassement réduit le libellé de un pour cent`() {
            assertThat(LabelFit.scale(99f, 100f)).isCloseTo(0.99f, eps)
        }

        @Test
        fun `le rapport exactement égal au plancher est conservé`() {
            assertThat(LabelFit.scale(60f, 100f, 0.6f)).isCloseTo(0.6f, eps)
        }

        @Test
        fun `un rapport juste sous le plancher est ramené au plancher`() {
            assertThat(LabelFit.scale(59f, 100f, 0.6f)).isEqualTo(0.6f)
        }

        @Test
        fun `un rapport juste au-dessus du plancher est conservé`() {
            assertThat(LabelFit.scale(61f, 100f, 0.6f)).isCloseTo(0.61f, eps)
        }

        @Test
        fun `une largeur disponible d'un pixel donne un facteur positif`() {
            assertThat(LabelFit.scale(1f, 3f)).isCloseTo(1f / 3f, eps)
        }

        @Test
        fun `une largeur disponible infinie ne réduit pas le libellé`() {
            assertThat(LabelFit.scale(Float.POSITIVE_INFINITY, 100f)).isEqualTo(1f)
        }
    }
}
