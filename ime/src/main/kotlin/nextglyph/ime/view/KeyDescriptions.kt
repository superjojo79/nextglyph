package nextglyph.ime.view

import nextglyph.engine.edit.ShiftState
import nextglyph.engine.extreme.FreeMode
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.session.EnterKeyLabel
import nextglyph.engine.session.PopupAction
import nextglyph.engine.session.PopupItem
import nextglyph.ime.R
import java.util.Locale

/**
 * Textes lus par TalkBack pour chaque touche (spec §13) : la lettre (en capitale si la majuscule est active),
 * le nom des touches de fonction, l'état de `⇧`, le mot que l'espace insérera.
 *
 * @param text lit une chaîne de ressource (`Context.getString`) ; avec un argument, `%1$s` est remplacé.
 */
class KeyDescriptions(private val text: (id: Int, arg: String?) -> String) {

    /** Description de [key], ou `null` pour un emplacement vide (aucun nœud). */
    fun describe(key: Key, label: String, shift: ShiftState, spaceLabel: String?, enterLabel: String): String? = when (key.kind) {
        KeyKind.EMPTY -> null
        KeyKind.LETTER -> if (shift != ShiftState.OFF) label.uppercase(Locale.ROOT) else label
        KeyKind.CHARACTER, KeyKind.DECIMAL, KeyKind.PC, KeyKind.NAV, KeyKind.CONTEXT_SIGN -> label
        KeyKind.SPACE -> spaceLabel?.let { text(R.string.a11y_space_inserts, it.removePrefix(SPACE_PREFIX)) } ?: text(R.string.a11y_space, null)
        KeyKind.BACKSPACE -> text(R.string.a11y_backspace, null)
        KeyKind.ENTER -> text(enterName(enterLabel), null)
        KeyKind.SYMBOLS -> text(R.string.a11y_symbols, null)
        KeyKind.LETTERS -> text(R.string.a11y_letters, null)
        KeyKind.SHIFT -> text(R.string.a11y_shift, null)
        KeyKind.FREE -> text(R.string.a11y_free, null)
    }

    /** Description d'une lettre désactivée du mode extrême (§5.15) : [description] suivie de « inactive ». */
    fun inactive(description: String): String = text(R.string.a11y_key_inactive, description)

    /** État de `✦` (`stateDescription`), ou `null` en mode magique. */
    fun freeState(free: FreeMode): String? = when (free) {
        FreeMode.MAGIC -> null
        FreeMode.WORD -> text(R.string.a11y_free_word, null)
        FreeMode.LOCKED -> text(R.string.a11y_free_locked, null)
    }

    /** État de `⇧` (`stateDescription`), ou `null` si la majuscule est inactive. */
    fun shiftState(shift: ShiftState): String? = when (shift) {
        ShiftState.OFF -> null
        ShiftState.ONCE -> text(R.string.a11y_shift_on, null)
        ShiftState.LOCKED -> text(R.string.a11y_shift_locked, null)
    }

    /** Description d'une suggestion de la barre. */
    fun suggestion(word: String): String = text(R.string.a11y_suggestion, word)

    /** Description du bouton `>` / `<` du tiroir (issue #70) selon que le tiroir est [open]. */
    fun drawerToggle(open: Boolean): String = text(if (open) R.string.a11y_drawer_close else R.string.a11y_drawer_open, null)

    /** État du bouton du tiroir : déployé ou replié. */
    fun drawerState(open: Boolean): String = text(if (open) R.string.a11y_drawer_expanded else R.string.a11y_drawer_collapsed, null)

    /** Description d'une case du tiroir. */
    fun drawerItem(item: PopupItem): String = when (val action = item.action) {
        PopupAction.EmojiPanel -> text(R.string.a11y_drawer_emoji, null)
        PopupAction.Clipboard -> text(R.string.a11y_clipboard, null)
        PopupAction.NavKeys -> text(R.string.a11y_navigation, null)
        PopupAction.PcKeys -> text(R.string.a11y_drawer_pc, null)
        PopupAction.OpenSettings -> text(R.string.a11y_settings, null)
        is PopupAction.SetAdaptation -> text(R.string.a11y_drawer_adaptation, item.label)
        is PopupAction.SetLayout -> text(R.string.a11y_drawer_layout, item.label)
        is PopupAction.ClassicLayout -> text(if (action.enabled) R.string.a11y_drawer_classic else R.string.a11y_drawer_adaptive, null)
        else -> item.label
    }

    /** Description de la puce `📋` : coller [clipText] (déjà abrégé pour la lecture). */
    fun clipChip(clipText: String): String = text(R.string.a11y_clip_chip, clipText)

    /** Annonce d'un mot inséré par la validation par espace (§13). */
    fun inserted(word: String): String = text(R.string.a11y_inserted, word)

    private fun enterName(label: String): Int = when (label) {
        EnterKeyLabel.SEND -> R.string.a11y_enter_send
        EnterKeyLabel.SEARCH -> R.string.a11y_enter_search
        EnterKeyLabel.GO -> R.string.a11y_enter_go
        EnterKeyLabel.NEXT -> R.string.a11y_enter_next
        EnterKeyLabel.PREVIOUS -> R.string.a11y_enter_previous
        EnterKeyLabel.DONE -> R.string.a11y_enter_done
        else -> R.string.a11y_enter
    }

    private companion object {
        const val SPACE_PREFIX = "␣ "
    }
}
