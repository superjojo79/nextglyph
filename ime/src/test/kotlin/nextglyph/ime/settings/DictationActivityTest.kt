package nextglyph.ime.settings

import android.media.AudioManager
import android.speech.tts.Voice
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.game.DictationSession
import nextglyph.engine.training.game.DictationWords
import nextglyph.ime.AppServices
import nextglyph.ime.R
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.Shadows
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale

@ExtendWith(RobolectricExtension::class)
class DictationActivityTest {

    private val support = ScreenTestSupport

    @BeforeEach
    fun prepare() {
        support.resetStorage()
        support.talkBack(false)
        support.animations(true)
        support.currentKeyboard(false)
        ShadowTextToSpeech.reset()
    }

    @AfterEach
    fun restore() {
        support.talkBack(false)
        ShadowTextToSpeech.reset()
    }

    private fun installFrenchVoice() {
        ShadowTextToSpeech.addVoice(
            Voice("fr-test", Locale.FRENCH, Voice.QUALITY_HIGH, Voice.LATENCY_LOW, false, emptySet()),
        )
    }

    private fun launchDictation(
        disposition: TrainingDisposition = TrainingDisposition.NORMAL,
        language: String? = "fr",
    ) = support.launch(DictationActivity::class.java, disposition, language)

    private fun audioReady(activity: DictationActivity, focusGranted: Boolean = true) {
        val audio = activity.getSystemService(AudioManager::class.java)
        val shadow = Shadows.shadowOf(audio)
        shadow.setStreamVolume(7)
        shadow.setNextFocusRequestResponse(
            if (focusGranted) AudioManager.AUDIOFOCUS_REQUEST_GRANTED else AudioManager.AUDIOFOCUS_REQUEST_FAILED,
        )
    }

    /** Le mot dicté est masqué : la session privée donne celui à saisir. */
    private fun session(activity: DictationActivity): DictationSession? =
        support.privateField(activity, "session") as DictationSession?

    /** Laisse le moteur factice publier ses voix avant l'accusé de démarrage. */
    private fun readyVoice(activity: DictationActivity) {
        support.idle()
        activity.onInit(true)
        support.idle()
    }

    private fun startSession(activity: DictationActivity) {
        audioReady(activity)
        support.button(activity, activity.getString(R.string.training_start))!!.performClick()
        support.idle()
    }

