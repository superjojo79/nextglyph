package nextglyph.tools.wordlists

import java.nio.file.Files
import java.nio.file.Path

/**
 * Abréviations de messagerie (`stp`, `mdr`, `lol`, `btw`...) rédigées par le projet (Apache-2.0),
 * versionnées dans `tools/data/abbreviations-<langue>.txt` et ajoutées aux listes de mots.
 *
 * Format d'un fichier : une entrée par ligne, `forme<TAB>fréquence` ; les lignes vides et celles qui
 * commencent par `#` sont ignorées. La fréquence est exprimée dans l'unité de la liste cible (français :
 * fréquence par million × 100, comme Lexique ; anglais : occurrences Tatoeba + a priori de niveau) et
 * reste modérée : au plus [MAX_FREQUENCY].
 */
object Abbreviations {

    /** Plafond de fréquence d'une abréviation : l'ordre de grandeur d'un mot courant de la liste anglaise (niveau 10). */
    const val MAX_FREQUENCY: Long = 1000L

    /** Plus longue abréviation admise : au-delà, ce n'est plus une abréviation de messagerie. */
    const val MAX_LENGTH: Int = 8

    const val COMMENT_PREFIX = "#"

    fun read(file: Path): List<WordEntry> {
        if (!Files.isRegularFile(file)) throw WordListException("Fichier d'abréviations absent : $file")
        return parse(Files.readAllLines(file, Charsets.UTF_8), file.fileName.toString())
    }

    /**
     * @throws WordListException (avec le numéro de ligne) si une ligne n'a pas deux champs, si la
     *   forme est refusée par [WordFilter] ou dépasse [MAX_LENGTH], si la fréquence n'est pas dans
     *   [1, [MAX_FREQUENCY]], ou si une même clé figure deux fois.
     */
    fun parse(lines: List<String>, source: String): List<WordEntry> {
        val seen = HashSet<String>()
        val entries = ArrayList<WordEntry>()
        lines.forEachIndexed { index, raw ->
            val line = raw.trimEnd()
            if (line.isEmpty() || line.startsWith(COMMENT_PREFIX)) return@forEachIndexed
            val where = "$source, ligne ${index + 1}"
            val fields = line.split('\t')
            if (fields.size != 2) throw WordListException("$where : forme et fréquence séparées par une tabulation attendues (« $line »).")
            val form = fields[0]
            val verdict = WordFilter.check(form)
            if (verdict !is WordFilter.Verdict.Accepted) throw WordListException("$where : forme inutilisable « $form ».")
            if (form.length > MAX_LENGTH) throw WordListException("$where : abréviation de plus de $MAX_LENGTH caractères « $form ».")
            val frequency = fields[1].toLongOrNull()
            if (frequency == null || frequency < 1 || frequency > MAX_FREQUENCY) {
                throw WordListException("$where : fréquence « ${fields[1]} » hors de 1 à $MAX_FREQUENCY.")
            }
            if (!seen.add(verdict.key)) throw WordListException("$where : « $form » en double.")
            entries += WordEntry(form, frequency)
        }
        return entries
    }

    /**
     * Ajoute [abbreviations] à [entries] : une forme déjà présente (même forme d'affichage) garde la
     * plus grande des deux fréquences, une forme nouvelle est ajoutée. L'ordre de [entries] est conservé.
     */
    fun merge(entries: List<WordEntry>, abbreviations: List<WordEntry>): List<WordEntry> {
        val wanted = abbreviations.associate { it.display to it.frequency }
        val present = HashSet<String>()
        val merged = ArrayList<WordEntry>(entries.size + abbreviations.size)
        for (entry in entries) {
            val extra = wanted[entry.display]
            if (extra == null) {
                merged += entry
            } else {
                present += entry.display
                merged += entry.copy(frequency = maxOf(entry.frequency, extra))
            }
        }
        for (abbreviation in abbreviations) if (abbreviation.display !in present) merged += abbreviation
        return merged
    }
}
