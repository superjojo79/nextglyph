package nextglyph.engine.session

import nextglyph.engine.adapt.AdaptationMode
import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** Composition du tiroir `>` de la barre (issue #70, spec §5.4). */
class KeyPopupsDrawerTest {

    private fun drawer(
        showsBar: Boolean = true,
        hasSymbols: Boolean = true,
        mode: AdaptationMode = AdaptationMode.CALM_REINFORCED,
        kind: LayoutKind = LayoutKind.AZERTY,
        menu: SymbolsMenu = SymbolsMenu.QUICK_PUNCTUATION_AND_CLASSIC,
    ) = KeyPopups.drawer(showsBar, hasSymbols, mode, kind, menu)

    @Nested
    inner class HappyPath {
        @Test
        fun `profil texte - émojis, presse-papiers, navigation, PC, réglages, puis réglages rapides`() {
            val items = drawer()

            assertThat(items.map { it.label }).containsExactly("☺", "📋", "✥", "PC", "⚙", "Élastique", "QWERTY", "Classique")
            assertThat(items.map { it.action }).containsExactly(
                PopupAction.EmojiPanel,
                PopupAction.Clipboard,
                PopupAction.NavKeys,
                PopupAction.PcKeys,
                PopupAction.OpenSettings,
                PopupAction.SetAdaptation(AdaptationMode.ELASTIC),
                PopupAction.SetLayout(LayoutKind.QWERTY),
                PopupAction.ClassicLayout(true),
            )
        }

        @Test
        fun `disposition classique - retour adaptative et pas de case PC`() {
            val items = drawer(menu = SymbolsMenu.BACK_FROM_CLASSIC)

            assertThat(items.map { it.label }).containsExactly("☺", "📋", "✥", "⚙", "Élastique", "QWERTY", "Adaptative")
            assertThat(items.last().action).isEqualTo(PopupAction.ClassicLayout(false))
        }

        @Test
        fun `les réglages rapides suivent le mode et la disposition courants`() {
            val items = drawer(mode = AdaptationMode.ELASTIC, kind = LayoutKind.QWERTY)

            assertThat(items.map { it.label }).containsSubsequence("⚙", "Fixe", "AZERTY", "Classique")
        }

        @Test
        fun `les cases de panneau et les réglages referment le tiroir, les réglages rapides non`() {
            val items = drawer()

            val closing = items.filter { KeyPopups.closesDrawer(it.action) }.map { it.label }
            assertThat(closing).containsExactly("☺", "📋", "✥", "PC", "⚙")
        }
    }

    @Nested
    inner class ErrorCases {
        @ParameterizedTest
        @EnumSource(SymbolsMenu::class)
        fun `sans barre - pas de tiroir, quel que soit le menu`(menu: SymbolsMenu) {
            assertThat(drawer(showsBar = false, menu = menu)).isEmpty()
        }

        @Test
        fun `sans couche de symboles - ni navigation ni PC`() {
            val items = drawer(hasSymbols = false)

            assertThat(items.map { it.label }).containsExactly("☺", "📋", "⚙", "Élastique", "QWERTY", "Classique")
        }

        @Test
        fun `les actions sans panneau ne referment pas le tiroir`() {
            assertThat(KeyPopups.closesDrawer(PopupAction.Text("é"))).isFalse()
            assertThat(KeyPopups.closesDrawer(PopupAction.CapsLock)).isFalse()
            assertThat(KeyPopups.closesDrawer(PopupAction.LockLanguage("fr"))).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `menu sans échappatoire - cinq cases fixes et deux réglages rapides`() {
            val items = drawer(menu = SymbolsMenu.QUICK_PUNCTUATION)

            assertThat(items.map { it.label }).containsExactly("☺", "📋", "✥", "⚙", "Élastique", "QWERTY")
        }

        @Test
        fun `couche sans symboles et sans échappatoire - le minimum`() {
            val items = drawer(hasSymbols = false, menu = SymbolsMenu.NONE)

            assertThat(items.map { it.label }).containsExactly("☺", "📋", "⚙", "Élastique", "QWERTY")
        }

        @Test
        fun `la case PC exige la couche de symboles même si le menu la propose`() {
            val items = drawer(hasSymbols = false, menu = SymbolsMenu.QUICK_PUNCTUATION_AND_CLASSIC)

            assertThat(items.map { it.label }).doesNotContain("PC")
        }

        @Test
        fun `le cycle des modes revient au début`() {
            assertThat(drawer(mode = AdaptationMode.ELASTIC).map { it.action })
                .contains(PopupAction.SetAdaptation(AdaptationMode.OFF))
        }
    }
}
