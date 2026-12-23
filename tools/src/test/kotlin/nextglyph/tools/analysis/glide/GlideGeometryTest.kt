package nextglyph.tools.analysis.glide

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
        fun `la distance à un segment vise le point le plus proche`() {
            assertThat(GlideGeometry.squaredToSegment(Point(1.0, 3.0), a, b)).isEqualTo(9.0)
            assertThat(GlideGeometry.squaredToSegment(Point(6.0, 1.0), a, b)).isEqualTo(5.0)
            assertThat(GlideGeometry.squaredToSegment(Point(-2.0, 0.0), a, b)).isEqualTo(4.0)
        }

        @Test
        fun `le rééchantillonnage est à pas constant le long du tracé`() {
            val points = GlideGeometry.resample(listOf(a, Point(1.0, 0.0), Point(1.0, 3.0)), 5)

            assertThat(points).containsExactly(a, Point(1.0, 0.0), Point(1.0, 1.0), Point(1.0, 2.0), Point(1.0, 3.0))
        }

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
        fun `refuse un tracé vide ou un seul point demandé`() {
            assertThatThrownBy { GlideGeometry.resample(emptyList(), 4) }.hasMessageContaining("vide")
            assertThatThrownBy { GlideGeometry.resample(listOf(a), 1) }.hasMessageContaining("deux points")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un segment réduit à un point donne la distance au point`() {
            assertThat(GlideGeometry.squaredToSegment(Point(3.0, 4.0), a, a)).isEqualTo(25.0)
            assertThat(GlideGeometry.distance(Point(3.0, 4.0), a)).isEqualTo(5.0)
        }

        @Test
        fun `un tracé sans longueur répète son point`() {
            assertThat(GlideGeometry.resample(listOf(b, b), 3)).containsExactly(b, b, b)
            assertThat(GlideGeometry.resample(listOf(b), 2)).containsExactly(b, b)
        }

        @Test
        fun `des points confondus au milieu du tracé ne gênent pas`() {
            assertThat(GlideGeometry.resample(listOf(a, a, b, b), 3)).containsExactly(a, Point(2.0, 0.0), b)
        }

        @Test
        fun `un chemin d'un seul point mesure la distance à ce point`() {
            assertThat(GlideGeometry.deviation(listOf(b, b), listOf(a))).isEqualTo(16.0)
        }
    }
}
