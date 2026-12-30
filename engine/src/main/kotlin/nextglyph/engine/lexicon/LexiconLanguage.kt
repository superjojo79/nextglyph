package nextglyph.engine.lexicon

import java.util.Locale

/**
 * Un fichier de lexique embarqué (asset de l'application, produit par `:tools:buildLexicons`).
 *
 * @property name nom du fichier (`fr-lexique.nglx`).
 * @property language code de langue (`fr`).
 * @property caseless ses formes sont des orthographes sans casse (voir [LexiconSet]).
 * @property tag étiquette BCP 47 écrite dans le fichier (`en-GB` pour la variante britannique).
 */
data class LexiconFile(val name: String, val language: String, val caseless: Boolean = false, val tag: String = language) {
    /** Nom sans l'extension `.nglx` : nom de la liste de mots correspondante (`fr-lexique.tsv`). */
    val baseName: String get() = name.removeSuffix(EXTENSION)

    companion object {
        const val EXTENSION: String = ".nglx"
    }
}

/**
 * Langues des lexiques embarqués (spec §10.1), fichiers de chacune et choix de la langue préférée.
 *
 * Le français est réparti en deux fichiers, un par licence (`docs/DATA.md`) : `fr-lexique.nglx`
 * (formes et fréquences de Lexique 4.10, CC BY-SA 4.0, sans casse) et `fr-dicollecte.nglx` (formes
 * de Dicollecte, fréquence plancher, MPL-2.0), fusionnés à la lecture en un [LexiconSet].
 */
object LexiconLanguage {

    const val FRENCH: String = "fr"
    const val ENGLISH: String = "en"
    const val SPANISH: String = "es"
    const val DUTCH: String = "nl"

    /** Codes des lexiques embarqués dans l'APK (aussi dans le paquet de base). */
    val EMBEDDED: List<String> = listOf(FRENCH, ENGLISH)

    /**
     * Langues livrées en paquets de langue téléchargeables ou importables (un paquet signé par langue, issue
     * « langues activables ») : absentes de l'APK, utilisables une fois leur paquet installé.
     */
    val OPTIONAL: List<String> = listOf(SPANISH, DUTCH)

    /** Toutes les langues connues : [EMBEDDED] puis [OPTIONAL]. */
    val SUPPORTED: List<String> = EMBEDDED + OPTIONAL

    /** Nombre maximal de langues actives en même temps (réglage « Langues », §10.6). */
    const val MAX_ACTIVE: Int = 3

    /**
     * Lexique de l'anglais britannique (issue #81) : il remplace `en.nglx`, la langue restant `en`. Il n'est pas
     * dans [ALL_FILES] : la liste de fichiers des paquets signés (§10.7) est fermée, il vient toujours de l'APK.
     */
    val BRITISH_ENGLISH_FILE: LexiconFile = LexiconFile("en-GB.nglx", ENGLISH, tag = "en-GB")

    /** Table des graphies américaine → britannique ([SpellingVariants]), embarquée avec [BRITISH_ENGLISH_FILE]. */
    const val BRITISH_SPELLINGS: String = "en-GB.variants.tsv"

    /** Graphies en `-ize` admises en anglais britannique ([AcceptedSpellings]), embarquées avec [BRITISH_ENGLISH_FILE]. */
    const val BRITISH_ACCEPTED: String = "en-GB.accepted.tsv"

    /** Vrai si [language] est dans l'APK, faux si elle vient d'un paquet de langue. */
    fun isEmbedded(language: String): Boolean = language in EMBEDDED

    /** Fichiers de lexique d'une langue prise en charge, dans l'ordre de fusion. */
    fun files(language: String): List<LexiconFile> = when (language) {
        FRENCH -> listOf(LexiconFile("fr-lexique.nglx", FRENCH, caseless = true), LexiconFile("fr-dicollecte.nglx", FRENCH))
        ENGLISH -> listOf(LexiconFile("en.nglx", ENGLISH))
        SPANISH -> listOf(LexiconFile("es.nglx", SPANISH))
        DUTCH -> listOf(LexiconFile("nl.nglx", DUTCH))
        else -> throw IllegalArgumentException("Langue de lexique inconnue : « $language ».")
    }

    /** Tous les fichiers embarqués (paquet de base), langue par langue. */
    val ALL_FILES: List<LexiconFile> get() = EMBEDDED.flatMap(::files)

    /**
     * Assemble les lexiques chargés de [language] (un par fichier de [files], dans le même ordre)
     * en un [LexiconSet], les membres sans casse étant déclarés comme tels.
     *
     * @throws IllegalArgumentException si la langue est inconnue ou si le nombre de lexiques ne
     *   correspond pas à ses fichiers.
     */
    fun assemble(language: String, lexicons: List<Lexicon>): LexiconSet {
        val files = files(language)
        require(lexicons.size == files.size) { "${files.size} lexiques attendus pour « $language », ${lexicons.size} reçus." }
        return LexiconSet(lexicons, lexicons.filterIndexed { i, _ -> files[i].caseless })
    }

    /**
     * Langue du premier des [localeTags] (dans l'ordre de préférence) dont la langue est embarquée ;
     * l'anglais si aucune ne l'est (une langue de paquet n'est choisie que par les réglages, jamais seule
     * par la langue du système : son paquet peut être absent). Accepte un code de langue (`fr`) ou une balise de
     * locale (`fr-CA`, `fr_BE`) ; les valeurs vides ou `null` sont ignorées.
     */
    fun choose(vararg localeTags: String?): String =
        localeTags.firstNotNullOfOrNull { primaryLanguage(it).takeIf { language -> language in EMBEDDED } } ?: ENGLISH

    private fun primaryLanguage(tag: String?): String =
        tag.orEmpty().substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
}
