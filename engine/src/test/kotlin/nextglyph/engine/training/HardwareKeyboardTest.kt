package nextglyph.engine.training

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class HardwareKeyboardTest {

    private fun judge(
        virtualDevice: Boolean? = false,
        system: Boolean = false,
        tab: Boolean = false,
        producesCharacter: Boolean = false,
        control: Boolean = false,
        editing: Boolean = false,
    ) = HardwareKeyboard.judge(virtualDevice, system, tab, producesCharacter, control, editing)

    @Nested
    inner class HappyPath {
        @Test
        fun `le clavier a l'ecran ecrit et efface librement`() {
            assertThat(judge(virtualDevice = true, producesCharacter = true)).isEqualTo(HardwareKeyVerdict.PASS)
            assertThat(judge(virtualDevice = true, editing = true)).isEqualTo(HardwareKeyVerdict.PASS)
            assertThat(judge(virtualDevice = true, tab = true, producesCharacter = true)).isEqualTo(HardwareKeyVerdict.PASS)
        }

        @Test
        fun `la tabulation materielle deplace le focus sans rien ecrire`() {
            assertThat(judge(tab = true, producesCharacter = true)).isEqualTo(HardwareKeyVerdict.MOVE_FOCUS)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un clavier materiel ne peut ni ecrire ni effacer ni lancer un raccourci`() {
            assertThat(judge(producesCharacter = true)).isEqualTo(HardwareKeyVerdict.REFUSE)
            assertThat(judge(editing = true)).isEqualTo(HardwareKeyVerdict.REFUSE)
            assertThat(judge(control = true)).isEqualTo(HardwareKeyVerdict.REFUSE)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la navigation et les touches du systeme restent libres`() {
            assertThat(judge()).isEqualTo(HardwareKeyVerdict.PASS)
            assertThat(judge(system = true, producesCharacter = true, editing = true)).isEqualTo(HardwareKeyVerdict.PASS)
            assertThat(judge(system = true, tab = true)).isEqualTo(HardwareKeyVerdict.PASS)
        }

        @Test
        fun `un peripherique inconnu n'est pas tenu pour materiel`() {
            assertThat(judge(virtualDevice = null, producesCharacter = true)).isEqualTo(HardwareKeyVerdict.PASS)
        }
    }
}
