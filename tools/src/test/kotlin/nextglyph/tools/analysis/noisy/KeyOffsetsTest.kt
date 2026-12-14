package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

class KeyOffsetsTest {
    private fun offsets(x: Double, y: Double, letter: Char = 'f'): KeyOffsets {
        val xs = DoubleArray(26)
        val ys = DoubleArray(26)
        xs[letter - 'a'] = x
        ys[letter - 'a'] = y
        return KeyOffsets(xs, ys)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `chaque lettre garde son décalage`() {
            val o = offsets(0.2, -0.1)

            assertThat(o.dx('f')).isEqualTo(0.2)
            assertThat(o.dy('f')).isEqualTo(-0.1)
            assertThat(o.dx('g')).isZero()
        }

        @Test
        fun `la somme et le facteur agissent lettre par lettre`() {
            val sum = offsets(0.2, 0.1) + offsets(0.3, 0.4).scaled(2.0)

            assertThat(sum.dx('f')).isEqualTo(0.8)
            assertThat(sum.dy('f')).isEqualTo(0.9)
        }

        @Test
        fun `les décalages tirés au hasard sont reproductibles et suivent les écarts-types`() {
            val a = KeyOffsets.random(Random(5), 0.1, 0.05)
            val b = KeyOffsets.random(Random(5), 0.1, 0.05)
            val many = (0 until 26).map { a.dx('a' + it) }

            assertThat(a.dx('k')).isEqualTo(b.dx('k'))
            assertThat(many.map { Math.abs(it) }.max()).isBetween(0.01, 0.4)
        }

        @Test
        fun `un décalage de la vraisemblance déplace le centre de la lettre`() {
            val tap = TypedTap('f', 0.4, 0.0)
            val plain = TapLikelihood(KeyboardLayouts.QWERTY, 0.3)
            val shifted = TapLikelihood(KeyboardLayouts.QWERTY, 0.3, offsets(0.4, 0.0))

            assertThat(shifted.logLikelihood(tap, 'f', 'f')).isGreaterThan(plain.logLikelihood(tap, 'f', 'f'))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un tableau de mauvaise taille est refusé`() {
            assertThatThrownBy { KeyOffsets(DoubleArray(25), DoubleArray(26)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { KeyOffsets(DoubleArray(26), DoubleArray(27)) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un décalage infini ou non numérique est refusé`() {
            assertThatThrownBy { offsets(Double.NaN, 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { offsets(0.0, Double.POSITIVE_INFINITY) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un écart-type négatif est refusé`() {
            assertThatThrownBy { KeyOffsets.random(Random(1), -0.1, 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { KeyOffsets.random(Random(1), 0.0, -0.1) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un caractère hors a à z n'a pas de décalage`() {
            val o = offsets(0.3, 0.3)

            assertThat(o.dx('é')).isZero()
            assertThat(o.dy('\'')).isZero()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la première et la dernière lettre sont lues`() {
            assertThat(offsets(0.1, 0.2, 'a').dx('a')).isEqualTo(0.1)
            assertThat(offsets(0.1, 0.2, 'z').dy('z')).isEqualTo(0.2)
        }

        @Test
        fun `un facteur nul ou un écart-type nul ne décale rien`() {
            assertThat(offsets(0.3, 0.3).scaled(0.0).dx('f')).isZero()
            assertThat(KeyOffsets.random(Random(3), 0.0, 0.0).dx('q')).isZero()
            assertThat(KeyOffsets.NONE.dy('m')).isEqualTo(0.0, Offset.offset(0.0))
        }
    }
}
