package nextglyph.ime

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.pow

/**
 * Barres système des activités (issue #141) : icônes sombres sur fond clair et claires sur fond sombre, y compris
 * la barre de navigation dont l'attribut n'existe qu'à partir de l'API 27. Les styles `values-v27` remplacent les
 * styles de base sur les appareils concernés : ils doivent donc porter aussi l'attribut et la couleur de la barre
 * d'état. Avant l'API 35, les couleurs explicites évitent le fond noir ou colorPrimaryDark hérité d'AOSP.
 */
class ThemeResourcesTest {

    private data class Theme(val parent: String, val items: Map<String, String>)

    private val resources = File("src/main/res")

    private fun parse(xml: String): Theme {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        val styles = document.getElementsByTagName("style")
        check(styles.length == 1) { "Un seul style Theme.Nextglyph attendu." }
        val style = styles.item(0) as Element
        check(style.getAttribute("name") == "Theme.Nextglyph") { "Le style doit s'appeler Theme.Nextglyph." }
        val children = style.childNodes
        val items = (0 until children.length).mapNotNull { children.item(it) as? Element }
            .filter { it.tagName == "item" }
            .associate { it.getAttribute("name") to it.textContent.trim() }
        return Theme(style.getAttribute("parent"), items)
    }

    private fun theme(folder: String): Theme = parse(resources.resolve("$folder/themes.xml").readText())

    private fun colors(folder: String): Map<String, Int> {
        val xml = resources.resolve("$folder/colors.xml").readText()
        return Regex("""<color name="(\w+)">#([0-9A-Fa-f]{6})</color>""").findAll(xml)
            .associate { it.groupValues[1] to it.groupValues[2].toInt(16) }
    }

    private fun barBackground(folder: String): Int = colors(folder).getValue("bar_background")

    private fun channel(color: Int, shift: Int) = (color shr shift and 0xFF).toDouble()

    /** Luminance relative WCAG, même formule que KeyStyleTest et HeatmapStyleTest. */
    private fun luminance(color: Int): Double {
        fun linear(shift: Int): Double {
            val c = channel(color, shift) / 255
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }

    private fun contrast(a: Int, b: Int): Double {
        val (high, low) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (high + 0.05) / (low + 0.05)
    }

    private fun clipsToPadding(xml: String): Boolean {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        return document.documentElement.getAttribute("android:clipToPadding") != "false"
    }

    private fun light(folder: String): Theme {
        val theme = theme(folder)
        assertThat(theme.items).describedAs(folder)
            .containsEntry("android:windowLightStatusBar", "true")
            .containsEntry("android:statusBarColor", "@color/bar_background")
        return theme
    }

    private fun dark(folder: String): Theme {
        val theme = theme(folder)
        assertThat(theme.items).describedAs(folder)
            .containsEntry("android:windowLightStatusBar", "false")
            .containsEntry("android:statusBarColor", "@color/bar_background")
        return theme
    }

    @Nested
    inner class HappyPath {

        @Test
        fun `les thèmes clair et sombre fixent les icônes et le fond de la barre d'état`() {
            light("values")
            dark("values-night")
        }

        @Test
        fun `les styles API 27 fixent aussi les icônes et le fond de la barre de navigation`() {
            assertThat(light("values-v27").items)
                .containsEntry("android:windowLightNavigationBar", "true")
                .containsEntry("android:navigationBarColor", "@color/bar_background")
            assertThat(dark("values-night-v27").items)
                .containsEntry("android:windowLightNavigationBar", "false")
                .containsEntry("android:navigationBarColor", "@color/bar_background")
        }

        @Test
        fun `les styles API 27 conservent la barre d'état et leur parent`() {
            assertThat(light("values-v27").parent).isEqualTo("android:Theme.DeviceDefault.Light")
            assertThat(dark("values-night-v27").parent).isEqualTo("android:Theme.DeviceDefault")
        }

        @Test
        fun `les fonds de barres garantissent au moins 4,5 pour 1 aux icônes système`() {
            assertThat(contrast(barBackground("values"), 0x000000))
                .describedAs("icônes sombres sur bar_background clair")
                .isGreaterThanOrEqualTo(4.5)
            assertThat(contrast(barBackground("values-night"), 0xFFFFFF))
                .describedAs("icônes claires sur bar_background sombre")
                .isGreaterThanOrEqualTo(4.5)
        }

        @Test
        fun `les réglages rognent le défilement aux barres système`() {
            val layout = resources.resolve("layout/activity_settings.xml").readText()

            assertThat(clipsToPadding(layout)).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `un thème mal formé est refusé`() {
            assertThatThrownBy { parse("<resources><style name=\"Theme.Nextglyph\">") }.isInstanceOf(Exception::class.java)
        }

        @Test
        fun `un thème sans le style attendu est refusé`() {
            assertThatThrownBy { parse("<resources/>") }.isInstanceOf(IllegalStateException::class.java)
        }

        @Test
        fun `les attributs de navigation API 27 ne sont pas posés dans les ressources de base`() {
            for (folder in listOf("values", "values-night")) {
                assertThat(theme(folder).items).describedAs(folder)
                    .doesNotContainKey("android:windowLightNavigationBar")
                    .doesNotContainKey("android:navigationBarColor")
            }
        }

        @Test
        fun `un défilement qui expose son contenu sous les barres est détecté`() {
            val layout = """<ScrollView xmlns:android="http://schemas.android.com/apk/res/android" android:clipToPadding="false" />"""

            assertThat(clipsToPadding(layout)).isFalse()
        }

        @Test
        fun `un contraste de barre insuffisant est détecté`() {
            assertThat(contrast(0x666666, 0x000000)).isLessThan(4.5)
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `un attribut absent se lit comme nul`() {
            val theme = parse("<resources><style name=\"Theme.Nextglyph\" parent=\"p\" /></resources>")

            assertThat(theme.items).isEmpty()
            assertThat(theme.parent).isEqualTo("p")
        }

        @Test
        fun `le rognage aux insets reste actif par défaut`() {
            assertThat(clipsToPadding("<ScrollView />")).isTrue()
        }
    }
}
