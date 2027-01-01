package nextglyph.engine.training.screen

import nextglyph.engine.training.game.Ghost
import nextglyph.engine.training.game.RaceOutcome
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class RaceRulesTest {

    private val record = Ghost(listOf(100, 300))

    @Nested
    inner class HappyPath {
        @Test
        fun `l'avancement du fantome expose les mots finis et la part de la barre`() {
            val progress = RaceRules.ghostProgress(record, started = true, elapsedMs = 250, animated = true)

            assertThat(progress.wordsDone).isEqualTo(1)
            assertThat(progress.fraction).isEqualTo(0.75)
        }

        @Test
        fun `avec les animations la barre avance dans le mot en cours`() {
            assertThat(RaceRules.ghostProgress(record, started = true, elapsedMs = 250, animated = true))
                .isEqualTo(GhostProgress(1, 0.75))
        }

        @Test
        fun `arriver avant le fantome sans battre le record est signale`() {
            assertThat(RaceRules.arrivedBeforeGhost(RaceOutcome.NOT_BEATEN, 399, 400)).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une course non partie laisse le fantome au depart`() {
            assertThat(RaceRules.ghostProgress(record, started = false, elapsedMs = 250, animated = true))
                .isEqualTo(GhostProgress(0, 0.0))
        }

        @Test
        fun `un record battu n'annonce pas d'arrivee avant le fantome`() {
            assertThat(RaceRules.arrivedBeforeGhost(RaceOutcome.RECORD_BEATEN, 399, 400)).isFalse()
        }

        @Test
        fun `sans record il n'y a pas de fantome a devancer`() {
            assertThat(RaceRules.arrivedBeforeGhost(RaceOutcome.NOT_BEATEN, 399, null)).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans les animations la barre saute d'un mot a l'autre`() {
            assertThat(RaceRules.ghostProgress(record, started = true, elapsedMs = 399, animated = false))
                .isEqualTo(GhostProgress(1, 0.5))
        }

        @Test
        fun `au temps du record la barre est pleine`() {
            assertThat(RaceRules.ghostProgress(record, started = true, elapsedMs = 400, animated = false))
                .isEqualTo(GhostProgress(2, 1.0))
        }

        @Test
        fun `a temps egal le joueur n'est pas avant le fantome`() {
            assertThat(RaceRules.arrivedBeforeGhost(RaceOutcome.NOT_BEATEN, 400, 400)).isFalse()
        }
    }
}
