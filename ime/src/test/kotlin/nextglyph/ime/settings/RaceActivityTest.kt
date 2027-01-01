package nextglyph.ime.settings

import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.ime.AppServices
import nextglyph.ime.R
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowSystemClock
import java.util.concurrent.TimeUnit

@ExtendWith(RobolectricExtension::class)
class RaceActivityTest {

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

    private fun launchRace(
        disposition: TrainingDisposition = TrainingDisposition.NORMAL,
        language: String? = "fr",
    ) = support.launch(RaceActivity::class.java, disposition, language)

    private fun startRace(activity: RaceActivity) {
        support.button(activity, activity.getString(R.string.training_start))!!.performClick()
        support.idle()
    }

    private fun containsPrefixedText(activity: RaceActivity, resource: Int): Boolean {
        val marker = "\u0000"
        val prefix = activity.getString(resource, marker).substringBefore(marker)
        return support.shown(activity).any { it.text.toString().startsWith(prefix) }
    }

    @Nested
    inner class HappyPath {

        @Test
        fun `le choix présente la phrase, les badges et le départ`() {
            // Arrange
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchRace()
            val activity = controller.get()
            val count = support.sentences(activity, "fr").size

            // Act
            val shown = support.shown(activity).map { it.text.toString() }

            // Assert
            assertThat(shown).contains(
                activity.getString(R.string.race_intro),
                activity.getString(
                    R.string.race_setup,
                    activity.getString(R.string.heatmap_surface_normal),
                    activity.getString(R.string.pref_language_fr),
                ),
                activity.getString(R.string.training_progress, 1, count),
                support.sentences(activity, "fr").first().text,
                activity.getString(R.string.race_no_record),
                activity.getString(R.string.race_badges),
                activity.getString(R.string.race_privacy),
            )
            assertThat(support.visibleButton(activity, activity.getString(R.string.race_previous))).isNotNull
            assertThat(support.visibleButton(activity, activity.getString(R.string.race_next))).isNotNull
            assertThat(support.visibleButton(activity, activity.getString(R.string.training_start))!!.isEnabled).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `la navigation change de phrase et boucle aux extrémités`() {
            // Arrange
            val controller = launchRace()
            val activity = controller.get()
            val sentences = support.sentences(activity, "fr")
            val count = sentences.size

            // Act
            support.button(activity, activity.getString(R.string.race_next))!!.performClick()
            support.idle()

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.training_progress, 2, count))).isTrue()
            assertThat(support.hasText(activity, sentences[1].text)).isTrue()

            // Act
            support.button(activity, activity.getString(R.string.race_previous))!!.performClick()
            support.idle()

            // Assert
            assertThat(support.hasText(activity, sentences.first().text)).isTrue()

