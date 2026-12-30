package nextglyph.ime

import nextglyph.ime.settings.KeyboardSettings
import java.util.Locale

/** Ce qu'une nouvelle locale du système change au clavier, hors disposition (§14). */
data class SystemLocaleChange(val decimal: Char, val startLanguageChanged: Boolean)

/**
 * Suit la liste **complète** des langues du système (balises BCP 47, la préférée d'abord) : le séparateur décimal et
 * la langue de départ dépendent de la première, même entre deux langues qui ont la même disposition, et la variante
 * anglaise de la première locale anglaise, qui peut venir après. Non thread-safe : fil de l'interface.
 */
class SystemLocaleTracker(tags: List<String> = emptyList()) {

    private var followed = tags

    /** `null` si [tags] est la liste déjà suivie : rien n'est à refaire. */
    fun follow(tags: List<String>, settings: KeyboardSettings, subtypeTag: String?): SystemLocaleChange? {
        val previous = followed
        if (tags == previous) return null
        followed = tags
        val primary = tags.firstOrNull()
        return SystemLocaleChange(
            decimal = DecimalSeparators.preferred(primary?.let(Locale::forLanguageTag)),
            startLanguageChanged = settings.preferredFor(subtypeTag, primary) != settings.preferredFor(subtypeTag, previous.firstOrNull()),
        )
    }
}
