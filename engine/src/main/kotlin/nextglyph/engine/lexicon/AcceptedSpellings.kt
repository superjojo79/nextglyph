package nextglyph.engine.lexicon

import java.util.Locale

/**
 * Graphies admises sans être proposées (issue #81) : en anglais britannique, `organize`, `judgment` ou `advisor` sont
 * justes, mais le clavier propose `organise`, `judgement` ou `adviser`. Elles restent hors du lexique, pour ne peser ni
 * sur les fréquences ni sur les candidats ; un mot tapé qui en est une n'est pas corrigé.
 *
 * Construite par `:tools:buildWordLists` et lue depuis `en-GB.accepted.tsv`.
 */
class AcceptedSpellings private constructor(private val preferred: Map<String, String>, private val frequencies: Map<String, Long>) {

    /** Formes proposées des graphies en `z` : les seules qu'un texte récrit avec `s` peut faire naître. */
    private val targets: Set<String> = preferred.entries.filter { 'z' in it.key && it.value.isNotEmpty() }.mapTo(HashSet()) { it.value }

    /** Vrai si la clé [key] est une graphie admise. */
    operator fun contains(key: String): Boolean = key in preferred

    /** Clé proposée à la place de la clé admise [key], ou `null` s'il n'y en a pas. */
    fun preferredOf(key: String): String? = preferred[key]?.ifEmpty { null }

    /** Fréquence de la clé admise [key] dans la liste américaine ; 0 si elle n'y est pas. */
    fun frequencyOf(key: String): Long = frequencies[key] ?: 0L

    /** Vrai si la clé [key] est la forme proposée d'au moins une graphie en `z`. */
    fun isPreferred(key: String): Boolean = key in targets

    /**
     * [typed] récrit avec la lettre de la forme proposée (`organizr` → `organisr`), pour y chercher aussi complétions et
     * corrections ; `null` s'il n'y a rien à récrire.
     */
    fun respell(typed: String): String? = if (targets.isEmpty() || 'z' !in typed) null else typed.replace('z', 's')

    companion object {
        val NONE: AcceptedSpellings = AcceptedSpellings(emptyMap(), emptyMap())

        /**
         * Lit les lignes `graphie admise<TAB>forme proposée[<TAB>fréquence américaine]` (forme proposée vide : aucune ;
         * fréquence absente : 0).
         *
         * @throws SpellingVariantsException sur une ligne sans tabulation, sans graphie admise ou de fréquence illisible.
         */
        fun parse(lines: Sequence<String>): AcceptedSpellings {
            val preferred = HashMap<String, String>()
            val frequencies = HashMap<String, Long>()
            lines.forEachIndexed { index, line ->
                if (line.isEmpty()) return@forEachIndexed
                val tab = line.indexOf('\t')
                val columns = line.split('\t')
                val frequency = columns.getOrNull(2)?.let { it.toLongOrNull() ?: -1L } ?: 0L
                if (tab <= 0 || frequency < 0L) {
                    throw SpellingVariantsException("Table des graphies admises, ligne ${index + 1} invalide : « $line ».")
                }
                val key = line.substring(0, tab).lowercase(Locale.ROOT)
                val to = columns[1].lowercase(Locale.ROOT)
                if (frequency > 0L) frequencies[key] = frequency
                if (preferred[key].isNullOrEmpty()) preferred[key] = to
            }
            return AcceptedSpellings(preferred, frequencies)
        }
    }
}
