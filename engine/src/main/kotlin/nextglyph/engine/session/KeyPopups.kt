package nextglyph.engine.session

import nextglyph.engine.adapt.AdaptationMode
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.LayoutKind
import java.util.Locale

/** Effet d'une case de menu d'appui long. */
sealed interface PopupAction {
    /** Insère [text] comme une touche (lettre accentuée, symbole). */
    data class Text(val text: String) : PopupAction

    /** Verrouille la langue [language], ou revient au mode automatique si `null` (§10.6). */
    data class LockLanguage(val language: String?) : PopupAction

    /** Verrouille ou déverrouille la majuscule (`⇪`, §5.7). */
    data object CapsLock : PopupAction

    /** Échappatoire du §4 : passe sur la disposition classique si [enabled], revient à la disposition du champ sinon. */
    data class ClassicLayout(val enabled: Boolean) : PopupAction

    /** Ouvre l'activité des réglages (§14, issue #27). */
    data object OpenSettings : PopupAction

    /** Choisit le mode d'adaptation [mode] (§5.2, §14). */
    data class SetAdaptation(val mode: AdaptationMode) : PopupAction

    /** Choisit la disposition [kind] (§5.1, §14). */
    data class SetLayout(val kind: LayoutKind) : PopupAction

    /** Affiche le panneau des touches PC à la place de la couche `?123` (§5.10). */
    data object PcKeys : PopupAction

    /** Affiche le panneau des émojis (§5.11). */
    data object EmojiPanel : PopupAction

    /** Ouvre l'historique du presse-papiers (issue #35). */
    data object Clipboard : PopupAction

    /** Affiche le panneau Navigation à la place des lettres (§5.12, issue #37). */
    data object NavKeys : PopupAction

    /** Verrouille la saisie libre de la touche `✦` du mode extrême (§5.15). */
    data object FreeLock : PopupAction
}

/** Menu de l'appui long sur `?123`, selon la disposition affichée (§4, §5.6, §7.1). */
enum class SymbolsMenu {
    /** Ponctuation rapide seule. */
    QUICK_PUNCTUATION,

    /** Profil texte : ponctuation rapide, panneau « PC » (§5.10), puis « Classique » (échappatoire du §4). */
    QUICK_PUNCTUATION_AND_CLASSIC,

    /** Disposition classique choisie par l'échappatoire : retour à la disposition du champ. */
    BACK_FROM_CLASSIC,

    /** Pas de menu (profil mot de passe : tous les symboles sont sur la disposition). */
    NONE,
}

/** Une case de menu : libellé affiché et effet. */
data class PopupItem(val label: String, val action: PopupAction)

/**
 * Menus d'appui long (spec §5.6, §5.8, §5.9, §10.6) et leur géométrie, sans Android :
 *
 * - voyelle ou `c` : variantes accentuées (`é è ê ë`, `ç`...), en majuscules si la majuscule est active ;
 * - `?123` : ponctuation rapide `- ( ) " ; @ #`, et l'échappatoire « Classique » du §4 selon [SymbolsMenu] ;
 * - espace : verrouiller une langue ou revenir au mode automatique ;
 * - certains symboles de la couche `?123` : symboles voisins (`-` → `_ – —`...), pour compléter
 *   les trois rangées ;
 * - `ABC` (couche `?123`) : majuscule verrouillée `⇪` (§5.7 ; la couche n'a pas de touche `⇪`).
 */
object KeyPopups {

    /** Variantes accentuées par lettre de base (minuscule), dans l'ordre d'affichage. */
    val ACCENTS: Map<Char, List<String>> = mapOf(
        'a' to listOf("à", "â", "ä", "æ"),
        'e' to listOf("é", "è", "ê", "ë"),
        'i' to listOf("î", "ï"),
        'o' to listOf("ô", "ö", "œ"),
        'u' to listOf("ù", "û", "ü"),
        'y' to listOf("ÿ"),
        'c' to listOf("ç"),
    )

