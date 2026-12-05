package nextglyph.ime.view

import nextglyph.engine.extreme.FreeMode
import nextglyph.engine.adapt.AdaptationMode
import nextglyph.engine.edit.ShiftState
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.session.EnterKeyLabel
import nextglyph.engine.session.PopupAction
import nextglyph.engine.session.PopupItem
import nextglyph.ime.R
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** Textes des nœuds d'accessibilité (§13), avec des chaînes simulées « id(argument) ». */
class KeyDescriptionsTest {

    private val names = mapOf(
        R.string.a11y_space to "espace", R.string.a11y_space_inserts to "espace insère", R.string.a11y_backspace to "effacer",
        R.string.a11y_enter to "entrée", R.string.a11y_enter_send to "envoyer", R.string.a11y_enter_search to "rechercher",
        R.string.a11y_enter_go to "aller", R.string.a11y_enter_next to "suivant", R.string.a11y_enter_previous to "précédent",
        R.string.a11y_enter_done to "terminé", R.string.a11y_symbols to "symboles", R.string.a11y_letters to "lettres",
        R.string.a11y_shift to "majuscule", R.string.a11y_shift_on to "activée", R.string.a11y_shift_locked to "verrouillée",
        R.string.a11y_suggestion to "suggestion", R.string.a11y_inserted to "inséré",
        R.string.a11y_drawer_open to "ouvrir", R.string.a11y_drawer_close to "fermer", R.string.a11y_drawer_expanded to "déployé",
        R.string.a11y_drawer_collapsed to "replié", R.string.a11y_drawer_emoji to "émojis", R.string.a11y_clipboard to "presse-papiers",
        R.string.a11y_navigation to "navigation", R.string.a11y_drawer_pc to "touches PC", R.string.a11y_settings to "réglages",
        R.string.a11y_drawer_adaptation to "mode", R.string.a11y_drawer_layout to "disposition", R.string.a11y_drawer_classic to "classique",
        R.string.a11y_drawer_adaptive to "adaptative", R.string.a11y_clip_chip to "coller",
        R.string.a11y_free to "lettres libres", R.string.a11y_free_word to "pour un mot", R.string.a11y_free_locked to "verrouillées",
        R.string.a11y_key_inactive to "inactive",
    )
    private val descriptions = KeyDescriptions { id, arg -> names.getValue(id) + (arg?.let { "($it)" } ?: "") }

    private fun describe(kind: KeyKind, label: String, shift: ShiftState = ShiftState.OFF, space: String? = null, enter: String = EnterKeyLabel.ENTER) =
        descriptions.describe(Key(kind, label, 1f), label, shift, space, enter)