            // Act
            support.button(activity, activity.getString(R.string.race_previous))!!.performClick()
            support.idle()

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.training_progress, count, count))).isTrue()
            assertThat(support.hasText(activity, sentences.last().text)).isTrue()

            // Act
            support.button(activity, activity.getString(R.string.race_next))!!.performClick()
            support.idle()

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.training_progress, 1, count))).isTrue()
            assertThat(support.hasText(activity, sentences.first().text)).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `le départ affiche le champ et les commandes de course`() {
            // Arrange
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchRace()
            val activity = controller.get()

            // Act
            startRace(activity)
            val field = support.field(activity)

            // Assert
            assertThat(field).isNotNull
            assertThat(field!!.hint.toString()).isEqualTo(activity.getString(R.string.training_field))
            assertThat(field.privateImeOptions).isEqualTo(
                TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", calibrate = false).encode(),
            )
            assertThat(support.visibleButton(activity, activity.getString(R.string.training_quit))).isNotNull
            assertThat(support.visibleButton(activity, activity.getString(R.string.race_restart))).isNotNull
            controller.pause().stop().destroy()
        }

        @Test
        fun `une phrase juste enregistre le record et propose de rejouer`() {
            // Arrange
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchRace()
            val activity = controller.get()
            val sentence = support.sentences(activity, "fr").first()
            startRace(activity)

            // Act
            // Robolectric fige l'horloge : sans avance entre les lettres, le record aurait une durée nulle.
            for (character in sentence.text) {
                support.typeRaw(activity, character.toString())
                ShadowSystemClock.advanceBy(10, TimeUnit.MILLISECONDS)
            }
            support.idle()

            // Assert
            assertThat(AppServices.get(support.app).gameRecords().size).isEqualTo(1)
            assertThat(support.visibleButton(activity, activity.getString(R.string.race_again))).isNotNull
            assertThat(containsPrefixedText(activity, R.string.race_record)).isTrue()
            assertThat(support.textContaining(activity, activity.getString(R.string.race_first_record))).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `une erreur de frappe demande une correction`() {
            // Arrange
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchRace()
            val activity = controller.get()
            val wrong = "x".repeat(support.sentences(activity, "fr").first().text.length)
            startRace(activity)

            // Act
            support.type(activity, wrong)

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.race_not_right))).isTrue()
            assertThat(support.field(activity)!!.text.toString()).isEqualTo(wrong)
            controller.pause().stop().destroy()
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `TalkBack bloque le mode extrême et désactive le départ`() {
            // Arrange
            support.talkBack(true)
            support.currentKeyboard(true)
            val controller = launchRace(TrainingDisposition.EXTREME_CLASSIC)
            val activity = controller.get()

            // Act
            val start = support.button(activity, activity.getString(R.string.training_start))!!

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.training_extreme_talkback))).isTrue()
            assertThat(start.isEnabled).isFalse()
            assertThat(start.tag).isEqualTo(false)

            // Act
            start.performClick()
            support.idle()

            // Assert
            assertThat(support.field(activity)).isNull()
            controller.pause().stop().destroy()
        }

        @Test
        @Config(qualifiers = "fr-rFR-land")
        fun `le paysage bloque le mode extrême`() {
            // Arrange
            support.currentKeyboard(true)
            val controller = launchRace(TrainingDisposition.EXTREME_ALPHABETIC)
            val activity = controller.get()

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.training_extreme_landscape))).isTrue()
            assertThat(support.button(activity, activity.getString(R.string.training_start))!!.isEnabled).isFalse()
            controller.pause().stop().destroy()
        }

        @Test
        fun `une langue retirée des réglages ferme l'écran`() {
            // Arrange
            val controller = launchRace()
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
        fun `un champ non servi refuse la frappe`() {
            // Arrange
            support.currentKeyboard(true)
            val controller = launchRace()
            val activity = controller.get()
            startRace(activity)

            // Act
            support.type(activity, "P")

            // Assert
            assertThat(support.field(activity)!!.text.toString()).isEmpty()
            assertThat(support.hasText(activity, activity.getString(R.string.training_inactive))).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `le départ reste impossible sans le clavier NextGlyph`() {
            // Arrange
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchRace()
            val activity = controller.get()

            // Act
            val start = support.button(activity, activity.getString(R.string.training_start))!!

            // Assert
            assertThat(start.isEnabled).isFalse()
            start.performClick()
            assertThat(support.field(activity)).isNull()
            controller.pause().stop().destroy()
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `une langue inconnue retombe sur la première langue active`() {
            // Arrange / Act
            val controller = launchRace(language = "zz")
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
            assertThat(support.hasText(activity, support.sentences(activity, "fr").first().text)).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `la première phrase française reste celle du fichier livré`() {
            // Arrange / Act
            val controller = launchRace()
            val activity = controller.get()
            val first = support.sentences(activity, "fr").first()

            // Assert
            assertThat(first.text).isEqualTo("Portez ce vieux whisky au juge blond qui fume.")
            assertThat(first.id).isEqualTo(4_037_616L)
            controller.pause().stop().destroy()
        }
    }
}