    /**
     * Variantes ajoutées (en tête de menu) quand la langue est active : l'espagnol a les voyelles à accent aigu
     * `á í ó ú` (`é` est déjà dans le menu de base) et `ñ`. Le néerlandais n'ajoute rien : `ë ï é è ê ö ü ä` y sont déjà.
     */
    val LANGUAGE_ACCENTS: Map<String, Map<Char, List<String>>> = mapOf(
        "es" to mapOf('a' to listOf("á"), 'i' to listOf("í"), 'o' to listOf("ó"), 'u' to listOf("ú"), 'n' to listOf("ñ")),
    )

    /** Variantes de la lettre [letter] : celles des [languages] actives, puis celles de [ACCENTS], sans doublon. */
    fun accentsOf(letter: Char, languages: List<String>): List<String> =
        (languages.flatMap { LANGUAGE_ACCENTS[it]?.get(letter).orEmpty() } + ACCENTS[letter].orEmpty()).distinct()

    /** Ponctuation rapide de l'appui long sur `?123` (§5.6). */
    val QUICK_PUNCTUATION: List<String> = listOf("-", "(", ")", "\"", ";", "@", "#")

    /** Symboles voisins des touches de la couche `?123`. */
    val SYMBOLS: Map<String, List<String>> = mapOf(
        "-" to listOf("_", "–", "—"),
        "+" to listOf("=", "*", "×", "÷"),
        "(" to listOf("[", "{", "<"),
        ")" to listOf("]", "}", ">"),
        "/" to listOf("\\", "|"),
        "€" to listOf("$", "£", "¥"),
        "%" to listOf("‰", "^", "~"),
        "&" to listOf("§", "°"),
        "'" to listOf("\"", "«", "»", "’"),
        "," to listOf(";"),
        "." to listOf("…", "·"),
        "?" to listOf("¿"),
        "!" to listOf("¡"),
        ":" to listOf(";"),
    )

    /** Appui long sur la touche de ponctuation dynamique du mode extrême (§5.15), les plus fréquents d'abord. */
    val CONTEXT_SIGNS: List<String> = listOf("'", ",", ".", "-", "?", "!", ":", "…")

    /** Libellé de la majuscule verrouillée. */
    const val CAPS_LOCK_LABEL: String = "⇪"

    /** Libellé de la case qui passe sur la disposition classique (§4). */
    const val CLASSIC_LABEL: String = "Classique"

    /** Libellé de la case qui ouvre le panneau des touches PC (§5.10). */
    const val PC_LABEL: String = "PC"

    /** Libellé de la case qui revient de la disposition classique à la disposition du champ (§4). */
    const val ADAPTIVE_LABEL: String = "Adaptative"

    /** Libellé de la case qui verrouille la saisie libre (appui long sur `✦`, §5.15). */
    const val FREE_LOCK_LABEL: String = "🔒"

    /** Libellé de la case « mode automatique » du menu des langues. */
    const val AUTOMATIC_LABEL: String = "Auto"

    /**
     * Menu de l'appui long sur [key], ou liste vide s'il n'y en a pas.
     *
     * @param upper la prochaine lettre sera une majuscule (variantes en majuscules).
     * @param languages langues actives (menu de l'espace seulement s'il y en a plusieurs).
     * @param accentLanguages langues actives dont les variantes s'ajoutent aux lettres (`ñ`, `á`... pour l'espagnol) ;
     *   [languages] par défaut, mais à passer aussi quand le menu de l'espace est absent (champs sans barre).
     * @param symbolsMenu contenu du menu de `?123`.
     * @param emoji le panneau des émojis est proposé (appui long sur `↵`, profils texte, §5.11).
     * @param signs ordre des signes de la touche de ponctuation dynamique (les plus utilisés d'abord).
     */
    fun forKey(
        key: Key,
        upper: Boolean,
        languages: List<String>,
        symbolsMenu: SymbolsMenu = SymbolsMenu.QUICK_PUNCTUATION,
        emoji: Boolean = false,
        accentLanguages: List<String> = languages,
        signs: List<String> = CONTEXT_SIGNS,
    ): List<PopupItem> = when (key.kind) {
        KeyKind.LETTER -> accentsOf(key.label[0], accentLanguages).map { variant ->
            val text = if (upper) variant.uppercase(Locale.ROOT) else variant
            PopupItem(text, PopupAction.Text(text))
        }
        KeyKind.SYMBOLS -> symbolsMenu(symbolsMenu)
        KeyKind.SPACE -> if (languages.size < 2) {
            emptyList()
        } else {
            languages.map { PopupItem(it.uppercase(Locale.ROOT), PopupAction.LockLanguage(it)) } +
                PopupItem(AUTOMATIC_LABEL, PopupAction.LockLanguage(null))
        }
        KeyKind.CHARACTER -> SYMBOLS[key.label].orEmpty().map { PopupItem(it, PopupAction.Text(it)) }
        KeyKind.LETTERS -> listOf(PopupItem(CAPS_LOCK_LABEL, PopupAction.CapsLock))
        KeyKind.ENTER -> if (emoji) listOf(PopupItem(EMOJI_LABEL, PopupAction.EmojiPanel)) else emptyList()
        KeyKind.FREE -> listOf(PopupItem(FREE_LOCK_LABEL, PopupAction.FreeLock))
        KeyKind.CONTEXT_SIGN -> signs.map { PopupItem(it, PopupAction.Text(it)) }
        else -> emptyList()
    }

