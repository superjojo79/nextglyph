package nextglyph.ime.settings

import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.adapt.AdaptationMode
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.EnglishVariant
import nextglyph.engine.predict.Prudence
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class KeyboardSettingsTest {

    private fun read(vararg values: Pair<String, Any?>) = KeyboardSettings.read(mapOf(*values)::get)

    @Nested
    inner class HappyPath {
        @Test
        fun `le mode extrême est une valeur du mode d'adaptation, classique par défaut`() {
            val settings = read(KeyboardSettings.KEY_ADAPTATION to "extreme")

            assertThat(settings.extreme).isTrue()
            assertThat(settings.adaptationMode).isEqualTo(AdaptationMode.CALM_REINFORCED)
            assertThat(settings.extremeLayout).isEqualTo(ExtremeLayoutKind.CLASSIC)
            assertThat(KeyboardSettings().extreme).isFalse()
        }

        @Test
        fun `l'apprentissage des frappes du mode extrême est activé par défaut et se coupe`() {
            assertThat(KeyboardSettings().extremeLearning).isTrue()
            assertThat(read().extremeLearning).isTrue()
            assertThat(read(KeyboardSettings.KEY_EXTREME_LEARNING to false).extremeLearning).isFalse()
        }

        @Test
        fun `la saisie par glissement est désactivée par défaut et s'active`() {
            assertThat(KeyboardSettings().glide).isFalse()
            assertThat(read().glide).isFalse()
            assertThat(read(KeyboardSettings.KEY_GLIDE to true).glide).isTrue()
            assertThat(read(KeyboardSettings.KEY_GLIDE to "oui").glide).isFalse()
        }

        @Test
        fun `la disposition alphabétique du mode extrême est lue`() {
            val settings = read(KeyboardSettings.KEY_EXTREME_LAYOUT to "alphabetic")

            assertThat(settings.extremeLayout).isEqualTo(ExtremeLayoutKind.ALPHABETIC)
            assertThat(settings.extreme).isFalse()
        }


        @Test
        fun `la variante anglaise choisie est lue, sinon celle de la locale système`() {
            assertThat(read().englishVariant).isNull()
            assertThat(read().englishVariantFor(listOf("fr-BE", "en-GB"))).isEqualTo(EnglishVariant.UK)
            assertThat(read(KeyboardSettings.KEY_ENGLISH_VARIANT to "us").englishVariantFor(listOf("en-GB"))).isEqualTo(EnglishVariant.US)
            assertThat(read(KeyboardSettings.KEY_ENGLISH_VARIANT to "uk").englishVariantFor(listOf("en-US"))).isEqualTo(EnglishVariant.UK)
        }

        @Test
        fun `sans rien d'enregistré, les valeurs par défaut du §14`() {
            val settings = read()

            assertThat(settings).isEqualTo(KeyboardSettings())
            assertThat(settings.layout).isNull()
            assertThat(settings.languages).containsExactly("fr", "en")
            assertThat(settings.adaptationMode).isEqualTo(AdaptationMode.CALM_REINFORCED)
            assertThat(settings.rowHeightDp).isEqualTo(38)
            assertThat(settings.autocommit).isTrue()
            assertThat(settings.prudence).isEqualTo(Prudence.NORMAL)
            assertThat(settings.frenchTypography).isTrue()
            assertThat(settings.doubleSpacePeriod).isTrue()
            assertThat(settings.contacts).isFalse()
            assertThat(settings.haptics).isEqualTo(HapticLevel.MEDIUM)
            assertThat(settings.bottomMarginDp).isZero()
            assertThat(settings.wideSpace).isFalse()
            assertThat(settings.nextWord).isTrue()
            assertThat(settings.ignoreNoSuggestions).isFalse()
        }

        @Test
        fun `toutes les valeurs enregistrées sont lues`() {
            val settings = read(
                KeyboardSettings.KEY_LAYOUT to "qwerty",
                KeyboardSettings.KEY_LANGUAGES to "en",
                KeyboardSettings.KEY_PREFERRED_LANGUAGE to "en",
                KeyboardSettings.KEY_ADAPTATION to "elastic",
                KeyboardSettings.KEY_ROW_HEIGHT to 44,
                KeyboardSettings.KEY_AUTOCOMMIT to false,
                KeyboardSettings.KEY_PRUDENCE to "bold",
                KeyboardSettings.KEY_FRENCH_TYPOGRAPHY to false,
                KeyboardSettings.KEY_DOUBLE_SPACE to false,
                KeyboardSettings.KEY_CONTACTS to true,
                KeyboardSettings.KEY_HAPTICS to "off",
                KeyboardSettings.KEY_BOTTOM_MARGIN to 24,
                KeyboardSettings.KEY_WIDE_SPACE to true,
                KeyboardSettings.KEY_NEXT_WORD to false,
                KeyboardSettings.KEY_IGNORE_NO_SUGGESTIONS to true,
            )

            assertThat(settings).isEqualTo(
                KeyboardSettings(
                    LayoutKind.QWERTY, listOf("en"), "en", AdaptationMode.ELASTIC, 44, false, Prudence.BOLD,
                    frenchTypography = false, doubleSpacePeriod = false, contacts = true, haptics = HapticLevel.OFF,
                    bottomMarginDp = 24, wideSpace = true, nextWord = false, ignoreNoSuggestions = true,
                ),
            )
            assertThat(settings.editConfig.frenchTypography).isFalse()
            assertThat(settings.editConfig.doubleSpacePeriod).isFalse()
        }

        @Test
        fun `disposition selon la langue du système`() {
            assertThat(read().layoutFor("fr")).isEqualTo(LayoutKind.AZERTY)
            assertThat(read().layoutFor("de")).isEqualTo(LayoutKind.QWERTY)
            assertThat(read(KeyboardSettings.KEY_LAYOUT to "azerty").layoutFor("en")).isEqualTo(LayoutKind.AZERTY)
        }

        @Test
        fun `langue préférée choisie, sinon celle du sous-type`() {
            assertThat(read().preferredFor("en-US", "fr-FR")).isEqualTo("en")
            assertThat(read(KeyboardSettings.KEY_PREFERRED_LANGUAGE to "fr").preferredFor("en-US")).isEqualTo("fr")
            assertThat(read(KeyboardSettings.KEY_LANGUAGES to "fr").preferredFor("en-US")).isEqualTo("fr")
        }

        @Test
        fun `nom enregistré d'une énumération`() {
            assertThat(KeyboardSettings.storedName(AdaptationMode.CALM_REINFORCED)).isEqualTo("calm_reinforced")
            assertThat(KeyboardSettings.KEYS).hasSize(20).doesNotHaveDuplicates()
        }

        @Test
        fun `les clés des dictionnaires ne sont pas des réglages du clavier`() {
            assertThat(KeyboardSettings.KEYS).doesNotContain(KeyboardSettings.KEY_ONLINE_UPDATES, KeyboardSettings.KEY_DICTIONARIES_GENERATION)
            assertThat(KeyboardSettings.KEY_ONLINE_UPDATES).isNotEqualTo(KeyboardSettings.KEY_DICTIONARIES_GENERATION)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une variante anglaise inconnue reprend celle de la locale`() {
            for (value in listOf<Any>("UK", "gb", "", 1)) {
                assertThat(read(KeyboardSettings.KEY_ENGLISH_VARIANT to value).englishVariant).isNull()
            }
        }
        @Test
        fun `un réglage d'apprentissage extrême d'un autre type reprend la valeur par défaut`() {
            assertThat(read(KeyboardSettings.KEY_EXTREME_LEARNING to "non").extremeLearning).isTrue()
            assertThat(read(KeyboardSettings.KEY_EXTREME_LEARNING to 0).extremeLearning).isTrue()
        }

        @Test
        fun `une disposition extrême inconnue ou d'un autre type reprend le classique`() {
            assertThat(read(KeyboardSettings.KEY_EXTREME_LAYOUT to "grid").extremeLayout).isEqualTo(ExtremeLayoutKind.CLASSIC)
            assertThat(read(KeyboardSettings.KEY_EXTREME_LAYOUT to 2).extremeLayout).isEqualTo(ExtremeLayoutKind.CLASSIC)
            assertThat(read(KeyboardSettings.KEY_ADAPTATION to "EXTREME").extreme).isFalse()
        }


        @Test
        fun `valeurs inconnues ou d'un autre type - valeurs par défaut`() {
            val settings = read(
                KeyboardSettings.KEY_LAYOUT to "dvorak",
                KeyboardSettings.KEY_LANGUAGES to 3,
                KeyboardSettings.KEY_PREFERRED_LANGUAGE to "de",
                KeyboardSettings.KEY_ADAPTATION to "ELASTIC",
                KeyboardSettings.KEY_ROW_HEIGHT to "40",
                KeyboardSettings.KEY_AUTOCOMMIT to "false",
                KeyboardSettings.KEY_NEXT_WORD to "false",
                KeyboardSettings.KEY_HAPTICS to null,
                KeyboardSettings.KEY_BOTTOM_MARGIN to "24",
            )

            assertThat(settings).isEqualTo(KeyboardSettings())
        }

        @Test
        fun `construction directe invalide refusée`() {
            assertThatThrownBy { KeyboardSettings(rowHeightDp = 33) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { KeyboardSettings(bottomMarginDp = -1) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { KeyboardSettings(bottomMarginDp = 49) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { KeyboardSettings(languages = emptyList()) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { KeyboardSettings(languages = listOf("de")) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { KeyboardSettings(languages = listOf("fr", "fr")) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { KeyboardSettings(languages = listOf("fr", "en", "es", "nl")) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { KeyboardSettings(preferredLanguage = "de") }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les modes d'adaptation ordinaires désactivent le mode extrême`() {
            for (mode in AdaptationMode.entries) {
                assertThat(read(KeyboardSettings.KEY_ADAPTATION to KeyboardSettings.storedName(mode)).extreme).isFalse()
            }
        }

        @Test
        fun `l'apprentissage extrême est un réglage de l'écran`() {
            assertThat(KeyboardSettings.KEYS).contains(KeyboardSettings.KEY_EXTREME_LEARNING)
            assertThat(KeyboardSettings.KEY_EXTREME_LEARNING).isEqualTo("extreme_learning")
        }

        @Test
        fun `la disposition extrême est un réglage de l'écran`() {
            assertThat(KeyboardSettings.KEYS).contains(KeyboardSettings.KEY_EXTREME_LAYOUT)
            assertThat(KeyboardSettings.KEYS).doesNotContain(KeyboardSettings.EXTREME)
        }


        @ParameterizedTest
        @ValueSource(ints = [34, 46])
        fun `hauteurs extrêmes acceptées`(height: Int) {
            assertThat(read(KeyboardSettings.KEY_ROW_HEIGHT to height).rowHeightDp).isEqualTo(height)
        }

        @ParameterizedTest
        @ValueSource(ints = [33, 47, 0, -1])
        fun `hauteurs hors bornes ramenées au défaut`(height: Int) {
            assertThat(read(KeyboardSettings.KEY_ROW_HEIGHT to height).rowHeightDp).isEqualTo(38)
        }

        @ParameterizedTest
        @ValueSource(ints = [0, 48])
        fun `marges basses extrêmes acceptées`(margin: Int) {
            assertThat(read(KeyboardSettings.KEY_BOTTOM_MARGIN to margin).bottomMarginDp).isEqualTo(margin)
        }

        @ParameterizedTest
        @ValueSource(ints = [-1, 49])
        fun `marges basses hors bornes ramenées à zéro`(margin: Int) {
            assertThat(read(KeyboardSettings.KEY_BOTTOM_MARGIN to margin).bottomMarginDp).isZero()
        }

        @Test
        fun `deux langues explicitement`() {
            assertThat(read(KeyboardSettings.KEY_LANGUAGES to "both").languages).containsExactly("fr", "en")
            assertThat(read(KeyboardSettings.KEY_LANGUAGES to "fr").languages).containsExactly("fr")
        }

        @Test
        fun `jusqu'à trois langues actives, langues de paquet comprises`() {
            assertThat(read(KeyboardSettings.KEY_LANGUAGES to "fr,en,es").languages).containsExactly("fr", "en", "es")
            assertThat(read(KeyboardSettings.KEY_LANGUAGES to "nl,fr").languages).containsExactly("nl", "fr")
            assertThat(read(KeyboardSettings.KEY_LANGUAGES to "es").languages).containsExactly("es")
        }

        @Test
        fun `les langues se relisent telles qu'elles ont été enregistrées`() {
            val stored = KeyboardSettings.serializeLanguages(listOf("fr", "es", "nl"))

            assertThat(stored).isEqualTo("fr,es,nl")
            assertThat(KeyboardSettings.parseLanguages(stored)).containsExactly("fr", "es", "nl")
        }

        @ParameterizedTest
        @ValueSource(strings = ["fr,en,es,nl", "fr,fr", "fr,de", "", ",", "fr,", "FR", "fr en", "both"])
        fun `liste de langues invalide - langues par défaut`(value: String) {
            assertThat(KeyboardSettings.parseLanguages(value)).isNull()
            assertThat(read(KeyboardSettings.KEY_LANGUAGES to value).languages).containsExactly("fr", "en")
        }

        @Test
        fun `préférée inactive - première langue active`() {
            val settings = read(KeyboardSettings.KEY_LANGUAGES to "en", KeyboardSettings.KEY_PREFERRED_LANGUAGE to "fr")

            assertThat(settings.preferredFor("fr-FR")).isEqualTo("en")
        }
    }
}
