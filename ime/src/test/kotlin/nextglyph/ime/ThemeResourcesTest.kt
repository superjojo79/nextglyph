package nextglyph.ime

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Barres système des activités (issue #141) : icônes sombres sur fond clair et claires sur fond sombre, y compris
 * la barre de navigation dont l'attribut n'existe qu'à partir de l'API 27. Les styles `values-v27` remplacent les
 * styles de base sur les appareils concernés : ils doivent donc porter aussi l'attribut de la barre d'état.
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

    private fun clipsToPadding(xml: String): Boolean {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        return document.documentElement.getAttribute("android:clipToPadding") != "false"
    }

    private fun light(folder: String): Theme {
        val theme = theme(folder)
        assertThat(theme.items).describedAs(folder).containsEntry("android:windowLightStatusBar", "true")
        return theme
    }

    @Nested
    inner class HappyPath {

        @Test
        fun `les deux thèmes demandent des icônes sombres ou claires selon le fond`() {
            assertThat(theme("values").items).containsEntry("android:windowLightStatusBar", "true")
            assertThat(theme("values-night").items).containsEntry("android:windowLightStatusBar", "false")
        }

        @Test
        fun `la barre de navigation suit le même contraste depuis l'API 27`() {
            assertThat(light("values-v27").items).containsEntry("android:windowLightNavigationBar", "true")
            assertThat(theme("values-night-v27").items).containsEntry("android:windowLightNavigationBar", "false")
        }

        @Test
        fun `les styles API 27 conservent la barre d'état et leur parent`() {
            assertThat(light("values-v27").parent).isEqualTo("android:Theme.DeviceDefault.Light")
            assertThat(theme("values-night-v27").items).containsEntry("android:windowLightStatusBar", "false")
            assertThat(theme("values-night-v27").parent).isEqualTo("android:Theme.DeviceDefault")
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
        fun `l'attribut de navigation n'est pas posé dans les ressources de base`() {
            for (folder in listOf("values", "values-night")) {
                assertThat(theme(folder).items).describedAs(folder).doesNotContainKey("android:windowLightNavigationBar")
            }
        }

        @Test
        fun `un défilement qui expose son contenu sous les barres est détecté`() {
            val layout = """<ScrollView xmlns:android="http://schemas.android.com/apk/res/android" android:clipToPadding="false" />"""

            assertThat(clipsToPadding(layout)).isFalse()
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