    @Nested
    inner class HappyPath {
        @Test
        fun `la touche libre et ses états sont nommés`() {
            assertThat(describe(KeyKind.FREE, "✦")).isEqualTo("lettres libres")
            assertThat(descriptions.freeState(FreeMode.WORD)).isEqualTo("pour un mot")
            assertThat(descriptions.freeState(FreeMode.LOCKED)).isEqualTo("verrouillées")
        }

        @Test
        fun `une lettre désactivée est décrite inactive`() {
            assertThat(descriptions.inactive("e")).isEqualTo("inactive(e)")
        }


        @Test
        fun `une lettre se lit en capitale quand la majuscule est active`() {
            assertThat(describe(KeyKind.LETTER, "e")).isEqualTo("e")
            assertThat(describe(KeyKind.LETTER, "e", ShiftState.ONCE)).isEqualTo("E")
            assertThat(describe(KeyKind.LETTER, "é", ShiftState.LOCKED)).isEqualTo("É")
        }

        @Test
        fun `touches de fonction nommées`() {
            assertThat(describe(KeyKind.BACKSPACE, "⌫")).isEqualTo("effacer")
            assertThat(describe(KeyKind.SYMBOLS, "?123")).isEqualTo("symboles")
            assertThat(describe(KeyKind.LETTERS, "ABC")).isEqualTo("lettres")
            assertThat(describe(KeyKind.SHIFT, "⇧")).isEqualTo("majuscule")
            assertThat(describe(KeyKind.CHARACTER, "?")).isEqualTo("?")
            assertThat(describe(KeyKind.DECIMAL, ",")).isEqualTo(",")
            assertThat(describe(KeyKind.PC, "Échap")).isEqualTo("Échap")
        }

        @Test
        fun `l'espace annonce le mot qu'elle insérera`() {
            assertThat(describe(KeyKind.SPACE, " ")).isEqualTo("espace")
            assertThat(describe(KeyKind.SPACE, " ", space = "␣ Bonjour")).isEqualTo("espace insère(Bonjour)")
        }

        @Test
        fun `actions de la touche Entrée`() {
            val expected = mapOf(
                EnterKeyLabel.SEND to "envoyer", EnterKeyLabel.SEARCH to "rechercher", EnterKeyLabel.GO to "aller",
                EnterKeyLabel.NEXT to "suivant", EnterKeyLabel.PREVIOUS to "précédent", EnterKeyLabel.DONE to "terminé",
                EnterKeyLabel.ENTER to "entrée",
            )
            for ((label, name) in expected) assertThat(describe(KeyKind.ENTER, label, enter = label)).isEqualTo(name)
        }

        @Test
        fun `suggestion et annonce`() {
            assertThat(descriptions.suggestion("Gwen")).isEqualTo("suggestion(Gwen)")
            assertThat(descriptions.inserted("Bonjour")).isEqualTo("inséré(Bonjour)")
        }

        @Test
        fun `bouton du tiroir - ouvrir ou fermer, déployé ou replié`() {
            assertThat(descriptions.drawerToggle(false)).isEqualTo("ouvrir")
            assertThat(descriptions.drawerToggle(true)).isEqualTo("fermer")
            assertThat(descriptions.drawerState(false)).isEqualTo("replié")
            assertThat(descriptions.drawerState(true)).isEqualTo("déployé")
        }

        @Test
        fun `cases du tiroir`() {
            val expected = mapOf(
                PopupItem("☺", PopupAction.EmojiPanel) to "émojis",
                PopupItem("📋", PopupAction.Clipboard) to "presse-papiers",
                PopupItem("✥", PopupAction.NavKeys) to "navigation",
                PopupItem("PC", PopupAction.PcKeys) to "touches PC",
                PopupItem("⚙", PopupAction.OpenSettings) to "réglages",
                PopupItem("Calme", PopupAction.SetAdaptation(AdaptationMode.CALM)) to "mode(Calme)",
                PopupItem("QWERTY", PopupAction.SetLayout(LayoutKind.QWERTY)) to "disposition(QWERTY)",
                PopupItem("Classique", PopupAction.ClassicLayout(true)) to "classique",
                PopupItem("Adaptative", PopupAction.ClassicLayout(false)) to "adaptative",
            )
            for ((item, text) in expected) assertThat(descriptions.drawerItem(item)).isEqualTo(text)
        }

        @Test
        fun `puce du presse-papiers`() {
            assertThat(descriptions.clipChip("bonjour")).isEqualTo("coller(bonjour)")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `le mode magique n'a pas d'état annoncé`() {
            assertThat(descriptions.freeState(FreeMode.MAGIC)).isNull()
        }


        @Test
        fun `un emplacement vide n'a pas de nœud`() {
            assertThat(describe(KeyKind.EMPTY, "")).isNull()
        }

        @Test
        fun `une case de tiroir sans description propre se lit par son libellé`() {
            assertThat(descriptions.drawerItem(PopupItem("é", PopupAction.Text("é")))).isEqualTo("é")
        }

        @Test
        fun `un libellé de Entrée inconnu se lit Entrée`() {
            assertThat(describe(KeyKind.ENTER, "?", enter = "?")).isEqualTo("entrée")
        }
    }

    @Nested
    inner class BoundaryValues {

        @ParameterizedTest
        @EnumSource(ShiftState::class)
        fun `état de la majuscule`(shift: ShiftState) {
            val expected = when (shift) {
                ShiftState.OFF -> null
                ShiftState.ONCE -> "activée"
                ShiftState.LOCKED -> "verrouillée"
            }

            assertThat(descriptions.shiftState(shift)).isEqualTo(expected)
        }

        @Test
        fun `puce d'un texte vide`() {
            assertThat(descriptions.clipChip("")).isEqualTo("coller()")
        }

        @Test
        fun `libellé d'espace sans préfixe gardé tel quel`() {
            assertThat(describe(KeyKind.SPACE, " ", space = "mot")).isEqualTo("espace insère(mot)")
        }
    }
}
