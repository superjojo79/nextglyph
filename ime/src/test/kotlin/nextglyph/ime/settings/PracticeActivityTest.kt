package nextglyph.ime.settings

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.ime.R
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

@ExtendWith(RobolectricExtension::class)
class PracticeActivityTest {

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

    private fun launchScreen(): Pair<org.robolectric.android.controller.ActivityController<PracticeScreenActivity>, PracticeScreenActivity> {
        val controller = support.launch(PracticeScreenActivity::class.java)
        return controller to controller.get()
    }

    @Nested
    inner class HappyPath {

        @Test
        fun `l'écran construit son contenu et ses actions`() {
            // Arrange / Act
            val (controller, activity) = launchScreen()

            // Assert
            assertThat(support.hasText(activity, "contenu initial")).isTrue()
            assertThat(activity.actionsView().visibility).isEqualTo(View.VISIBLE)
            assertThat(activity.actionsView().orientation).isEqualTo(LinearLayout.HORIZONTAL)
            controller.pause().stop().destroy()
        }

        @Test
        fun `le champ expose ses options et refuse collage et remplissage`() {
            // Arrange
            val (controller, activity) = launchScreen()
            val options = TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", calibrate = false)

            // Act
            activity.installField(options)
            val field = activity.currentField()

            // Assert
            assertThat(field).isNotNull
            assertThat(field!!.hint.toString()).isEqualTo(activity.getString(R.string.training_field))
            assertThat(field.privateImeOptions).isEqualTo(options.encode())
            assertThat(field.minHeight).isGreaterThanOrEqualTo(activity.dpForTest(48))
            assertThat(field.isSuggestionsEnabled).isFalse()
            assertThat(field.importantForAutofill).isEqualTo(View.IMPORTANT_FOR_AUTOFILL_NO)
            assertThat(field.onTextContextMenuItem(android.R.id.paste)).isTrue()
            assertThat(field.onTextContextMenuItem(android.R.id.pasteAsPlainText)).isTrue()
            assertThat(field.onTextContextMenuItem(android.R.id.autofill)).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `la ligne de statut affiche puis efface un message`() {
            // Arrange
            val (controller, activity) = launchScreen()
            activity.installField(TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", calibrate = false))

            // Act
            activity.sayMessage(R.string.training_inactive)
            val shown = activity.statusText()
            activity.sayMessage(null)

            // Assert
            assertThat(shown).isEqualTo(activity.getString(R.string.training_inactive))
            assertThat(activity.statusText()).isEmpty()
            controller.pause().stop().destroy()
        }

        @Test
        fun `les lignes de statut sont réservées`() {
            // Arrange
            val (controller, activity) = launchScreen()
            activity.installField(TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", calibrate = false))

            // Act
            activity.reserveLines(2)

            // Assert
            assertThat(activity.statusLines()).isEqualTo(2)
            controller.pause().stop().destroy()
        }

        @Test
        fun `le départ dépend du clavier courant et du marqueur`() {
            // Arrange
            val (controller, activity) = launchScreen()
            support.currentKeyboard(true)

            // Act / Assert
            activity.showStartButton(tag = true)
            assertThat(activity.startEnabled()).isTrue()
            activity.showStartButton(tag = false)
            assertThat(activity.startEnabled()).isFalse()
            activity.showStartButton(tag = true)
            support.currentKeyboard(false)
            activity.refreshStart()
            assertThat(activity.startEnabled()).isFalse()
            support.currentKeyboard(true)
            activity.refreshStart()
            assertThat(activity.startEnabled()).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        fun `le mode normal n'est jamais bloqué`() {
            // Arrange
            support.talkBack(true)

            // Act
            val (controller, activity) = launchScreen()

            // Assert
            assertThat(activity.blockFor(TrainingDisposition.NORMAL)).isNull()
            controller.pause().stop().destroy()
        }

        @Test
        fun `vider l'écran retire le champ et règle les actions`() {
            // Arrange
            val (controller, activity) = launchScreen()
            activity.installField(TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", calibrate = false))

            // Act
            activity.clear(buttons = false, typing = false)

            // Assert
            assertThat(activity.contentView().childCount).isZero()
            assertThat(activity.currentField()).isNull()
            assertThat(activity.actionsView().visibility).isEqualTo(View.GONE)

            // Act
            activity.clear(buttons = true, typing = true)

            // Assert
            assertThat(activity.actionsView().visibility).isEqualTo(View.VISIBLE)
            controller.pause().stop().destroy()
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `un champ qui n'est pas servi par NextGlyph est refusé`() {
            // Arrange
            val (controller, activity) = launchScreen()
            val options = TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", calibrate = false)
            support.serveField(TrainingDisposition.NORMAL, "fr")
            activity.installField(options)
            support.stopServingField()

            // Act
            support.type(activity, "a")

            // Assert
            assertThat(activity.currentField()!!.text.toString()).isEmpty()
            assertThat(activity.statusText()).isEqualTo(activity.getString(R.string.training_inactive))
            controller.pause().stop().destroy()
        }

        @Test
        fun `une disposition différente de celle affichée est refusée`() {
            // Arrange
            val (controller, activity) = launchScreen()
            support.serveField(
                TrainingDisposition.NORMAL,
                "fr",
                extremeShown = ExtremeLayoutKind.CLASSIC,
            )
            activity.installField(TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", calibrate = false))

            // Act
            support.type(activity, "a")

            // Assert
            assertThat(activity.statusText()).isEqualTo(activity.getString(R.string.training_other_layout))
            controller.pause().stop().destroy()
        }

        @Test
        fun `le mode extrême est refusé sous TalkBack`() {
            // Arrange
            support.talkBack(true)
            val (controller, activity) = launchScreen()

            // Act
            activity.installField(
                TrainingFieldOptions(TrainingDisposition.EXTREME_CLASSIC, "fr", calibrate = false),
            )

            // Assert
            assertThat(activity.currentField()).isNull()
            assertThat(support.hasText(activity, activity.getString(R.string.training_extreme_talkback))).isTrue()
            assertThat(activity.restartCount()).isPositive()
            controller.pause().stop().destroy()
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        @Config(qualifiers = "fr-rFR-land")
        fun `le mode extrême est refusé en paysage`() {
            // Arrange
            val (controller, activity) = launchScreen()

            // Act
            activity.installField(
                TrainingFieldOptions(TrainingDisposition.EXTREME_CLASSIC, "fr", calibrate = false),
            )

            // Assert
            assertThat(activity.currentField()).isNull()
            assertThat(support.hasText(activity, activity.getString(R.string.training_extreme_landscape))).isTrue()
            controller.pause().stop().destroy()
        }

        @Test
        @Config(qualifiers = "fr-rFR-land")
        fun `TalkBack prime sur le paysage pour le mode extrême`() {
            // Arrange
            support.talkBack(true)
            val (controller, activity) = launchScreen()

            // Act
            val block = activity.blockFor(TrainingDisposition.EXTREME_CLASSIC)

            // Assert
            assertThat(block).isEqualTo(R.string.training_extreme_talkback)
            controller.pause().stop().destroy()
        }

        @Test
        @Config(qualifiers = "fr-rFR-land")
        fun `les actions passent en colonne en paysage`() {
            // Arrange / Act
            val (controller, activity) = launchScreen()

            // Assert
            assertThat(activity.actionsView().orientation).isEqualTo(LinearLayout.VERTICAL)
            controller.pause().stop().destroy()
        }

        @Test
        fun `le mode extrême disponible accepte un champ en portrait`() {
            // Arrange
            val (controller, activity) = launchScreen()

            // Act
            activity.installField(
                TrainingFieldOptions(TrainingDisposition.EXTREME_ALPHABETIC, "fr", calibrate = false),
            )

            // Assert
            assertThat(activity.currentField()).isNotNull
            assertThat(activity.currentField()!!.privateImeOptions).isEqualTo(
                TrainingFieldOptions(TrainingDisposition.EXTREME_ALPHABETIC, "fr", calibrate = false).encode(),
            )
            controller.pause().stop().destroy()
        }
    }
}

/** Écran minimal qui expose les comportements protégés du socle, sans modifier la production. */
private class PracticeScreenActivity : PracticeActivity() {

    private var restarts = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    override fun render() {
        clearScreen(buttons = true, typing = false)
        text(content, "contenu initial")
    }

    fun installField(options: TrainingFieldOptions) {
        typingBlock(
            Typing(
                options = options,
                text = { "" },
                onText = { null },
                bulkInserted = { false },
                restart = { restarts++ },
                submit = {},
            ),
            extremeBlock(options.disposition),
        )
    }

    fun showStartButton(tag: Boolean) {
        startButton = button(actions, R.string.training_start) {}.apply { this.tag = tag }
        refreshKeyboard()
    }

    fun refreshStart() = refreshKeyboard()

    fun startEnabled(): Boolean = startButton?.isEnabled == true

    fun currentField() = field

    fun statusText(): String = statusTextInternal()

    private fun statusTextInternal(): String = content.children
        .filterIsInstance<android.widget.TextView>()
        .lastOrNull { it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE }?.text?.toString().orEmpty()

    fun statusLines(): Int = content.children
        .filterIsInstance<android.widget.TextView>()
        .lastOrNull { it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE }?.minLines ?: 0

    fun sayMessage(message: Int?) = say(message)

    fun reserveLines(lines: Int) = reserveStatusLines(lines)

    fun blockFor(disposition: TrainingDisposition): Int? = extremeBlock(disposition)

    fun restartCount(): Int = restarts

    fun contentView(): LinearLayout = content

    fun actionsView(): LinearLayout = actions

    fun clear(buttons: Boolean, typing: Boolean) = clearScreen(buttons, typing)

    fun dpForTest(value: Int): Int = dp(value)

    private val android.view.ViewGroup.children: List<android.view.View>
        get() = (0 until childCount).map(::getChildAt)
}