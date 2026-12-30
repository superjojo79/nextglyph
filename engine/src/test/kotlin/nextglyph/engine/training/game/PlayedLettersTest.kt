package nextglyph.engine.training.game

import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class PlayedLettersTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `la premiere frappe fige l'ordre`() {
            val letters = PlayedLetters()

            assertThat(letters.accept(LayoutKind.QWERTY)).isTrue()
            assertThat(letters.accept(LayoutKind.QWERTY)).isTrue()
            assertThat(letters.value).isEqualTo(LayoutKind.QWERTY)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un ordre qui change est refuse et le premier reste`() {
            val letters = PlayedLetters()
            letters.accept(LayoutKind.AZERTY)

            assertThat(letters.accept(LayoutKind.QWERTY)).isFalse()
            assertThat(letters.value).isEqualTo(LayoutKind.AZERTY)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `avant toute frappe et apres remise a zero il n'y a pas d'ordre`() {
            val letters = PlayedLetters()
            assertThat(letters.value).isNull()
            letters.accept(LayoutKind.AZERTY)

            letters.reset()

            assertThat(letters.value).isNull()
            assertThat(letters.accept(LayoutKind.QWERTY)).isTrue()
        }
    }
}
