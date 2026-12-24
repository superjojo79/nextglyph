package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideFormatException
import nextglyph.engine.glide.GlideNetwork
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
 * Arguments : `<dossier du jeu> <dossier lexicons> <fichier de sortie> [--modele <fichier>] [--grille]` ; avec `--grille`, la recherche des
 * hyperparamètres sur le jeu de développement, sans toucher aux groupes de test ; avec `--modele <fichier>`, le décodeur
 * utilise l'encodeur appris (`tools/glide`, voir `docs/analysis/G1b-glissement-appris.md`) et ses propres réglages.
 */
object AnalyzeGlideCli {

    const val EXIT_OK = 0
    const val EXIT_FAILURE = 1
    const val EXIT_USAGE = 2
    const val GRID_OPTION = "--grille"
    const val MODEL_OPTION = "--modele"

    fun run(
        arguments: Array<String>,
        out: PrintStream,
        err: PrintStream,
        config: GlideConfig = GlideConfig(),
        learned: GlideConfig = GlideConfig.learned(),
    ): Int {
        val grid = arguments.lastOrNull() == GRID_OPTION
        val rest = if (grid) arguments.dropLast(1) else arguments.toList()
        val withModel = rest.size == PATHS + 2 && rest[PATHS] == MODEL_OPTION
        if (rest.size != PATHS && !withModel) {
            err.println("Usage : analyzeGlide <dossier du jeu FUTO> <dossier lexicons> <fichier de sortie> [$MODEL_OPTION <fichier>] [$GRID_OPTION]")
            return EXIT_USAGE
        }
        val output = Paths.get(rest[2])
        return try {
            val started = System.nanoTime()
            val network = if (withModel) GlideNetwork.load(Files.readAllBytes(Paths.get(rest.last()))) else null
            val analysis = GlideAnalysis(Paths.get(rest[0]), Paths.get(rest[1]), if (withModel) learned else config, network) { line ->
                out.println("[${(System.nanoTime() - started) / NANOS_PER_SECOND} s] $line")
            }
            val report = if (grid && withModel) analysis.tuneLearned() else if (grid) analysis.tune() else analysis.run()
            output.toAbsolutePath().parent?.let(Files::createDirectories)
            Files.writeString(output, report)
            out.println("Résultats écrits dans $output")
            EXIT_OK
        } catch (e: AnalysisException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: GlideFormatException) {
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

    private const val PATHS = 3
    private const val NANOS_PER_SECOND = 1_000_000_000L
}
