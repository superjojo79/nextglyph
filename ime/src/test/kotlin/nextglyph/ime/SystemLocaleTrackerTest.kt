package nextglyph.ime

import nextglyph.engine.lexicon.EnglishVariant
import nextglyph.ime.settings.KeyboardSettings
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.Locale

class SystemLocaleTrackerTest {

    private val french = listOf("fr-FR")
    private val english = listOf("en-US")
    private val spanish = listOf("es-ES")
    private val dutch = listOf("nl-NL")
    private val settings = KeyboardSettings(languages = listOf("es", "nl"))

    @Nested
    inner class HappyPath {
        @Test
        fun `du francais a l'anglais, la langue de depart et le separateur suivent`() {
            val tracker = SystemLocaleTracker(french)

            val change = tracker.follow(english, KeyboardSettings(), subtypeTag = null)

            assertThat(change).isEqualTo(SystemLocaleChange(decimal = '.', startLanguageChanged = true))
        }

        @Test
        fun `la variante anglaise suit une locale anglaise secondaire`() {
            val before = listOf("fr-FR", "en-US")
            val after = listOf("fr-FR", "en-GB")
            val tracker = SystemLocaleTracker(before)

            val change = tracker.follow(after, KeyboardSettings(), null)

            // La première langue ne bouge pas : le changement doit pourtant être signalé, pour recharger le lexique.
            assertThat(change).isEqualTo(SystemLocaleChange(decimal = ',', startLanguageChanged = false))
            assertThat(KeyboardSettings().englishVariantFor(before)).isEqualTo(EnglishVariant.US)
            assertThat(KeyboardSettings().englishVariantFor(after)).isEqualTo(EnglishVariant.UK)
        }

        @Test
        fun `de l'espagnol au neerlandais, la langue de depart reste celle des reglages`() {
            // Une langue de paquet n'est jamais choisie par la langue du système (LexiconLanguage.choose).
            val change = SystemLocaleTracker(spanish).follow(dutch, settings, null)

            assertThat(change).isEqualTo(SystemLocaleChange(decimal = ',', startLanguageChanged = false))
        }

        @Test
        fun `le separateur decimal suit la region et non la seule langue`() {
            val tracker = SystemLocaleTracker(listOf("fr-BE"))

            val change = tracker.follow(listOf("fr-CH"), settings, null)

            assertThat(change?.decimal).isEqualTo(DecimalSeparators.preferred(Locale.forLanguageTag("fr-CH")))
            assertThat(change?.startLanguageChanged).isFalse()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une liste inchangee ne demande rien`() {
            val tracker = SystemLocaleTracker(spanish)

            assertThat(tracker.follow(listOf("es-ES"), settings, null)).isNull()
        }

        @Test
        fun `une langue de depart choisie dans les reglages ne suit pas le systeme`() {
            val chosen = KeyboardSettings(preferredLanguage = "fr")

            val change = SystemLocaleTracker(french).follow(english, chosen, null)

            assertThat(change?.startLanguageChanged).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans locale au depart, la premiere connue est un changement, une seule fois`() {
            val tracker = SystemLocaleTracker()

            assertThat(tracker.follow(emptyList(), settings, null)).isNull()
            assertThat(tracker.follow(french, KeyboardSettings(), null)?.startLanguageChanged).isTrue()
            assertThat(tracker.follow(french, KeyboardSettings(), null)).isNull()
        }

        @Test
        fun `le sous-type passe avant la locale`() {
            val change = SystemLocaleTracker(french).follow(english, KeyboardSettings(), "fr-FR")

            assertThat(change?.startLanguageChanged).isFalse()
        }
    }
}