    @Nested
    inner class HappyPath {

        @Test
        fun `le choix présente la voix, le score et les avertissements`() {
            // Arrange / Act
            val controller = launchDictation()
            val activity = controller.get()

            // Assert
            assertThat(support.shown(activity).map { it.text.toString() }).contains(
                activity.getString(R.string.dictation_intro, DictationWords.SESSION_SIZE),
                activity.getString(R.string.dictation_voice_starting),
                activity.getString(R.string.dictation_audio),
                activity.getString(R.string.falling_no_best),
                activity.getString(R.string.dictation_engine),
                activity.getString(R.string.dictation_privacy),
            )
            assertThat(support.visibleButton(activity, activity.getString(R.string.dictation_voice_settings))).isNull()
            assertThat(support.visibleButton(activity, activity.getString(R.string.dictation_voice_retry))).isNull()
            assertThat(support.visibleButton(activity, activity.getString(R.string.race_open))).isNotNull
            assertThat(support.button(activity, activity.getString(R.string.training_start))!!.isEnabled).isFalse()
            controller.pause().stop().destroy()
        }

        @Test
        fun `une voix française prête efface le démarrage et active le départ`() {
            // Arrange
            installFrenchVoice()
            support.currentKeyboard(true)
            val controller = launchDictation()
            val activity = controller.get()

            // Act
            readyVoice(activity)

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.dictation_voice_starting))).isFalse()
            assertThat(support.visibleButton(activity, activity.getString(R.string.dictation_voice_retry))).isNull()
            assertThat(support.visibleButton(activity, activity.getString(R.string.dictation_voice_settings))).isNull()
            assertThat(support.button(activity, activity.getString(R.string.training_start))!!.isEnabled).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `le départ dicte le mot et affiche les compteurs`() {
            // Arrange
            installFrenchVoice()
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchDictation()
            val activity = controller.get()
            readyVoice(activity)

            // Act
            startSession(activity)

            // Assert
            val current = session(activity)
            assertThat(current).isNotNull
            val item = current!!.current
            assertThat(item).isNotNull
            assertThat(support.field(activity)).isNotNull
            assertThat(support.field(activity)!!.hint.toString()).isEqualTo(activity.getString(R.string.dictation_field))
            assertThat(support.field(activity)!!.privateImeOptions).isEqualTo(
                TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", calibrate = false).encode(),
            )
            assertThat(
                support.hasText(
                    activity,
                    activity.getString(R.string.dictation_counters, 1, current.items.size, current.score),
                ),
            ).isTrue()
            assertThat(support.visibleButton(activity, activity.getString(R.string.dictation_listen))).isNotNull
            assertThat(support.shown(activity).any { it.text.toString().contains("_____") }).isTrue()
            val speech = ShadowTextToSpeech.getLastTextToSpeechInstance()
            assertThat(speech).isNotNull
            assertThat(Shadows.shadowOf(speech!!).lastSpokenText).isEqualTo(item!!.spoken.first())
            controller.pause().stop().destroy()
        }

        @Test
        fun `un mot exact suivi d'une espace donne le verdict et passe au suivant`() {
            // Arrange
            installFrenchVoice()
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchDictation()
            val activity = controller.get()
            readyVoice(activity)
            startSession(activity)
            val word = session(activity)!!.current!!.word

            // Act
            support.type(activity, "$word ")
            support.idle()

            // Assert
            val current = session(activity)!!
            assertThat(current.index).isEqualTo(1)
            assertThat(support.hasText(activity, activity.getString(R.string.dictation_right, word))).isTrue()
            assertThat(
                support.hasText(
                    activity,
                    activity.getString(R.string.dictation_counters, 2, current.items.size, current.score),
                ),
            ).isTrue()
            controller.pause().stop().destroy()
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `l'expiration du démarrage affiche l'échec et permet de réessayer`() {
            // Arrange
            val controller = launchDictation()
            val activity = controller.get()

            // Act
            support.idleFor(8_100)

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.dictation_voice_failed))).isTrue()
            assertThat(support.visibleButton(activity, activity.getString(R.string.dictation_voice_retry))).isNotNull
            assertThat(support.visibleButton(activity, activity.getString(R.string.dictation_voice_settings))).isNotNull
            controller.pause().stop().destroy()
        }

        @Test
        fun `TalkBack bloque le mode extrême`() {
            // Arrange
            installFrenchVoice()
            support.talkBack(true)
            support.currentKeyboard(true)
            val controller = launchDictation(TrainingDisposition.EXTREME_CLASSIC)
            val activity = controller.get()

            // Act
            readyVoice(activity)
            val start = support.button(activity, activity.getString(R.string.training_start))!!

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.training_extreme_talkback))).isTrue()
            assertThat(start.isEnabled).isFalse()
            assertThat(start.tag).isEqualTo(false)
            start.performClick()
            assertThat(support.field(activity)).isNull()
            controller.pause().stop().destroy()
        }

        @Test
        fun `un volume nul explique que le mot n'est pas dit`() {
            // Arrange
            installFrenchVoice()
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchDictation()
            val activity = controller.get()
            readyVoice(activity)
            audioReady(activity)
            Shadows.shadowOf(activity.getSystemService(AudioManager::class.java)).setStreamVolume(0)

            // Act
            support.button(activity, activity.getString(R.string.training_start))!!.performClick()
            support.idle()

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.dictation_volume))).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `un focus audio refusé explique le silence`() {
            // Arrange
            installFrenchVoice()
            support.currentKeyboard(true)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            val controller = launchDictation()
            val activity = controller.get()
            readyVoice(activity)
            audioReady(activity, focusGranted = false)

            // Act
            support.button(activity, activity.getString(R.string.training_start))!!.performClick()
            support.idle()

            // Assert
            assertThat(support.hasText(activity, activity.getString(R.string.dictation_focus))).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `une langue retirée des réglages ferme l'écran`() {
            // Arrange
            val controller = launchDictation()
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
            installFrenchVoice()
            support.currentKeyboard(true)
            val controller = launchDictation()
            val activity = controller.get()
            readyVoice(activity)

            // Act
            startSession(activity)
            support.type(activity, "a")

            // Assert
            assertThat(support.field(activity)!!.text.toString()).isEmpty()
            assertThat(support.hasText(activity, activity.getString(R.string.training_inactive))).isTrue()
            controller.pause().stop().destroy()
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `le départ reste impossible tant que la voix démarre`() {
            // Arrange
            val controller = launchDictation()
            val activity = controller.get()

            // Act
            val start = support.button(activity, activity.getString(R.string.training_start))!!

            // Assert
            assertThat(start.tag).isEqualTo(false)
            assertThat(start.isEnabled).isFalse()
            controller.pause().stop().destroy()
        }

        @Test
        fun `une langue inconnue retombe sur la première langue active`() {
            // Arrange / Act
            val controller = launchDictation(language = "zz")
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
    }
}