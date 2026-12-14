package nextglyph.tools.analysis.nc2

import nextglyph.tools.analysis.noisy.KeyOffsets
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class OffsetLearnerTest {
    private fun prior(x: Double, y: Double): KeyOffsets {
        val xs = DoubleArray(26) { x }
        val ys = DoubleArray(26) { y }
        return KeyOffsets(xs, ys)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `sans observation le résultat est le point de départ`() {
            val learner = OffsetLearner(prior(0.3, -0.2))

            assertThat(learner.offsets().dx('f')).isEqualTo(0.3)
            assertThat(learner.offsets().dy('f')).isEqualTo(-0.2)
        }

        @Test
        fun `la moyenne observée est tirée vers zéro par le poids du point de départ`() {
            val learner = OffsetLearner(KeyOffsets.NONE, 10.0)
            repeat(10) { learner.add('f', 0.2, -0.1) }

            assertThat(learner.offsets().dx('f')).isCloseTo(0.1, Offset.offset(1e-9))
            assertThat(learner.offsets().dy('f')).isCloseTo(-0.05, Offset.offset(1e-9))
            assertThat(learner.offsets().dx('g')).isZero()
        }

        @Test
        fun `le point de départ pèse comme autant de frappes`() {
            val learner = OffsetLearner(prior(0.3, 0.0), 10.0)
            repeat(10) { learner.add('f', 0.2, 0.0) }

            assertThat(learner.offsets().dx('f')).isCloseTo(0.25, Offset.offset(1e-9))
        }

        @Test
        fun `une frappe pondérée compte pour son poids`() {
            val learner = OffsetLearner(KeyOffsets.NONE, 1.0)
            learner.add('f', 1.0, 0.0, 0.5)

            assertThat(learner.observations('f')).isEqualTo(0.5)
            assertThat(learner.offsets().dx('f')).isCloseTo(0.5 / 1.5, Offset.offset(1e-9))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un poids de départ nul ou négatif est refusé`() {
            assertThatThrownBy { OffsetLearner(KeyOffsets.NONE, 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { OffsetLearner(KeyOffsets.NONE, Double.NaN) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une lettre hors a à z est refusée`() {
            assertThatThrownBy { OffsetLearner().add('é', 0.0, 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { OffsetLearner().add('{', 0.0, 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un poids de frappe nul ou infini est refusé`() {
            assertThatThrownBy { OffsetLearner().add('f', 0.0, 0.0, 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { OffsetLearner().add('f', 0.0, 0.0, Double.POSITIVE_INFINITY) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une lettre hors a à z n'a pas d'observation`() {
            assertThat(OffsetLearner().observations('é')).isZero()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les lettres a et z sont apprises séparément`() {
            val learner = OffsetLearner(KeyOffsets.NONE, 1.0)
            learner.add('a', 1.0, 0.0)
            learner.add('z', -1.0, 0.0)

            assertThat(learner.offsets().dx('a')).isEqualTo(0.5)
            assertThat(learner.offsets().dx('z')).isEqualTo(-0.5)
        }

        @Test
        fun `la lettre a est comptée juste avant z`() {
            val learner = OffsetLearner()
            learner.add('a', 0.0, 0.0)

            assertThat(learner.observations('a')).isEqualTo(1.0)
            assertThat(learner.observations('b')).isZero()
        }
    }
}
