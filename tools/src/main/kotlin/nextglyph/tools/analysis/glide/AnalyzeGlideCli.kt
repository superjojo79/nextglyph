package nextglyph.tools.analysis.glide

import nextglyph.engine.lexicon.LexiconFormatException
import nextglyph.engine.ngram.NgramFormatException
import nextglyph.tools.analysis.AnalysisException
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Paths

/**
 * `:tools:analyzeGlide` : mesure G1 du décodeur de glissement sur des tracés réels (jeu FUTO, non distribué et non
 * téléchargé par la construction, voir `docs/analysis/G1-glissement.md`).
 *
 * Arguments : `<dossier du jeu> <dossier lexicons> <fichier de sortie> [--grille]` ; avec `--grille`, la recherche des
 * hyperparamètres sur le jeu de développement, sans toucher aux groupes de test.
 */
object AnalyzeGlideCli {

    const val EXIT_OK = 0
    const val EXIT_FAILURE = 1
    const val EXIT_USAGE = 2
    const val GRID_OPTION = "--grille"

    fun run(arguments: Array<String>, out: PrintStream, err: PrintStream, config: GlideConfig = GlideConfig()): Int {
        if (arguments.size !in 3..4 || (arguments.size == 4 && arguments[3] != GRID_OPTION)) {
            err.println("Usage : analyzeGlide <dossier du jeu FUTO> <dossier lexicons> <fichier de sortie> [$GRID_OPTION]")
            return EXIT_USAGE
        }
        val output = Paths.get(arguments[2])
        return try {
            val started = System.nanoTime()
            val analysis = GlideAnalysis(Paths.get(arguments[0]), Paths.get(arguments[1]), config) { line ->
                out.println("[${(System.nanoTime() - started) / NANOS_PER_SECOND} s] $line")
            }
            val report = if (arguments.size == 4) analysis.tune() else analysis.run()
            output.toAbsolutePath().parent?.let(Files::createDirectories)
            Files.writeString(output, report)
            out.println("Résultats écrits dans $output")
            EXIT_OK
        } catch (e: AnalysisException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: LexiconFormatException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: NgramFormatException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: IOException) {
            err.println("Lecture ou écriture impossible : ${e.message}")
            EXIT_FAILURE
        }
    }

    private const val NANOS_PER_SECOND = 1_000_000_000L
}
