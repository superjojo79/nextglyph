package nextglyph.ime.settings

import android.widget.RadioButton
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.game.FallingBadge
import nextglyph.engine.training.game.FallingGame
import nextglyph.engine.training.game.FallingSpeed
import nextglyph.engine.training.game.GameState
import nextglyph.ime.AppServices
import nextglyph.ime.R
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.junit.jupiter.RobolectricExtension

@ExtendWith(RobolectricExtension::class)
class FallingActivityTest {

    private val support = ScreenTestSupport

    @BeforeEach
    fun prepare() {
        support.resetStorage()
        support.talkBack(false)
        support.animations(true)
        support.currentKeyboard(false)
    }

    @AfterEach
    fun restore() {
        support.talkBack(false)
        support.animations(true)
    }

    private fun launchFalling(
        disposition: TrainingDisposition = TrainingDisposition.NORMAL,
        language: String? = "fr",
    ) = support.launch(FallingActivity::class.java, disposition, language)

    /** La chute impose de piloter la partie sans pomper les images ; son état privé est donc indispensable. */
    private fun game(activity: FallingActivity): FallingGame? =
        support.privateField(activity, "game") as FallingGame?

    private fun startGame(activity: FallingActivity) {
        support.button(activity, activity.getString(R.string.training_start))!!.performClick()
    }

    @Nested
    inner class HappyPath {

        @Test
        fun `le choix présente la vitesse, les badges et la confidentialité`() {
            // Arrange / Act
            val controller = launchFalling()
            val activity = controller.get()
            val radios = support.views(activity).filterIsInstance<RadioButton>().toList()

            // Assert
            assertThat(support.shown(activity).map { it.text.toString() }).contains(
                activity.getString(R.string.falling_intro, FallingGame.WORDS),
                activity.getString(R.string.falling_speed),
                activity.getString(R.string.falling_no_best),
                activity.getString(R.string.race_badges),
                activity.getString(R.string.falling_privacy),
            )
            assertThat(radios.map { it.text.toString() }).containsExactly(
                activity.getString(R.string.falling_speed_slow),
                activity.getString(R.string.falling_speed_normal),
                activity.getString(R.string.falling_speed_fast),
            )
            assertThat(radios.first { it.text.toString() == activity.getString(R.string.falling_speed_slow) }.isChecked).isTrue()
            assertThat(support.button(activity, activity.getString(R.string.training_start))!!.isEnabled).isFalse()
            controller.pause().stop().destroy()
        }

        @Test
        fun `le départ affiche le champ, les compteurs et la zone de chute`() {
            // Arrange
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchFalling()
            val activity = controller.get()

            // Act
            startGame(activity)

            // Assert
            val current = game(activity)
            assertThat(current).isNotNull
            assertThat(current!!.falling).isTrue()
            assertThat(support.field(activity)).isNotNull
            assertThat(support.field(activity)!!.hint.toString()).isEqualTo(activity.getString(R.string.falling_field))
            assertThat(support.views(activity).filterIsInstance<FallingView>().count()).isEqualTo(1)
            assertThat(support.visibleButton(activity, activity.getString(R.string.falling_pause))).isNotNull
            assertThat(
                support.hasText(
                    activity,
                    activity.getString(R.string.falling_counters, current.lives, current.score, current.spawned, current.wordTotal),
                ),
            ).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `les animations coupées donnent un jeu sans chute avec passage`() {
            // Arrange
            support.animations(false)
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchFalling()
            val activity = controller.get()

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.falling_intro_still, FallingGame.WORDS))).isTrue()
            assertThat(support.hasText(activity, activity.getString(R.string.falling_speed))).isFalse()

            // Act
            startGame(activity)

