package nextglyph.tools.lm

import nextglyph.engine.lm.*
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Tokenizer
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Micro-benchmark du reclassement : rejoue une trace de saisie (candidats déjà calculés par le moteur) avec le seul
 * modèle neuronal, sans dépendance au moteur, pour tourner à l'identique sur PC et sur Android (`app_process`).
 *
 * Lignes de la trace (séparées par des tabulations, listes séparées par `|`) :
 * `S` nouvelle phrase ; `W <mot> <mots proposés avant la première lettre>` ; `L <candidats d'une lettre>` ;
 * `E <candidats à l'espace>` ; `A <mot>` : le mot est validé et rejoint le contexte.
 */
class LmBenchmark(private val model: NeuralLm) {

    /** Durées en nanosecondes, par étape et par mot. */
    class Result(
        val start: List<Long>,
        val letters: List<Long>,
        val space: List<Long>,
        val append: List<Long>,
        val perWord: List<Long>,
    )

    private val tokenizer = Tokenizer(Language.FR)

    /** Rejoue [trace] [passes] fois et ne garde que les durées de la dernière passe (les précédentes chauffent la JIT). */
    fun run(trace: List<String>, passes: Int = 3): Result {
        require(passes >= 1) { "Au moins une passe ($passes)." }
        var result = Result(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        repeat(passes) { result = replay(trace) }
        return result
    }

    private fun replay(trace: List<String>): Result {
        val start = ArrayList<Long>()
        val letters = ArrayList<Long>()
        val space = ArrayList<Long>()
        val append = ArrayList<Long>()
        val perWord = ArrayList<Long>()
        var scorer = SentenceScorer(model)
        var scores = HashMap<String, Double>()
        var word = 0L

        fun rank(candidates: List<String>): Long {
            val begin = System.nanoTime()
            candidates.sortedByDescending { text ->
                scores.getOrPut(text) {
                    val parts = tokenizer.tokens(text)
                    if (parts.isEmpty()) -16.0 else scorer.logProb(*parts.toTypedArray())
                }
            }
            return System.nanoTime() - begin
        }

        for (line in trace) {
            val fields = line.split('\t')
            when (fields[0]) {
                "S" -> {
                    scorer = SentenceScorer(model)
                    scores = HashMap()
                }
                "W" -> rank(fields[2].split('|')).also { start += it; word += it }
                "L" -> rank(fields[1].split('|')).also { letters += it; word += it }
                "E" -> rank(fields[1].split('|')).also { space += it; word += it }
                "A" -> {
                    val begin = System.nanoTime()
                    scorer.append(fields[1])
                    scores = HashMap()
                    val elapsed = System.nanoTime() - begin
                    append += elapsed
                    perWord += word + elapsed
                    word = 0
                }
                else -> throw IllegalArgumentException("Ligne de trace inconnue : « $line ».")
            }
        }
        return Result(start, letters, space, append, perWord)
    }

    companion object {
        /** Quantile [quantile] (0..1) de [nanos], en millisecondes ; 0 s'il n'y a pas de mesure. */
        fun millis(nanos: List<Long>, quantile: Double): Double {
            require(quantile in 0.0..1.0) { "Le quantile doit être dans [0, 1] ($quantile)." }
            if (nanos.isEmpty()) return 0.0
            val sorted = nanos.sorted()
            return sorted[minOf(sorted.size - 1, (sorted.size * quantile).toInt())] / 1e6
        }

        fun render(result: Result): String = buildString {
            for ((label, values) in listOf(
                "mots proposes avant la premiere lettre" to result.start,
                "reclassement a chaque lettre" to result.letters,
                "reclassement a l'espace" to result.space,
                "ajout du mot valide au contexte" to result.append,
                "total par mot tape" to result.perWord,
            )) {
                appendLine(String.format(java.util.Locale.ROOT, "%-40s mediane %7.2f ms  p95 %7.2f ms  (%d mesures)", label, millis(values, 0.5), millis(values, 0.95), values.size))
            }
        }
    }
}

/** Arguments : fichier du modèle `.nglm`, fichier de trace, nombre de passes (facultatif, 3 par défaut). */
fun main(args: Array<String>) {
    require(args.size in 2..3) { "Usage : LmBenchmark <modele.nglm> <trace.txt> [passes]" }
    val model = NeuralLm.load(Files.readAllBytes(Paths.get(args[0])))
    val trace = Files.readAllLines(Paths.get(args[1]))
    val result = LmBenchmark(model).run(trace, args.getOrNull(2)?.toInt() ?: 3)
    print(LmBenchmark.render(result))
}
