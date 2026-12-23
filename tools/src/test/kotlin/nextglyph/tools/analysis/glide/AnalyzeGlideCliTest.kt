package nextglyph.tools.analysis.glide

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class AnalyzeGlideCliTest {

    @TempDir
    lateinit var root: Path

    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private fun run(vararg arguments: String): Int =
        AnalyzeGlideCli.run(arrayOf(*arguments), PrintStream(out, true, "UTF-8"), PrintStream(err, true, "UTF-8"), GlideFixtures.config(), GlideFixtures.config().copy(spatialScale = 1.0, priorWeight = 0.25))

    private fun arguments(): Array<String> {
        val (data, lexicons) = GlideFixtures.corpus(root)
        return arrayOf(data.toString(), lexicons.toString(), root.resolve("out/g1.md").toString())
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `écrit le rapport des groupes de test`() {
            val code = run(*arguments())

            assertThat(code).isEqualTo(AnalyzeGlideCli.EXIT_OK)
            assertThat(Files.readString(root.resolve("out/g1.md"))).startsWith("# G1 : résultats")
            assertThat(out.toString("UTF-8")).contains("Résultats écrits dans", " s] Lecture de test.jsonl")
        }

        @Test
        fun `écrit la grille sur demande`() {
            val code = run(*arguments(), "--grille")

            assertThat(code).isEqualTo(AnalyzeGlideCli.EXIT_OK)
            assertThat(Files.readString(root.resolve("out/g1.md"))).startsWith("# G1 : grille")
        }

        @Test
        fun `avec un modèle, le rapport et la grille utilisent ses réglages`() {
            assertThat(run(*arguments(), "--modele", model())).isEqualTo(AnalyzeGlideCli.EXIT_OK)
            assertThat(Files.readString(root.resolve("out/g1.md"))).contains("spatialScale 1.00, priorWeight 0.25")

            assertThat(run(*arguments(), "--modele", model(), "--grille")).isEqualTo(AnalyzeGlideCli.EXIT_OK)
            val rows = Files.readString(root.resolve("out/g1.md")).lines().filter { it.startsWith("| ") && it[2].isDigit() }
            assertThat(rows).hasSize(3 * 4)
            assertThat(rows.first()).startsWith("| 0.00 |").contains("| 1.00 | 0.30 |")
        }
    }

    private fun model(): String = root.resolve("tiny.nggm").also { Files.write(it, GlideFixtures.tinyModel()) }.toString()

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse un modèle absent, invalide ou sans nom`() {
            val invalid = root.resolve("faux.nggm").also { Files.write(it, byteArrayOf(1)) }

            assertThat(run(*arguments(), "--modele", root.resolve("absent").toString())).isEqualTo(AnalyzeGlideCli.EXIT_FAILURE)
            assertThat(run(*arguments(), "--modele", invalid.toString())).isEqualTo(AnalyzeGlideCli.EXIT_FAILURE)
            assertThat(err.toString("UTF-8")).contains("Modèle de glissement invalide")
            assertThat(run(*arguments(), "--modele")).isEqualTo(AnalyzeGlideCli.EXIT_USAGE)
            assertThat(run(*arguments(), "--autre", "x")).isEqualTo(AnalyzeGlideCli.EXIT_USAGE)
        }

        @Test
        fun `rappelle l'usage quand les arguments ne conviennent pas`() {
            assertThat(run("a", "b")).isEqualTo(AnalyzeGlideCli.EXIT_USAGE)
            assertThat(run("a", "b", "c", "--autre")).isEqualTo(AnalyzeGlideCli.EXIT_USAGE)
            assertThat(run("a", "b", "c", "--grille", "d")).isEqualTo(AnalyzeGlideCli.EXIT_USAGE)
            assertThat(err.toString("UTF-8")).contains("Usage : analyzeGlide")
        }

        @Test
        fun `signale un jeu absent`() {
            val valid = arguments()

            assertThat(run(root.resolve("absent").toString(), valid[1], valid[2])).isEqualTo(AnalyzeGlideCli.EXIT_FAILURE)
            assertThat(err.toString("UTF-8")).contains("Disposition illisible")
        }

        @Test
        fun `signale un lexique ou un modèle corrompu`() {
            val valid = arguments()
            val model = root.resolve("lexicons/en.ngrm")
            val saved = Files.readAllBytes(model)

            Files.write(model, byteArrayOf(1, 2, 3))
            assertThat(run(*valid)).isEqualTo(AnalyzeGlideCli.EXIT_FAILURE)
            Files.write(model, saved)
            Files.write(root.resolve("lexicons/en.nglx"), byteArrayOf(1, 2, 3))
            assertThat(run(*valid)).isEqualTo(AnalyzeGlideCli.EXIT_FAILURE)
            assertThat(err.toString("UTF-8")).contains("Modèle de mot suivant invalide", "Lexique invalide")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `signale une sortie impossible à écrire`() {
            val valid = arguments()

            assertThat(run(valid[0], valid[1], root.toString())).isEqualTo(AnalyzeGlideCli.EXIT_FAILURE)
            assertThat(err.toString("UTF-8")).contains("Lecture ou écriture impossible")
        }
    }
}
