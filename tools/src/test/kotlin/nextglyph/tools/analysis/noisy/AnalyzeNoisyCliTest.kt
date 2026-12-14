package nextglyph.tools.analysis.noisy

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class AnalyzeNoisyCliTest {

    private val small = NoisyChannelConfig(
        sentences = 50, unknownSentences = 50, sigmas = listOf(0.3), maxErrors = listOf(1), thresholds = listOf(0.5),
        extremeWords = 10, extremeVariants = listOf(ExtremeVariant("spec", 0.0)), threads = 2,
    )

    private val frList = listOf("de\t100000000", "je\t100000", "suis\t50000", "monsieur\t10000")
    private val enList = listOf("zz\t100000000", "the\t90000", "cat\t30000")

    private fun write(dir: Path, name: String, lines: List<String>) {
        Files.createDirectories(dir)
        Files.write(dir.resolve(name), lines)
    }

    private fun prepare(root: Path) {
        write(root.resolve("wordlists"), "fr.tsv", frList)
        write(root.resolve("wordlists"), "en.tsv", enList)
        write(root.resolve("corpus"), "fr-test.txt", listOf("Je suis monsieur."))
        write(root.resolve("corpus"), "en-test.txt", listOf("The cat."))
        Files.createDirectories(root.resolve("lexicons"))
    }

    private fun cli(vararg args: String): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = AnalyzeNoisyCli.run(arrayOf(*args), PrintStream(out, true, Charsets.UTF_8), PrintStream(err, true, Charsets.UTF_8), small)
        return Triple(code, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
    }

    private fun args(root: Path, sentences: String? = null) = listOfNotNull(
        root.resolve("wordlists").toString(), root.resolve("corpus").toString(), root.resolve("lexicons").toString(),
        root.resolve("out/NC1.md").toString(), sentences,
    ).toTypedArray()

    @Nested
    inner class HappyPath {
        @Test
        fun `la commande écrit le rapport`(@TempDir root: Path) {
            prepare(root)

            val (code, out, _) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeNoisyCli.EXIT_OK)
            assertThat(out).contains("Résultats écrits dans")
            assertThat(out).containsPattern("\\[[0-9]{1,3} s\\] NC1 en").containsPattern("\\[[0-9]{1,3} s\\] NC1 fr")
            assertThat(out).containsPattern("\\([0-9]{1,3} s\\)")
            assertThat(Files.readString(root.resolve("out/NC1.md"))).contains("(NC1)", "Durée de l'analyse")
        }

        @Test
        fun `le nombre de phrases passé en argument remplace celui de la configuration`(@TempDir root: Path) {
            prepare(root)

            val (code, _, _) = cli(*args(root, "7"))

            assertThat(code).isEqualTo(AnalyzeNoisyCli.EXIT_OK)
            assertThat(Files.readString(root.resolve("out/NC1.md"))).contains("sentences=7")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans argument la commande affiche l'usage`() {
            val (code, _, err) = cli()

            assertThat(code).isEqualTo(AnalyzeNoisyCli.EXIT_USAGE)
            assertThat(err).contains("Usage : analyzeNoisy")
        }

        @Test
        fun `un nombre de phrases invalide affiche l'usage`(@TempDir root: Path) {
            val (code, _, err) = cli(*args(root, "zéro"))

            assertThat(code).isEqualTo(AnalyzeNoisyCli.EXIT_USAGE)
            assertThat(err).contains("Usage")
        }

        @Test
        fun `un nombre de phrases nul affiche l'usage`(@TempDir root: Path) {
            val (code, _, _) = cli(*args(root, "0"))

            assertThat(code).isEqualTo(AnalyzeNoisyCli.EXIT_USAGE)
        }

        @Test
        fun `des listes absentes donnent une erreur de lecture`(@TempDir root: Path) {
            val (code, _, err) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeNoisyCli.EXIT_FAILURE)
            assertThat(err).contains("buildLexicons")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un seul nombre de phrases à un est accepté`(@TempDir root: Path) {
            prepare(root)

            val (code, _, _) = cli(*args(root, "1"))

            assertThat(code).isEqualTo(AnalyzeNoisyCli.EXIT_OK)
        }

        @Test
        fun `cinq arguments sont le maximum accepté`(@TempDir root: Path) {
            val (code, _, _) = cli(*args(root, "1"), "de-trop")

            assertThat(code).isEqualTo(AnalyzeNoisyCli.EXIT_USAGE)
        }
    }
}
