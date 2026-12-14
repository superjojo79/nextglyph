package nextglyph.tools.analysis.nc2

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class AnalyzeNc2CliTest {
    private val small = Nc2Config(
        sentences = 50, unknownSentences = 50, sigmas = listOf(0.3), thresholds = listOf(0.5), beam = 20, offsetScales = listOf(1.0), users = 1,
        streamWords = 5, buckets = emptyList(), trainingWords = emptyList(), threads = 2, seed = 9L, oovPrior = 0.05, decoderSigma = 0.31,
        rates = StructureRates(0.02, 0.03, 0.04), offsetSdX = 0.11, offsetSdY = 0.07, transferCorrelation = 0.4, priorWeight = 7.0, trainingCalm = 0.9,
        trainingWeight = 0.6,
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
        val code = AnalyzeNc2Cli.run(arrayOf(*args), PrintStream(out, true, Charsets.UTF_8), PrintStream(err, true, Charsets.UTF_8), small)
        return Triple(code, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
    }

    private fun args(root: Path, sentences: String? = null) = listOfNotNull(
        root.resolve("wordlists").toString(), root.resolve("corpus").toString(), root.resolve("lexicons").toString(),
        root.resolve("out/NC2.md").toString(), sentences,
    ).toTypedArray()

    @Nested
    inner class HappyPath {
        @Test
        fun `la commande écrit le rapport`(@TempDir root: Path) {
            prepare(root)

            val (code, out, _) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeNc2Cli.EXIT_OK)
            assertThat(out).contains("Résultats écrits dans")
            assertThat(out).containsPattern("\\[[0-9]{1,3} s\\] NC2 volet 1 en").containsPattern("\\[[0-9]{1,3} s\\] NC2 volet 1 fr")
            assertThat(Files.readString(root.resolve("out/NC2.md"))).contains("(NC2)", "Durée de l'analyse")
        }

        @Test
        fun `le nombre de phrases passé en argument remplace celui de la configuration et garde le reste`(@TempDir root: Path) {
            prepare(root)

            val (code, _, _) = cli(*args(root, "7"))

            assertThat(code).isEqualTo(AnalyzeNc2Cli.EXIT_OK)
            val line = Files.readString(root.resolve("out/NC2.md")).lines().single { it.startsWith("Configuration :") }
            assertThat(line).contains("phrases 7", "hors lexique 50", "σ [0.3]", "σ du décodeur 0.31", "taux omission 0.02 ajout 0.03 inversion 0.04")
            assertThat(line).contains("décalages σx 0.11 σy 0.07", "seuils [0.5]", "utilisateurs 1", "mots par utilisateur 5", "corrélation 0.4", "graine 9")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans argument la commande affiche l'usage`() {
            val (code, _, err) = cli()

            assertThat(code).isEqualTo(AnalyzeNc2Cli.EXIT_USAGE)
            assertThat(err).contains("Usage : analyzeNc2")
        }

        @Test
        fun `un nombre de phrases invalide affiche l'usage`(@TempDir root: Path) {
            prepare(root)

            assertThat(cli(*args(root, "abc")).first).isEqualTo(AnalyzeNc2Cli.EXIT_USAGE)
            assertThat(cli(*args(root, "0")).first).isEqualTo(AnalyzeNc2Cli.EXIT_USAGE)
        }

        @Test
        fun `des dossiers sans données font échouer la commande`(@TempDir root: Path) {
            val (code, _, err) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeNc2Cli.EXIT_FAILURE)
            assertThat(err).isNotBlank()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un seul exemple de phrase suffit`(@TempDir root: Path) {
            prepare(root)

            assertThat(cli(*args(root, "1")).first).isEqualTo(AnalyzeNc2Cli.EXIT_OK)
        }

        @Test
        fun `cinq arguments sont le maximum`(@TempDir root: Path) {
            prepare(root)

            assertThat(cli(*args(root, "2"), "6").first).isEqualTo(AnalyzeNc2Cli.EXIT_USAGE)
        }
    }
}
