package nextglyph.tools.analysis.nc4

import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconFormatException
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramFormatException
import nextglyph.engine.ngram.NgramModel
import nextglyph.tools.analysis.CorpusWords
import nextglyph.tools.analysis.noisy.NoisyChannelAnalysis
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Tokenizer
import java.io.IOException
import java.io.PrintStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.random.Random

/**
 * `:tools:analyzeExtremeCorrection` : la correction sûre en mode extrême, avant et après ([ExtremeCorrectionAnalysis]),
 * avec les lexiques et les modèles de `buildLexicons` (ceux de l'APK) et des phrases des corpus de **test** français et
 * anglais.
 *
 * Arguments : `<dossier corpus> <dossier lexicons> <fichier de sortie> [phrases par langue] [phrases hors lexique]
 * [graine] [seuil du décodeur seul]`. Le seuil (`NoisyConfig.extremeSoloThreshold`) vaut `accord` (le moteur doit
 * proposer le même mot) ou un nombre entre 0 et 1 ; il sert à mesurer les règles écartées.
 */
object AnalyzeNc4Cli {

    const val EXIT_OK = 0
    const val EXIT_FAILURE = 1
    const val EXIT_USAGE = 2

    /** Valeur du seuil du décodeur seul qui exige l'accord du moteur. */
    private const val AGREEMENT = "accord"

    fun run(arguments: Array<String>, out: PrintStream, err: PrintStream, config: Nc4Config = Nc4Config()): Int {
        val sentences = arguments.getOrNull(3)?.toIntOrNull()
        val unknown = arguments.getOrNull(4)?.toIntOrNull()
        val seed = arguments.getOrNull(5)?.toLongOrNull()
        val rule = arguments.getOrNull(6)
        val threshold = rule?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }
        if (arguments.size !in 3..7 || (arguments.size > 3 && (sentences == null || sentences < 1)) ||
            (arguments.size > 4 && (unknown == null || unknown < 0)) || (arguments.size > 5 && seed == null) ||
            (rule != null && rule != AGREEMENT && threshold == null)
        ) {
            err.println(
                "Usage : analyzeExtremeCorrection <dossier corpus> <dossier lexicons> <fichier de sortie> " +
                    "[phrases par langue] [phrases hors lexique] [graine] [$AGREEMENT | seuil du décodeur seul]",
            )
            return EXIT_USAGE
        }
        val effective = config.copy(
            sentences = sentences ?: config.sentences,
            unknownSentences = unknown ?: config.unknownSentences,
            seed = seed ?: config.seed,
            noisy = if (rule == null) config.noisy else config.noisy.copy(extremeSoloThreshold = threshold),
        )
        val corpus = Paths.get(arguments[0])
        val lexicons = Paths.get(arguments[1])
        val output = Paths.get(arguments[2])
        return try {
            val languages = listOf(Language.FR, Language.EN)
            val sets = { loadSets(lexicons, languages) }
            val models = { languages.associate { it.code to NgramModel.load(map(lexicons.resolve("${it.code}.ngrm"))) } }
            val known = sets()
            val typed = languages.flatMap { language ->
                val lines = Files.readAllLines(corpus.resolve("${language.code}-test.txt"))
                sample(lines, language.code, Tokenizer(language), effective) { word -> known.values.any { it.containsKey(word) } }
            }
            val results = ExtremeCorrectionAnalysis(sets, models, effective).run(typed, out::println)
            val report = ExtremeCorrectionAnalysis.render(results, effective)
            output.toAbsolutePath().parent?.let(Files::createDirectories)
            Files.writeString(output, report)
            out.println(report)
            out.println("Résultats écrits dans $output")
            EXIT_OK
        } catch (e: LexiconFormatException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: NgramFormatException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: IOException) {
            err.println("Lecture ou écriture impossible : ${e.message} (lancer :tools:buildLexicons)")
            EXIT_FAILURE
        } catch (e: IllegalArgumentException) {
            err.println(e.message)
            EXIT_FAILURE
        }
    }

    /**
     * Phrases de [lines] tirées au hasard : `sentences` phrases quelconques, puis `unknownSentences` autres qui ont un
     * mot hors lexique, pour que ces mots soient assez nombreux dans la mesure.
     */
    internal fun sample(
        lines: List<String>,
        language: String,
        tokenizer: Tokenizer,
        config: Nc4Config,
        known: (String) -> Boolean,
    ): List<Nc4Sentence> {
        val result = ArrayList<Nc4Sentence>(config.sentences + config.unknownSentences)
        var general = 0
        var withUnknown = 0
        for (line in lines.shuffled(Random(config.seed))) {
            if (general >= config.sentences && withUnknown >= config.unknownSentences) break
            val words = tokenizer.tokens(line).map { token ->
                val key = CorpusWords.keyOf(token)
                if (key != null && NoisyChannelAnalysis.isPlain(key)) Nc4Word(key) else Nc4Word(token, typed = false)
            }
            if (words.none { it.typed }) continue
            if (general < config.sentences) {
                general++
            } else if (words.any { it.typed && !known(it.text) }) {
                withUnknown++
            } else {
                continue
            }
            result += Nc4Sentence(language, words)
        }
        return result
    }

    private fun loadSets(lexicons: Path, languages: List<Language>): Map<String, LexiconSet> = languages.associate { language ->
        language.code to LexiconLanguage.assemble(language.code, LexiconLanguage.files(language.code).map { Lexicon.load(map(lexicons.resolve(it.name))) })
    }

    // Fichiers projetés en mémoire, comme les lexiques de l'APK.
    private fun map(path: Path): MappedByteBuffer = FileChannel.open(path).use { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }
}
