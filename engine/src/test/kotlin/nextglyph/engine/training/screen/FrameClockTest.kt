package nextglyph.engine.training.screen

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class FrameClockTest {

    private val clock = FrameClock()

    @Nested
    inner class HappyPath {
        @Test
        fun `les images comptent le temps qui les separe`() {
            clock.elapsedMs(5_000_000)

            assertThat(clock.elapsedMs(21_000_000)).isEqualTo(16)
            assertThat(clock.elapsedMs(37_000_000)).isEqualTo(16)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `apres une remise a zero l'arret ne compte pas`() {
            clock.elapsedMs(1_000_000)
            clock.reset()

            assertThat(clock.elapsedMs(9_000_000_000)).isZero()
            assertThat(clock.elapsedMs(9_002_000_000)).isEqualTo(2)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la premiere image ne compte rien, meme a l'instant zero`() {
            assertThat(clock.elapsedMs(0)).isZero()
            assertThat(clock.elapsedMs(1_000_000)).isEqualTo(1)
        }

        @Test
        fun `les fractions de milliseconde ne sont pas perdues`() {
            clock.elapsedMs(0)

            assertThat(clock.elapsedMs(1_500_000)).isEqualTo(1)
            assertThat(clock.elapsedMs(2_000_000)).isEqualTo(1)
        }
    }
}
