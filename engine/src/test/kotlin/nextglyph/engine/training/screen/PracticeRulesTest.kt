package nextglyph.engine.training.screen

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class PracticeRulesTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `le mode extreme est travaillable en portrait sans TalkBack`() {
            assertThat(PracticeRules.extremeBlock(extreme = true, touchExploration = false, landscape = false)).isNull()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `TalkBack bloque le mode extreme`() {
            assertThat(PracticeRules.extremeBlock(extreme = true, touchExploration = true, landscape = false))
                .isEqualTo(ExtremeBlock.TALKBACK)
        }

        @Test
        fun `le paysage bloque le mode extreme`() {
            assertThat(PracticeRules.extremeBlock(extreme = true, touchExploration = false, landscape = true))
                .isEqualTo(ExtremeBlock.LANDSCAPE)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `TalkBack est dit avant le paysage`() {
            assertThat(PracticeRules.extremeBlock(extreme = true, touchExploration = true, landscape = true))
                .isEqualTo(ExtremeBlock.TALKBACK)
        }

        @Test
        fun `la disposition normale n'est jamais bloquee`() {
            assertThat(PracticeRules.extremeBlock(extreme = false, touchExploration = true, landscape = true)).isNull()
        }
    }
}
