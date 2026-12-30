package nextglyph.ime

import nextglyph.ime.settings.KeyboardSettings
import java.util.Locale

/** Ce qu'une nouvelle locale du système change au clavier, hors disposition (§14). */
data class SystemLocaleChange(val decimal: Char, val startLanguageChanged: Boolean)

/**
 * Suit la locale **complète** du système : le séparateur décimal et la langue de départ en dépendent, même entre deux
 * langues qui ont la même disposition. Non thread-safe : fil de l'interface.
 */
class SystemLocaleTracker(locale: Locale? = null) {

    private var tag = locale?.toLanguageTag()

    /** `null` si [locale] est celle déjà suivie : rien n'est à refaire. */
    fun follow(locale: Locale?, settings: KeyboardSettings, subtypeTag: String?): SystemLocaleChange? {
        val previous = tag
        val current = locale?.toLanguageTag()
        if (current == previous) return null
        tag = current
        return SystemLocaleChange(
            decimal = DecimalSeparators.preferred(locale),
            startLanguageChanged = settings.preferredFor(subtypeTag, current) != settings.preferredFor(subtypeTag, previous),
        )
    }
}
