package nextglyph.engine.extreme

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class FreeModeStateTest {

    private val tap = 300L

    @Nested
    inner class HappyPath {
        @Test
        fun `le mode magique est l'état initial`() {
            assertThat(FreeModeState().mode).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `un appui rend toutes les lettres pour un mot`() {
            val state = FreeModeState()

            assertThat(state.press(1000, tap)).isEqualTo(FreeMode.WORD)
            assertThat(state.mode).isEqualTo(FreeMode.WORD)
        }

        @Test
        fun `un double appui verrouille`() {
            val state = FreeModeState()

            state.press(1000, tap)

            assertThat(state.press(1200, tap)).isEqualTo(FreeMode.LOCKED)
        }

        @Test
        fun `un deuxième appui après le délai revient au mode magique`() {
            val state = FreeModeState()

            state.press(1000, tap)

            assertThat(state.press(2000, tap)).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `un appui sur l'état verrouillé revient au mode magique`() {
            val state = FreeModeState()
            state.press(1000, tap)
            state.press(1100, tap)

            assertThat(state.press(1150, tap)).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `l'appui long verrouille directement`() {
            val state = FreeModeState()

            state.lock()

            assertThat(state.mode).isEqualTo(FreeMode.LOCKED)
        }

        @Test
        fun `la fin du mot ne fait retomber que le mode un mot`() {
            val word = FreeModeState().also { it.press(0, tap) }
            val locked = FreeModeState().also { it.lock() }
            val magic = FreeModeState()

            word.endWord()
            locked.endWord()
            magic.endWord()

            assertThat(word.mode).isEqualTo(FreeMode.MAGIC)
            assertThat(locked.mode).isEqualTo(FreeMode.LOCKED)
            assertThat(magic.mode).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `un nouveau champ lève le verrou`() {
            val state = FreeModeState().also { it.lock() }

            state.reset()

            assertThat(state.mode).isEqualTo(FreeMode.MAGIC)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un délai de double appui négatif est refusé`() {
            assertThatThrownBy { FreeModeState().press(0, -1) }
                .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("double appui")
        }

        @Test
        fun `la fin du mot ne change pas le mode magique`() {
            val state = FreeModeState()

            state.endWord()

            assertThat(state.mode).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `après la fin du mot, un appui aussitôt ne verrouille pas`() {
            val state = FreeModeState()
            state.press(1000, tap)
            state.endWord()

            // L'instant du premier appui est oublié : cet appui ouvre un nouveau mot.
            assertThat(state.press(1100, tap)).isEqualTo(FreeMode.WORD)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un second appui exactement au délai verrouille encore`() {
            val state = FreeModeState()
            state.press(1000, tap)

            assertThat(state.press(1300, tap)).isEqualTo(FreeMode.LOCKED)
        }

        @Test
        fun `un second appui une milliseconde après le délai revient au mode magique`() {
            val state = FreeModeState()
            state.press(1000, tap)

            assertThat(state.press(1301, tap)).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `un délai nul n'accepte que deux appuis au même instant`() {
            val simultaneous = FreeModeState().also { it.press(500, 0) }
            val later = FreeModeState().also { it.press(500, 0) }

            assertThat(simultaneous.press(500, 0)).isEqualTo(FreeMode.LOCKED)
            assertThat(later.press(501, 0)).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `l'appui long écrase le mode un mot`() {
            val state = FreeModeState().also { it.press(0, tap) }

            state.lock()

            assertThat(state.mode).isEqualTo(FreeMode.LOCKED)
            assertThat(state.press(1, tap)).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `un appui très ancien ne verrouille pas`() {
            val state = FreeModeState()
            state.press(0L, tap)

            assertThat(state.press(Long.MAX_VALUE / 2, tap)).isEqualTo(FreeMode.MAGIC)
        }
    }
}