    /** Indice du menu de `?123` (ponctuation rapide, disposition classique). */
    const val MENU_HINT: String = "…"

    /**
     * Indice affiché dans le coin d'une touche qui a un menu d'appui long (§5.1, issue #21), ou `null` :
     *
     * - symbole de la couche `?123` : son premier symbole voisin (`_` sur `-`, `=` sur `+`...) ;
     * - `ABC` : `⇪` (majuscule verrouillée) ;
     * - `?123` : [MENU_HINT] si son menu n'est pas vide ;
     * - `↵` : [EMOJI_LABEL] si [emoji] (panneau des émojis, §5.11).
     *
     * Les lettres n'ont pas d'indice : leurs variantes accentuées sont attendues, et dix indices par rangée
     * chargeraient le clavier.
     */
    fun hint(key: Key, symbolsMenu: SymbolsMenu = SymbolsMenu.QUICK_PUNCTUATION, emoji: Boolean = false): String? = when (key.kind) {
        KeyKind.CHARACTER -> SYMBOLS[key.label]?.first()
        KeyKind.ENTER -> if (emoji) EMOJI_LABEL else null
        KeyKind.LETTERS -> CAPS_LOCK_LABEL
        KeyKind.SYMBOLS -> if (symbolsMenu == SymbolsMenu.NONE) null else MENU_HINT
        KeyKind.CONTEXT_SIGN -> MENU_HINT
        else -> null
    }

    /** Libellé de la case qui ouvre le panneau des émojis (§5.11). */
    const val EMOJI_LABEL: String = "☺"

    /** Libellé de la case qui ouvre les réglages. */
    const val SETTINGS_LABEL: String = "⚙"

    /** Case du menu rapide qui ouvre l'historique du presse-papiers (issue #35). */
    const val CLIPBOARD_LABEL: String = "📋"

    /** Libellés courts des modes d'adaptation (§5.2), dans l'ordre du cycle du menu rapide. */
    val ADAPTATION_LABELS: Map<AdaptationMode, String> = linkedMapOf(
        AdaptationMode.OFF to "Fixe",
        AdaptationMode.CALM to "Calme",
        AdaptationMode.CALM_REINFORCED to "Renforcé",
        AdaptationMode.ELASTIC to "Élastique",
    )

    /** Libellé de la case qui ouvre le panneau Navigation (§5.12). */
    const val NAV_LABEL: String = "✥"

    /**
     * Cases de réglage rapide du tiroir `>` (issue #70, §5.4), sans quitter le clavier :
     *
     * 1. le mode d'adaptation suivant dans l'ordre Fixe → Calme → Renforcé → Élastique → Fixe ;
     * 2. l'autre disposition (AZERTY ↔ QWERTY) ;
     * 3. selon [symbolsMenu], l'échappatoire « Classique » du §4 ou le retour « Adaptative ».
     */
    fun quickSettings(mode: AdaptationMode, kind: LayoutKind, symbolsMenu: SymbolsMenu): List<PopupItem> {
        val modes = ADAPTATION_LABELS.keys.toList()
        val next = modes[(modes.indexOf(mode) + 1) % modes.size]
        val other = if (kind == LayoutKind.AZERTY) LayoutKind.QWERTY else LayoutKind.AZERTY
        val classic = when (symbolsMenu) {
            SymbolsMenu.QUICK_PUNCTUATION_AND_CLASSIC -> listOf(PopupItem(CLASSIC_LABEL, PopupAction.ClassicLayout(true)))
            SymbolsMenu.BACK_FROM_CLASSIC -> listOf(PopupItem(ADAPTIVE_LABEL, PopupAction.ClassicLayout(false)))
            else -> emptyList()
        }
        return listOf(
            PopupItem(ADAPTATION_LABELS.getValue(next), PopupAction.SetAdaptation(next)),
            PopupItem(other.name, PopupAction.SetLayout(other)),
        ) + classic
    }

