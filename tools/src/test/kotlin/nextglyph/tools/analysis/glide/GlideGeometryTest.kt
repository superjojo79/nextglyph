package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideGeometry
import nextglyph.engine.glide.Point
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GlideGeometryTest {

    private val a = Point(0.0, 0.0)
    private val b = Point(4.0, 0.0)

    @Nested
    inner class HappyPath {
        @Test
        fun `un tracé qui suit le chemin idéal n'a pas d'écart`() {
            assertThat(GlideGeometry.deviation(GlideGeometry.resample(listOf(a, b), 9), listOf(a, b))).isCloseTo(0.0, offset(1e-12))
        }

        @Test
        fun `l'écart pénalise un tracé qui ne parcourt qu'une partie du chemin`() {
            val half = GlideGeometry.resample(listOf(a, Point(2.0, 0.0)), 3)

            // Chemin rééchantillonné en 3 points (0, 2, 4) : distances au tracé 0, 0 et 2².
            assertThat(GlideGeometry.deviation(half, listOf(a, b))).isCloseTo(4.0 / 3, offset(1e-12))
        }

        @Test
        fun `l'écart pénalise un tracé qui s'éloigne du chemin`() {
            val detour = listOf(a, Point(2.0, 3.0), b)

            assertThat(GlideGeometry.deviation(detour, listOf(a, b))).isCloseTo(3.0, offset(1e-12))
        }

        @Test
        fun `le voisinage voit une touche franchie entre deux points`() {
            val points = listOf(a, b, Point(4.0, 6.0))

            // Premier point : demi-segment vers (2, 0).
            assertThat(GlideGeometry.squaredToNeighbourhood(points, 0, Point(1.5, 1.0))).isEqualTo(1.0)
            // Point central : demi-segment avant (depuis (2, 0)), puis demi-segment après (vers (4, 3)).
            assertThat(GlideGeometry.squaredToNeighbourhood(points, 1, Point(2.5, 1.0))).isEqualTo(1.0)
            assertThat(GlideGeometry.squaredToNeighbourhood(points, 1, Point(3.0, 2.0))).isEqualTo(1.0)
            // Dernier point : demi-segment depuis (4, 3).
            assertThat(GlideGeometry.squaredToNeighbourhood(points, 2, Point(3.0, 4.0))).isEqualTo(1.0)
        }

        @Test
        fun `le voisinage s'arrête au milieu des segments`() {
            val points = listOf(a, b, Point(4.0, 6.0))

            assertThat(GlideGeometry.squaredToNeighbourhood(points, 0, b)).isEqualTo(4.0)
            assertThat(GlideGeometry.squaredToNeighbourhood(points, 1, a)).isEqualTo(4.0)
            assertThat(GlideGeometry.squaredToNeighbourhood(points, 1, Point(4.0, 6.0))).isEqualTo(9.0)
            assertThat(GlideGeometry.squaredToNeighbourhood(points, 2, b)).isEqualTo(9.0)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un écart à un chemin vide est refusé`() {
            assertThatThrownBy { GlideGeometry.deviation(listOf(a), emptyList()) }.isInstanceOf(NoSuchElementException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un chemin d'un seul point mesure la distance à ce point`() {
            assertThat(GlideGeometry.deviation(listOf(b, b), listOf(a))).isEqualTo(16.0)
        }
    }
}
