package nextglyph.tools.analysis.cost

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconFormatException
import nextglyph.engine.lexicon.LexiconLanguage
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
 * `:tools:analyzeCost` : coût par frappe du prédicteur bilingue français + anglais ([CostAnalysis]), avec les lexiques
 * et les modèles de `buildLexicons` (ceux de l'APK) et des phrases des corpus de **test**, sur la disposition AZERTY.
 *
 * Arguments : `<dossier corpus> <dossier lexicons> <fichier de sortie> [mots mesurés par langue]`.
 */
object AnalyzeCostCli {

    const val EXIT_OK = 0
    const val EXIT_FAILURE = 1
    const val EXIT_USAGE = 2

    fun run(
        arguments: Array<String>,
        out: PrintStream,
        err: PrintStream,
        config: CostConfig = CostConfig(),
        nanoTime: () -> Long = System::nanoTime,
        allocatedBytes: () -> Long = { 0L },
    ): Int {
        val words = arguments.getOrNull(3)?.toIntOrNull()
        if (arguments.size !in 3..4 || (arguments.size == 4 && (words == null || words < 1))) {
            err.println("Usage : analyzeCost <dossier corpus> <dossier lexicons> <fichier de sortie> [mots mesurés par langue]")
            return EXIT_USAGE
        }
        val effective = if (words == null) config else config.copy(words = words)
        val corpus = Paths.get(arguments[0])
        val lexicons = Paths.get(arguments[1])
        val output = Paths.get(arguments[2])
        return try {
            val languages = listOf(Language.FR, Language.EN)
            val sets = languages.associate { language ->
                language.code to LexiconLanguage.assemble(language.code, LexiconLanguage.files(language.code).map { Lexicon.load(map(lexicons.resolve(it.name))) })
            }
            val models = languages.associate { it.code to NgramModel.load(map(lexicons.resolve("${it.code}.ngrm"))) }
            val warmup = ArrayList<CostLanguage>()
            val measured = ArrayList<CostLanguage>()
            for (language in languages) {
                val sentences = Files.readAllLines(corpus.resolve("${language.code}-test.txt"))
                val sample = sample(sentences, Tokenizer(language), effective.warmupWords + effective.words, Random(effective.seed))
                warmup += CostLanguage(language.code, sample.take(effective.warmupWords))
                measured += CostLanguage(language.code, sample.drop(effective.warmupWords))
            }
            val analysis = CostAnalysis(sets, models, KeyboardLayouts.AZERTY, effective, nanoTime, allocatedBytes)
            val report = analysis.run(warmup, measured)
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

    /** [count] mots d'au moins deux lettres `a`–`z`, avec leur précédent, de phrases de [sentences] tirées au hasard. */
    internal fun sample(sentences: List<String>, tokenizer: Tokenizer, count: Int, random: Random): List<CostWord> {
        val result = ArrayList<CostWord>(count)
        for (sentence in sentences.shuffled(random)) {
            var previous: String? = null
            for (key in CorpusWords.keys(sentence, tokenizer)) {
                if (result.size >= count) return result
                if (key != null && key.length >= 2 && NoisyChannelAnalysis.isPlain(key)) result += CostWord(key, previous)
                previous = key
            }
        }
        return result
    }

    // Fichiers projetés en mémoire, comme les lexiques de l'APK.
    private fun map(path: Path): MappedByteBuffer = FileChannel.open(path).use { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }
}
