package nextglyph.engine.training.screen

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ResultRulesTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `un score depasse est un nouveau meilleur`() {
            assertThat(ResultRules.bestLine(newBest = true, bestBefore = 100)).isEqualTo(BestLine.NEW_BEST)
        }

        @Test
        fun `sans depassement le meilleur est rappele`() {
            assertThat(ResultRules.bestLine(newBest = false, bestBefore = 100)).isEqualTo(BestLine.BEST)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans meilleur ni nouveau score rien n'est annonce comme record`() {
            assertThat(ResultRules.bestLine(newBest = false, bestBefore = null)).isEqualTo(BestLine.NONE)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le premier score est un premier meilleur`() {
            assertThat(ResultRules.bestLine(newBest = true, bestBefore = null)).isEqualTo(BestLine.FIRST_BEST)
        }

        @Test
        fun `un meilleur de zero compte comme un meilleur`() {
            assertThat(ResultRules.bestLine(newBest = true, bestBefore = 0)).isEqualTo(BestLine.NEW_BEST)
        }
    }
}
