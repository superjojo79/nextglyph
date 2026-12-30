package nextglyph.ime.settings

import nextglyph.engine.adapt.AdaptationMode
import nextglyph.engine.edit.EditConfig
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.EnglishVariant
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.predict.Prudence

/** Intensité du retour haptique (§14). */
enum class HapticLevel {
    OFF,
    LIGHT,
    MEDIUM,
    STRONG,
}

/**
 * Réglages de l'utilisateur (spec §14), lus de façon tolérante : une valeur absente, d'un autre type ou
 * inconnue prend la valeur par défaut. Les valeurs « selon la locale » sont `null` ([layout],
 * [preferredLanguage]) et résolues par l'IME.
 *
 * Le réglage « Aperçu agrandi des touches » n'existe pas : le clavier n'a pas d'aperçu.
 *
 * @property languages langues actives, dans l'ordre : de une à [LexiconLanguage.MAX_ACTIVE], sans doublon, parmi les langues
 *   connues (les langues de paquet n'ont d'effet que si leur paquet est installé).
 * @property englishVariant réglage « Variante anglaise » (§10.6, issue #81), sans effet si l'anglais n'est pas actif ;
 *   `null` : selon la locale système.
 * @property rowHeightDp hauteur des rangées, de [MIN_ROW_HEIGHT_DP] à [MAX_ROW_HEIGHT_DP] (§13).
 * @property contacts réglage « Noms des contacts » : effectif seulement avec la permission (§6.1).
 * @property bottomMarginDp marge ajoutée sous la dernière rangée, en plus des encarts système, de 0 à
 *   [MAX_BOTTOM_MARGIN_DP] dp (§13, §14) : remonte le clavier au-dessus des boutons système.
 * @property neural réglage « Prédiction neuronale (bêta) » (§5.5, §14) : second avis sur les mots proposés, en français ;
 *   désactivé par défaut.
 * @property glide réglage « Saisie par glissement (expérimental) » (§5.16, §14) ; désactivé par défaut.
 * @property nextWord réglage « Prédiction du mot suivant » (§5.4, §14) : trois mots proposés après une validation.
 * @property wideSpace réglage « Espace large » (§5.1, §14) : effectif sur les écrans d'au moins
 *   `KeyboardLayouts.WIDE_SPACE_MIN_SCREEN_DP` dp.
 * @property extreme réglage « Extrême (expérimental) » (§5.15) : valeur [EXTREME] de [KEY_ADAPTATION] ; [adaptationMode] reste
 *   alors celui de Calme renforcé (retour au clavier normal en paysage, sous TalkBack et dans les champs hors prose).
 * @property extremeLayout réglage « Disposition du mode extrême » (§5.15), sans effet hors du mode extrême.
 * @property extremeLearning réglage « Apprendre mes frappes en mode extrême » (§5.15, issue #106), sans effet hors du mode extrême.
 */
