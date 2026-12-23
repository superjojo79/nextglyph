package nextglyph.engine.glide

import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyRow
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GlideGestureTest {

    private val geometry = KeyboardGeometry.compute(KeyboardLayouts.QWERTY, 1000f, 100f, 20f)

    /** Touches de 100 px de large, rangées de 120 px : une unité horizontale vaut 100 px, verticale 100 px. */
    private fun gesture(vararg points: Pair<Float, Float>) = GlideGesture().apply {
        start(points[0].first, points[0].second, 100f, 120f)
        for ((x, y) in points.drop(1)) add(x, y)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `suit les points du doigt`() {
            val gesture = gesture(10f to 20f, 30f to 40f)

            assertThat(gesture.count).isEqualTo(2)
            assertThat(gesture.x(0)).isEqualTo(10f)
            assertThat(gesture.y(0)).isEqualTo(20f)
            assertThat(gesture.x(1)).isEqualTo(30f)
            assertThat(gesture.y(1)).isEqualTo(40f)
        }

        @Test
        fun `devient un glissement assez loin du départ, et le reste`() {
            val gesture = gesture(100f to 100f, 189f to 100f)
            assertThat(gesture.active).isFalse()

            gesture.add(191f, 100f)
            assertThat(gesture.active).isTrue()

            gesture.add(100f, 100f)
            assertThat(gesture.active).isTrue()
        }

        @Test
        fun `la distance verticale compte 1,2 unité par rangée`() {
            assertThat(gesture(0f to 0f, 0f to 89f).active).isFalse()
            assertThat(gesture(0f to 0f, 0f to 91f).active).isTrue()
        }

        @Test
        fun `un trait droit vers le haut est reconnu`() {
            assertThat(gesture(100f to 300f, 110f to 250f, 120f to 200f).isUpStroke).isTrue()
        }

        @Test
        fun `le tracé est converti en unités sur la géométrie`() {
            val gesture = gesture(100f to 160f, 250f to 280f)

            val trace = gesture.trace(geometry, 100f)!!

            assertThat(trace.points).hasSize(2)
            assertThat(trace.points[0].x).isCloseTo(1.0, offset(1e-9))
            assertThat(trace.points[0].y).isCloseTo(0.7, offset(1e-6))
            assertThat(trace.points[1].x).isCloseTo(2.5, offset(1e-9))
            assertThat(trace.points[1].y).isCloseTo(1.9, offset(1e-6))
            assertThat(trace.layout.centre('q' - 'a').x).isCloseTo(0.5, offset(1e-6))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse des dimensions nulles et un indice hors du tracé`() {
            assertThatThrownBy { GlideGesture().start(0f, 0f, 0f, 1f) }.hasMessageContaining("positives")
            assertThatThrownBy { GlideGesture().start(0f, 0f, 1f, 0f) }.hasMessageContaining("positives")
            val gesture = gesture(0f to 0f, 1f to 1f)
            assertThatThrownBy { gesture.x(2) }.isInstanceOf(IndexOutOfBoundsException::class.java)
            assertThatThrownBy { gesture.y(-1) }.isInstanceOf(IndexOutOfBoundsException::class.java)
        }

        @Test
        fun `ajouter avant le départ est sans effet`() {
            val gesture = GlideGesture()

            gesture.add(5f, 5f)

            assertThat(gesture.count).isZero()
            assertThat(gesture.active).isFalse()
            assertThat(gesture.isUpStroke).isFalse()
        }

        @Test
        fun `un trait vers le bas, de côté, trop court ou tordu n'est pas vers le haut`() {
            assertThat(gesture(100f to 100f, 100f to 200f).isUpStroke).isFalse()
            assertThat(gesture(100f to 300f, 260f to 200f).isUpStroke).isFalse()
            assertThat(gesture(40f to 300f, 200f to 200f).isUpStroke).isFalse()
            assertThat(gesture(100f to 300f, 100f to 240f).isUpStroke).isFalse()
            assertThat(gesture(100f to 300f, 170f to 250f, 100f to 200f).isUpStroke).isFalse()
        }

        @Test
        fun `sans toutes les lettres il n'y a pas de tracé`() {
            val digits = KeyboardLayout(LayoutKind.QWERTY, listOf(KeyRow((0..9).map { Key.character('0' + it) })))

            assertThat(gesture(0f to 0f, 1f to 1f).trace(KeyboardGeometry.compute(digits, 1000f, 100f), 0f)).isNull()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un seul point n'est ni un trait ni un tracé`() {
            val gesture = gesture(0f to 0f)

            assertThat(gesture.isUpStroke).isFalse()
            assertThat(gesture.trace(geometry, 0f)).isNull()
        }

        @Test
        fun `la montée doit dépasser 0,6 rangée et l'emporter sur le côté`() {
            assertThat(gesture(0f to 200f, 0f to 128f).isUpStroke).isFalse()
            assertThat(gesture(0f to 200f, 0f to 127f).isUpStroke).isTrue()
            // 120 px de montée valent 1,2 unité, autant que 120 px de côté.
            assertThat(gesture(0f to 200f, 119f to 80f).isUpStroke).isTrue()
            assertThat(gesture(0f to 200f, -121f to 80f).isUpStroke).isFalse()
        }

        @Test
        fun `effacer oublie tout et un nouveau départ repart de zéro`() {
            val gesture = gesture(0f to 0f, 500f to 0f)

            gesture.clear()
            assertThat(gesture.count).isZero()
            assertThat(gesture.active).isFalse()

            gesture.add(1f, 1f)
            assertThat(gesture.count).isZero()
            gesture.start(3f, 4f, 100f, 120f)
            assertThat(gesture.count).isEqualTo(1)
            assertThat(gesture.x(0)).isEqualTo(3f)
        }

        @Test
        fun `au plafond un point sur deux est gardé`() {
            val gesture = gesture(0f to 0f)
            for (i in 1 until GlideGesture.MAX_POINTS) gesture.add(i.toFloat(), -i.toFloat())
            assertThat(gesture.count).isEqualTo(GlideGesture.MAX_POINTS)

            gesture.add(9000f, 9f)

            assertThat(gesture.count).isEqualTo(GlideGesture.MAX_POINTS / 2 + 1)
            assertThat(gesture.x(0)).isZero()
            assertThat(gesture.x(1)).isEqualTo(2f)
            assertThat(gesture.y(1)).isEqualTo(-2f)
            assertThat(gesture.x(GlideGesture.MAX_POINTS / 2 - 1)).isEqualTo(GlideGesture.MAX_POINTS - 2f)
            assertThat(gesture.x(GlideGesture.MAX_POINTS / 2)).isEqualTo(9000f)
        }
    }
}