            // Assert
            val current = game(activity)
            assertThat(current).isNotNull
            assertThat(current!!.falling).isFalse()
            assertThat(support.field(activity)).isNotNull
            assertThat(support.views(activity).filterIsInstance<FallingView>().count()).isEqualTo(0)
            assertThat(support.visibleButton(activity, activity.getString(R.string.falling_skip))).isNotNull
            assertThat(
                support.hasText(
                    activity,
                    activity.getString(R.string.falling_counters_still, current.spawned, current.wordTotal),
                ),
            ).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `choisir une vitesse la conserve dans le choix`() {
            // Arrange
            val controller = launchFalling()
            val activity = controller.get()
            val fastTitle = activity.getString(R.string.falling_speed_fast)
            val fast = support.views(activity).filterIsInstance<RadioButton>()
                .first { it.text.toString() == fastTitle }

            // Act
            fast.performClick()
            support.idle()

            // Assert
            val selected = support.views(activity).filterIsInstance<RadioButton>()
                .first { it.text.toString() == fastTitle }
            assertThat(selected.isChecked).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `une partie terminée enregistre le score et les badges`() {
            // Arrange
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchFalling()
            val activity = controller.get()
            startGame(activity)
            val current = game(activity)!!
            repeat(40) { current.advance(100) }
            assertThat(current.state).isEqualTo(GameState.RUNNING)

            // Act
            var guard = 0
            while (current.state != GameState.OVER && guard < 30) {
                val target = current.words.firstOrNull()?.word?.typed ?: break
                support.typeRaw(activity, target)
                guard++
            }
            assertThat(current.state).isEqualTo(GameState.OVER)
            support.idleFor(500)

            // Assert
            assertThat(current.hits).isEqualTo(FallingGame.WORDS)
            assertThat(current.completed).isTrue()
            assertThat(current.score).isPositive()
            assertThat(support.textContaining(activity, activity.getString(R.string.falling_over_completed))).isTrue()
            assertThat(
                support.textContaining(
                    activity,
                    activity.getString(R.string.falling_result, current.hits, current.score),
                ),
            ).isTrue()
            assertThat(support.textContaining(activity, activity.getString(R.string.falling_first_best))).isTrue()
            val scores = AppServices.get(support.app).fallingScores()
            assertThat(scores.best(TrainingDisposition.NORMAL, LayoutKind.AZERTY, "fr", FallingSpeed.SLOW))
                .isEqualTo(current.score)
            assertThat(scores.badges).contains(FallingBadge.FIRST_GAME, FallingBadge.FLAWLESS)
            controller.pause().stop().destroy()
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `TalkBack bloque le mode extrême`() {
            // Arrange
            support.talkBack(true)
            support.currentKeyboard(true)
            val controller = launchFalling(TrainingDisposition.EXTREME_CLASSIC)
            val activity = controller.get()

            // Act
            val start = support.button(activity, activity.getString(R.string.training_start))!!

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.training_extreme_talkback))).isTrue()
            assertThat(start.isEnabled).isFalse()
            start.performClick()
            assertThat(game(activity)).isNull()
            assertThat(support.field(activity)).isNull()
            controller.pause().stop().destroy()
        }

        @Test
        fun `un changement de disposition arrête la partie et l'explique`() {
            // Arrange
            support.animations(false)
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchFalling()
            val activity = controller.get()
            startGame(activity)
            support.type(activity, "a")

            // Act
            AppServices.get(support.app).trainingLayout = LayoutKind.QWERTY
            support.type(activity, "b")
            support.idle()

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.falling_layout_changed))).isTrue()
            assertThat(game(activity)).isNull()
            controller.pause().stop().destroy()
        }

        @Test
        fun `un champ non servi refuse la frappe`() {
            // Arrange
            support.animations(false)
            support.currentKeyboard(true)
            val controller = launchFalling()
            val activity = controller.get()
            startGame(activity)

            // Act
            support.type(activity, "a")

            // Assert
            assertThat(support.field(activity)!!.text.toString()).isEmpty()
            assertThat(support.hasText(activity, activity.getString(R.string.training_inactive))).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `une langue retirée des réglages ferme l'écran`() {
            // Arrange
            val controller = launchFalling()
            val activity = controller.get()
            AppServices.get(support.app).preferences.edit()
                .putString(KeyboardSettings.KEY_LANGUAGES, "en")
                .commit()

            // Act
            controller.pause().resume()

            // Assert
            assertThat(activity.isFinishing).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `le départ reste impossible sans le clavier NextGlyph`() {
            // Arrange
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchFalling()
            val activity = controller.get()

            // Act
            val start = support.button(activity, activity.getString(R.string.training_start))!!

            // Assert
            assertThat(start.isEnabled).isFalse()
            start.performClick()
            assertThat(game(activity)).isNull()
            assertThat(support.field(activity)).isNull()
            controller.pause().stop().destroy()
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `une langue inconnue retombe sur la première langue active`() {
            // Arrange / Act
            val controller = launchFalling(language = "zz")
            val activity = controller.get()

            // Assert
            assertThat(
                support.hasText(
                    activity,
                    activity.getString(
                        R.string.race_setup,
                        activity.getString(R.string.heatmap_surface_normal),
                        activity.getString(R.string.pref_language_fr),
                    ),
                ),
            ).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `le jeu sans chute affiche un mot à la fois`() {
            // Arrange
            support.animations(false)
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchFalling()
            val activity = controller.get()
            startGame(activity)

            // Act
            val current = game(activity)!!

            // Assert
            assertThat(current.spawned).isEqualTo(1)
            assertThat(current.words).hasSize(1)
            assertThat(support.shown(activity).any { it.text.toString() == current.words.single().word.shown }).isTrue()
            controller.pause().stop().destroy()
        }
    }
}