data class KeyboardSettings(
    val layout: LayoutKind? = null,
    val languages: List<String> = LexiconLanguage.EMBEDDED,
    val preferredLanguage: String? = null,
    val adaptationMode: AdaptationMode = AdaptationMode.CALM_REINFORCED,
    val rowHeightDp: Int = DEFAULT_ROW_HEIGHT_DP,
    val autocommit: Boolean = true,
    val prudence: Prudence = Prudence.NORMAL,
    val frenchTypography: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    val contacts: Boolean = false,
    val haptics: HapticLevel = HapticLevel.MEDIUM,
    val bottomMarginDp: Int = 0,
    val wideSpace: Boolean = false,
    val nextWord: Boolean = true,
    val neural: Boolean = false,
    val glide: Boolean = false,
    val ignoreNoSuggestions: Boolean = false,
    val extreme: Boolean = false,
    val extremeLayout: ExtremeLayoutKind = ExtremeLayoutKind.CLASSIC,
    val extremeLearning: Boolean = true,
    val englishVariant: EnglishVariant? = null,
) {
    init {
        require(rowHeightDp in MIN_ROW_HEIGHT_DP..MAX_ROW_HEIGHT_DP) { "Hauteur de rangée hors de $MIN_ROW_HEIGHT_DP..$MAX_ROW_HEIGHT_DP : $rowHeightDp." }
        require(bottomMarginDp in 0..MAX_BOTTOM_MARGIN_DP) { "Marge basse hors de 0..$MAX_BOTTOM_MARGIN_DP : $bottomMarginDp." }
        require(languages.isNotEmpty() && languages.size <= LexiconLanguage.MAX_ACTIVE && languages.distinct().size == languages.size && languages.all { it in LexiconLanguage.SUPPORTED }) {
            "Langues invalides : $languages."
        }
        require(preferredLanguage == null || preferredLanguage in LexiconLanguage.SUPPORTED) { "Langue préférée invalide : $preferredLanguage." }
    }

    /** Disposition effective : celle choisie, sinon celle de la langue système [systemLanguage]. */
    fun layoutFor(systemLanguage: String?): LayoutKind = layout ?: LayoutKind.defaultForLanguage(systemLanguage)

    /**
     * Langue préférée de départ : celle choisie si elle est active, sinon celle des [localeTags] (sous-type, locale
     * système) si elle est active, sinon la première langue active.
     */
    fun preferredFor(vararg localeTags: String?): String {
        val chosen = preferredLanguage ?: LexiconLanguage.choose(*localeTags)
        return if (chosen in languages) chosen else languages[0]
    }

    /** Variante anglaise effective : celle choisie, sinon celle des locales du système [localeTags]. */
    fun englishVariantFor(localeTags: List<String>): EnglishVariant = englishVariant ?: EnglishVariant.fromLocales(localeTags)

    /** Réglages de l'édition (§5.6). */
    val editConfig: EditConfig get() = EditConfig(frenchTypography = frenchTypography, doubleSpacePeriod = doubleSpacePeriod)

    companion object {
        const val MIN_ROW_HEIGHT_DP: Int = 34
        const val MAX_ROW_HEIGHT_DP: Int = 46
        const val DEFAULT_ROW_HEIGHT_DP: Int = 38
        const val MAX_BOTTOM_MARGIN_DP: Int = 48

        const val KEY_LAYOUT = "layout"
        const val KEY_LANGUAGES = "languages"
        const val KEY_PREFERRED_LANGUAGE = "preferred_language"
        const val KEY_ENGLISH_VARIANT = "english_variant"
        const val KEY_ADAPTATION = "adaptation_mode"
        const val KEY_ROW_HEIGHT = "row_height_dp"
        const val KEY_BOTTOM_MARGIN = "bottom_margin_dp"
        const val KEY_WIDE_SPACE = "wide_space"
        const val KEY_AUTOCOMMIT = "autocommit"
        const val KEY_PRUDENCE = "prudence"
        const val KEY_FRENCH_TYPOGRAPHY = "french_typography"
        const val KEY_DOUBLE_SPACE = "double_space_period"
        const val KEY_CONTACTS = "contacts"
        const val KEY_HAPTICS = "haptics"
        const val KEY_NEXT_WORD = "next_word"
        const val KEY_NEURAL = "neural_prediction"
        const val KEY_GLIDE = "glide_typing"
        const val KEY_IGNORE_NO_SUGGESTIONS = "ignore_no_suggestions"
        const val KEY_EXTREME_LAYOUT = "extreme_layout"
        const val KEY_EXTREME_LEARNING = "extreme_learning"

        /** Valeur de [KEY_ADAPTATION] qui active le mode extrême (§5.15), en plus des valeurs de [AdaptationMode]. */
        const val EXTREME = "extreme"

        /**
         * Réglage « Mises à jour en ligne » (§10.7, variante `play`) : booléen, `false` par défaut. Hors de [KEYS] et de
         * [KeyboardSettings] : il ne concerne pas le clavier lui-même, seulement l'écran des réglages.
         */
        const val KEY_ONLINE_UPDATES = "dictionaries_online_updates"

        /**
         * Compteur entier incrémenté après chaque installation ou retour à l'origine d'un paquet de dictionnaires
         * (§10.7) : le service l'écoute et recharge lexiques et modèles. Hors de [KEYS] : ce n'est pas un réglage.
         */
        const val KEY_DICTIONARIES_GENERATION = "dictionaries_generation"

        /** Valeur « selon la locale » de [KEY_LAYOUT] et [KEY_PREFERRED_LANGUAGE]. */
        const val AUTO = "auto"

        /** Tous les réglages, dans l'ordre de l'écran. */
        val KEYS: List<String> = listOf(
            KEY_LAYOUT, KEY_LANGUAGES, KEY_PREFERRED_LANGUAGE, KEY_ENGLISH_VARIANT, KEY_ADAPTATION, KEY_ROW_HEIGHT, KEY_BOTTOM_MARGIN, KEY_WIDE_SPACE, KEY_AUTOCOMMIT,
            KEY_PRUDENCE, KEY_FRENCH_TYPOGRAPHY, KEY_DOUBLE_SPACE, KEY_CONTACTS, KEY_HAPTICS,
            KEY_NEXT_WORD, KEY_EXTREME_LAYOUT, KEY_NEURAL, KEY_GLIDE, KEY_IGNORE_NO_SUGGESTIONS, KEY_EXTREME_LEARNING,
        )

        /** Valeur enregistrée de la liste de langues actives : codes séparés par une virgule (`fr,en,es`). */
        fun serializeLanguages(languages: List<String>): String = languages.joinToString(LANGUAGE_SEPARATOR)

        /**
         * Langues actives lues depuis la valeur enregistrée : codes connus séparés par une virgule, de un à
         * [LexiconLanguage.MAX_ACTIVE], sans doublon. `null` pour toute autre valeur (absente, inconnue, trop longue) :
         * l'appelant prend alors les langues par défaut. Les anciennes valeurs `fr` et `en` restent valides.
         */
        fun parseLanguages(value: String?): List<String>? {
            val languages = value?.split(LANGUAGE_SEPARATOR) ?: return null
            val valid = languages.isNotEmpty() && languages.size <= LexiconLanguage.MAX_ACTIVE &&
                languages.distinct().size == languages.size && languages.all { it in LexiconLanguage.SUPPORTED }
            return if (valid) languages else null
        }

        private const val LANGUAGE_SEPARATOR = ","

        /**
         * Lit les réglages depuis [values] (valeur stockée sous chaque clé, `null` si absente). Ne lève jamais
         * d'exception : toute valeur invalide prend la valeur par défaut.
         */
        fun read(values: (String) -> Any?): KeyboardSettings {
            val defaults = KeyboardSettings()
            fun string(key: String): String? = values(key) as? String
            fun boolean(key: String, default: Boolean): Boolean = values(key) as? Boolean ?: default
            val languages = parseLanguages(string(KEY_LANGUAGES)) ?: defaults.languages
            return KeyboardSettings(
                layout = enumOrNull<LayoutKind>(string(KEY_LAYOUT)),
                languages = languages,
                preferredLanguage = string(KEY_PREFERRED_LANGUAGE)?.takeIf { it in LexiconLanguage.SUPPORTED },
                adaptationMode = enumOrNull<AdaptationMode>(string(KEY_ADAPTATION)) ?: defaults.adaptationMode,
                rowHeightDp = (values(KEY_ROW_HEIGHT) as? Int)?.takeIf { it in MIN_ROW_HEIGHT_DP..MAX_ROW_HEIGHT_DP } ?: defaults.rowHeightDp,
                autocommit = boolean(KEY_AUTOCOMMIT, defaults.autocommit),
                prudence = enumOrNull<Prudence>(string(KEY_PRUDENCE)) ?: defaults.prudence,
                frenchTypography = boolean(KEY_FRENCH_TYPOGRAPHY, defaults.frenchTypography),
                doubleSpacePeriod = boolean(KEY_DOUBLE_SPACE, defaults.doubleSpacePeriod),
                contacts = boolean(KEY_CONTACTS, defaults.contacts),
                haptics = enumOrNull<HapticLevel>(string(KEY_HAPTICS)) ?: defaults.haptics,
                bottomMarginDp = (values(KEY_BOTTOM_MARGIN) as? Int)?.takeIf { it in 0..MAX_BOTTOM_MARGIN_DP } ?: defaults.bottomMarginDp,
                wideSpace = boolean(KEY_WIDE_SPACE, defaults.wideSpace),
                nextWord = boolean(KEY_NEXT_WORD, defaults.nextWord),
                neural = boolean(KEY_NEURAL, defaults.neural),
                glide = boolean(KEY_GLIDE, defaults.glide),
                ignoreNoSuggestions = boolean(KEY_IGNORE_NO_SUGGESTIONS, defaults.ignoreNoSuggestions),
                extreme = string(KEY_ADAPTATION) == EXTREME,
                extremeLayout = enumOrNull<ExtremeLayoutKind>(string(KEY_EXTREME_LAYOUT)) ?: defaults.extremeLayout,
                extremeLearning = boolean(KEY_EXTREME_LEARNING, defaults.extremeLearning),
                englishVariant = EnglishVariant.fromCode(string(KEY_ENGLISH_VARIANT)),
            )
        }

        /** Valeur stockée d'une constante d'énumération : son nom en minuscules (`calm_reinforced`). */
        fun storedName(value: Enum<*>): String = value.name.lowercase()

        private inline fun <reified E : Enum<E>> enumOrNull(stored: String?): E? =
            enumValues<E>().firstOrNull { storedName(it) == stored }
    }
}
