package nextglyph.tools.analysis.extreme

import nextglyph.tools.analysis.AnalysisException
import nextglyph.tools.analysis.AnalyzeCorpusCli
import nextglyph.tools.analysis.KeyboardLayout
import nextglyph.tools.wordlists.Language
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Paths

/**
 * `:tools:analyzeExtreme` : simulation X1 du mode extrême ([ExtremeAnalysis]) sur les corpus de **test** de
 * `buildWordLists`, avec les listes de mots lues comme l'application (le français en deux fichiers fusionnés).
 *
 * Arguments : `<dossier wordlists> <dossier corpus> <fichier de sortie> [échantillon en % (1-100)]`.
 */
object AnalyzeExtremeCli {

    const val EXIT_OK = 0
    const val EXIT_FAILURE = 1
    const val EXIT_USAGE = 2

    fun run(arguments: Array<String>, out: PrintStream, err: PrintStream, config: ExtremeConfig = ExtremeConfig()): Int {
        val sample = arguments.getOrNull(3)?.toIntOrNull()
        if (arguments.size !in 3..4 || (arguments.size == 4 && (sample == null || sample !in 1..100))) {
            err.println("Usage : analyzeExtreme <dossier wordlists> <dossier corpus> <fichier de sortie> [échantillon en % (1-100)]")
            return EXIT_USAGE
        }
        val wordLists = Paths.get(arguments[0])
        val corpus = Paths.get(arguments[1])
        val output = Paths.get(arguments[2])
        return try {
            val started = System.nanoTime()
            val fr = AnalyzeCorpusCli.input(Language.FR, KeyboardLayout.AZERTY, wordLists, corpus, out, split = true)
            val en = AnalyzeCorpusCli.input(Language.EN, KeyboardLayout.QWERTY, wordLists, corpus, out, split = true)
            val mixed = AnalyzeCorpusCli.lines(corpus.resolve("mixed-test.txt"))
            val labels = AnalyzeCorpusCli.lines(corpus.resolve("mixed-test-languages.txt")).mapIndexed { i, code ->
                Language.entries.firstOrNull { it.code == code }
                    ?: throw AnalysisException("Étiquette de langue inconnue ligne ${i + 1} : « $code ».")
            }
            val progress = { line: String -> out.println("[${(System.nanoTime() - started) / NANOS_PER_SECOND} s] $line") }
            val effective = if (sample == null) config else config.copy(samplePercent = sample, mixedSamplePercent = sample)
            val report = ExtremeAnalysis(effective, progress).run(fr, en, mixed, labels)
            val seconds = (System.nanoTime() - started) / NANOS_PER_SECOND
            output.parent?.let(Files::createDirectories)
            Files.writeString(output, report + "Durée de l'analyse : $seconds s.\n")
            out.println("Résultats écrits dans $output ($seconds s)")
            EXIT_OK
        } catch (e: AnalysisException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: IOException) {
            err.println("Lecture ou écriture impossible : ${e.message} (lancer :tools:buildWordLists)")
            EXIT_FAILURE
        }
    }

    private const val NANOS_PER_SECOND = 1_000_000_000L
}
