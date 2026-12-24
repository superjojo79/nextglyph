package nextglyph.engine.glide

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
        fun `la distance à un segment oblique qui ne part pas de l'origine`() {
            // Projection de (1, 5) sur (1, 1) → (5, 4) : t = 0,48, pied (2,92 ; 2,44).
            assertThat(GlideGeometry.squaredToSegment(Point(1.0, 5.0), Point(1.0, 1.0), Point(5.0, 4.0))).isCloseTo(10.24, offset(1e-12))
        }

        @Test
        fun `le rééchantillonnage est à pas constant le long du tracé`() {
            val points = GlideGeometry.resample(listOf(a, Point(1.0, 0.0), Point(1.0, 3.0)), 5)

            assertThat(points).containsExactly(a, Point(1.0, 0.0), Point(1.0, 1.0), Point(1.0, 2.0), Point(1.0, 3.0))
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
    }
}
