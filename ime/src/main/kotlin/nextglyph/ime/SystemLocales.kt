package nextglyph.ime

import android.app.LocaleManager
import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Langues **du système**, jamais celle choisie pour l'application seule (§14) : la disposition par défaut, la langue
 * préférée de départ et le séparateur décimal en dépendent.
 *
 * Depuis Android 13, `Resources.getSystem()` peut porter la langue d'application, et sa valeur change pendant la vie
 * du processus : seule `LocaleManager.systemLocales` est sûre.
 */
object SystemLocales {

    /** Les langues du système, la préférée d'abord. */
    fun list(context: Context): LocaleList =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).systemLocales
        } else {
            Resources.getSystem().configuration.locales
        }

    /** Les balises BCP 47 des langues du système, la préférée d'abord. */
    fun tags(context: Context): List<String> = list(context).let { locales -> List(locales.size()) { locales.get(it).toLanguageTag() } }

    /** La langue préférée du système, `null` si la liste est vide. */
    fun primary(context: Context): Locale? = list(context).let { if (it.isEmpty) null else it.get(0) }
}