    /**
     * Cases du tiroir `>` de la barre (issue #70, §5.4), dans l'ordre : `☺` émojis (profils à barre), `📋`
     * presse-papiers, `✥` Navigation (si le champ a une couche `?123` : [hasSymbols]), `PC` (seulement si le menu
     * de `?123` le propose, §5.10), `⚙` réglages, puis les [quickSettings]. Vide sans barre ([showsBar] faux :
     * mot de passe, pavés, URL) : il n'y a alors pas de tiroir.
     */
    fun drawer(showsBar: Boolean, hasSymbols: Boolean, mode: AdaptationMode, kind: LayoutKind, symbolsMenu: SymbolsMenu): List<PopupItem> {
        if (!showsBar) return emptyList()
        val panels = buildList {
            add(PopupItem(EMOJI_LABEL, PopupAction.EmojiPanel))
            add(PopupItem(CLIPBOARD_LABEL, PopupAction.Clipboard))
            if (hasSymbols) add(PopupItem(NAV_LABEL, PopupAction.NavKeys))
            if (hasSymbols && symbolsMenu == SymbolsMenu.QUICK_PUNCTUATION_AND_CLASSIC) add(PopupItem(PC_LABEL, PopupAction.PcKeys))
        }
        return panels + PopupItem(SETTINGS_LABEL, PopupAction.OpenSettings) + quickSettings(mode, kind, symbolsMenu)
    }

    /** Vrai si [action] ouvre un panneau ou les réglages : le tiroir se referme (les réglages rapides le laissent ouvert). */
    fun closesDrawer(action: PopupAction): Boolean = when (action) {
        PopupAction.EmojiPanel, PopupAction.Clipboard, PopupAction.NavKeys, PopupAction.PcKeys, PopupAction.OpenSettings -> true
        else -> false
    }

    private fun symbolsMenu(menu: SymbolsMenu): List<PopupItem> = when (menu) {
        SymbolsMenu.QUICK_PUNCTUATION -> quickPunctuation()
        SymbolsMenu.QUICK_PUNCTUATION_AND_CLASSIC ->
            quickPunctuation() + PopupItem(PC_LABEL, PopupAction.PcKeys) + PopupItem(CLASSIC_LABEL, PopupAction.ClassicLayout(true))
        SymbolsMenu.BACK_FROM_CLASSIC -> listOf(PopupItem(ADAPTIVE_LABEL, PopupAction.ClassicLayout(false)))
        SymbolsMenu.NONE -> emptyList()
    }

    private fun quickPunctuation(): List<PopupItem> = QUICK_PUNCTUATION.map { PopupItem(it, PopupAction.Text(it)) }

    /**
     * Bord gauche d'un menu de [count] cases de largeur [itemWidth], centré sur [anchorX] et
     * maintenu dans `[0, viewWidth]` (aligné à gauche s'il est plus large que la vue).
     */
    fun popupLeft(anchorX: Float, itemWidth: Float, count: Int, viewWidth: Float): Float {
        val width = itemWidth * count
        return (anchorX - width / 2f).coerceAtMost(viewWidth - width).coerceAtLeast(0f)
    }

    /** Case visée à l'abscisse [x] (bornée aux cases existantes) ; −1 si le menu est vide. */
    fun indexAt(x: Float, left: Float, itemWidth: Float, count: Int): Int {
        if (count <= 0) return -1
        return ((x - left) / itemWidth).toInt().coerceIn(0, count - 1)
    }
}
