package nextglyph.engine.lexicon

import java.util.Locale

/** Table des graphies illisible. */
class SpellingVariantsException(message: String) : RuntimeException(message)

/**
 * Graphies britanniques face au corpus, américain pour l'essentiel (issue #81). Les modèles de mot suivant et
 * neuronal ne connaissent bien que la graphie américaine : on les interroge avec [toAmerican] et on traduit leurs
 * propositions avec [localize], pour qu'aucune graphie américaine ne revienne dans la variante britannique.
 *
 * Construite par `:tools:buildWordLists` et lue depuis `en-GB.variants.tsv`.
 */
class SpellingVariants private constructor(
    private val british: Map<String, String>,
    private val american: Map<String, String>,
    private val unpaired: Set<String>,
) {
    /** Forme américaine (minuscules) de [word], ou [word] tel quel s'il n'a pas de graphie propre au britannique. */
    fun toAmerican(word: String): String = american[word.lowercase(Locale.ROOT)] ?: word

    /**
     * Forme britannique d'un mot proposé par un modèle : l'équivalent de la table (majuscule initiale conservée),
     * [word] tel quel s'il est commun, ou `null` s'il est propre à l'américain sans équivalent connu.
     */
    fun localize(word: String): String? {
        val key = word.lowercase(Locale.ROOT)
        val replacement = british[key] ?: return if (key in unpaired) null else word
        return if (word.firstOrNull()?.isUpperCase() == true) {
            replacement.replaceFirstChar { it.uppercase(Locale.ROOT) }
        } else {
            replacement
        }
    }

    companion object {
        private const val CONTEXT_MARK = '<'

        /**
         * Lit les lignes `américain<TAB>britannique` (britannique vide : pas d'équivalent). La première ligne d'une
         * forme américaine donne la graphie proposée. Une ligne `<britannique<TAB>commun` ne traduit que le contexte
         * (`<programme<TAB>program`) : la forme commune reste proposée telle quelle.
         *
         * @throws SpellingVariantsException sur une ligne sans tabulation ou sans forme américaine.
         */
        fun parse(lines: Sequence<String>): SpellingVariants {
            val british = HashMap<String, String>()
            val american = HashMap<String, String>()
            val unpaired = HashSet<String>()
            lines.forEachIndexed { index, line ->
                if (line.isEmpty()) return@forEachIndexed
                val tab = line.indexOf('\t')
                if (tab <= 0) throw SpellingVariantsException("Table des graphies, ligne ${index + 1} invalide : « $line ».")
                val from = line.substring(0, tab).lowercase(Locale.ROOT)
                val to = line.substring(tab + 1)
                if (from.startsWith(CONTEXT_MARK)) {
                    american.putIfAbsent(from.substring(1), to.lowercase(Locale.ROOT))
                } else if (to.isEmpty()) {
                    unpaired += from
                } else {
                    british.putIfAbsent(from, to)
                    american.putIfAbsent(to.lowercase(Locale.ROOT), from)
                }
            }
            return SpellingVariants(british, american, unpaired)
        }
    }
}
