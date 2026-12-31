package nextglyph.engine.training.screen

import nextglyph.engine.training.game.GameState
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class FallingRulesTest {

    private fun settled(state: GameState, countdownMs: Int) = FallingRules.settled(state, countdownMs, 3000, 500)

    @Nested
    inner class HappyPath {
        @Test
        fun `les mots tombent avec les animations et sans TalkBack`() {
            assertThat(FallingRules.canFall(animationsEnabled = true, touchExploration = false)).isTrue()
        }

        @Test
        fun `la place se mesure en jeu`() {
            assertThat(settled(GameState.RUNNING, 3000)).isTrue()
        }

        @Test
        fun `un clavier masque en jeu est signale`() {
            assertThat(FallingRules.tellsHiddenKeyboard(true, false, GameState.RUNNING)).isTrue()
            assertThat(FallingRules.tellsHiddenKeyboard(true, false, GameState.COUNTDOWN)).isTrue()
        }

        @Test
        fun `en paysage les boutons d'une chute sont cote a cote`() {
            assertThat(FallingRules.pairsButtons(true, true, 1f, 1.15f)).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `ni chute sans animations ni sous TalkBack`() {
            assertThat(FallingRules.canFall(animationsEnabled = false, touchExploration = false)).isFalse()
            assertThat(FallingRules.canFall(animationsEnabled = true, touchExploration = true)).isFalse()
        }

        @Test
        fun `une partie ne change pas de mode`() {
            assertThat(FallingRules.modeChanged(falling = true, cramped = false, canFall = false)).isTrue()
            assertThat(FallingRules.modeChanged(falling = false, cramped = false, canFall = true)).isTrue()
        }

        @Test
        fun `rien n'est signale hors de l'ecran, clavier visible, en pause ou a la fin`() {
            assertThat(FallingRules.tellsHiddenKeyboard(false, false, GameState.RUNNING)).isFalse()
            assertThat(FallingRules.tellsHiddenKeyboard(true, true, GameState.RUNNING)).isFalse()
            assertThat(FallingRules.tellsHiddenKeyboard(true, false, GameState.PAUSED)).isFalse()
            assertThat(FallingRules.tellsHiddenKeyboard(true, false, GameState.OVER)).isFalse()
        }

        @Test
        fun `ni en portrait ni sans chute les boutons ne sont apparies`() {
            assertThat(FallingRules.pairsButtons(false, true, 1f, 1.15f)).isFalse()
            assertThat(FallingRules.pairsButtons(true, false, 1f, 1.15f)).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le mode inchange ne l'est pas, ni une chute arretee faute de place`() {
            assertThat(FallingRules.modeChanged(falling = true, cramped = false, canFall = true)).isFalse()
            assertThat(FallingRules.modeChanged(falling = false, cramped = false, canFall = false)).isFalse()
            assertThat(FallingRules.modeChanged(falling = false, cramped = true, canFall = true)).isFalse()
        }

        @Test
        fun `le decompte compte une fois le clavier installe`() {
            assertThat(settled(GameState.COUNTDOWN, 2500)).isTrue()
            assertThat(settled(GameState.COUNTDOWN, 2501)).isFalse()
            assertThat(settled(GameState.PAUSED, 0)).isFalse()
            assertThat(settled(GameState.OVER, 0)).isFalse()
        }

        @Test
        fun `au dela de l'echelle limite les boutons restent l'un sous l'autre`() {
            assertThat(FallingRules.pairsButtons(true, true, 1.15f, 1.15f)).isTrue()
            assertThat(FallingRules.pairsButtons(true, true, 1.16f, 1.15f)).isFalse()
        }
    }
}
