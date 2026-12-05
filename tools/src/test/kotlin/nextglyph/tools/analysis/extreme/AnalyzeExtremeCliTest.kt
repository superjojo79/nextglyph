package nextglyph.tools.analysis.extreme

import nextglyph.tools.analysis.KeyboardLayout
import nextglyph.tools.analysis.LanguageInput
import nextglyph.tools.analysis.WordListLoader
import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class AnalyzeExtremeCliTest {

    private val small = ExtremeConfig(sigmas = listOf(0.2), cacheSize = 100, samplePercent = 100, mixedSamplePercent = 100)

    private val frList = listOf("le\t100", "la\t50", "bonjour\t90", "chat\t20", "j'\t50", "ai\t60", "l'\t40", "ecole\t30", "peut-etre\t10")
    private val enList = listOf("the\t100", "cat\t20", "don't\t40")
    private val frTest = listOf("Bonjour le chat.", "J'ai l'ecole, peut-etre 2 fois.")
    private val enTest = listOf("The cat.", "Don't see Tom.")

    private fun input(language: Language, list: List<String>, test: List<String>, layout: KeyboardLayout) =
        LanguageInput(language, WordListLoader.load(list.asSequence(), language.code), layout, test)

    private fun write(dir: Path, name: String, lines: List<String>) {
        Files.createDirectories(dir)
        Files.write(dir.resolve(name), lines)
    }

    private fun prepare(root: Path, labels: List<String> = listOf("fr", "fr", "en", "en")) {
        write(root.resolve("wordlists"), "fr.tsv", frList)
        write(root.resolve("wordlists"), "en.tsv", enList)
        write(root.resolve("corpus"), "fr-test.txt", frTest)
        write(root.resolve("corpus"), "en-test.txt", enTest)
        write(root.resolve("corpus"), "mixed-test.txt", frTest + enTest)
        write(root.resolve("corpus"), "mixed-test-languages.txt", labels)
    }

    private fun cli(vararg args: String): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = AnalyzeExtremeCli.run(arrayOf(*args), PrintStream(out, true, Charsets.UTF_8), PrintStream(err, true, Charsets.UTF_8), small)
        return Triple(code, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
    }

    private fun args(root: Path, sample: String? = null) = listOfNotNull(
        root.resolve("wordlists").toString(), root.resolve("corpus").toString(), root.resolve("out/X1.md").toString(), sample,
    ).toTypedArray()

    @Nested
    inner class HappyPath {
        @Test
        fun `la simulation rend un rapport avec les trois scénarios`() {
            val logs = ArrayList<String>()

            val report = ExtremeAnalysis(small, logs::add).run(
                input(Language.FR, frList, frTest, KeyboardLayout.AZERTY),
                input(Language.EN, enList, enTest, KeyboardLayout.QWERTY),
                frTest + enTest,
                listOf(Language.FR, Language.FR, Language.EN, Language.EN),
            )

            assertThat(report).contains(
                "# Résultats bruts de `:tools:analyzeExtreme` (X1)", "Lexiques : fr 1 fichier(s) ; en 1 fichier(s)",
                "### fr : ", "### en : ", "### mixte : ", "**Verdict : ",
            )
            assertThat(logs).contains("X1 fr : début", "X1 en : début", "X1 mixte : début")
            assertThat(logs.filter { it.contains("phrases") }).hasSize(3)
        }

        @Test
        fun `la commande écrit le rapport`(@TempDir root: Path) {
            prepare(root)

            val (code, out, err) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeExtremeCli.EXIT_OK)
            assertThat(err).isEmpty()
            assertThat(out).contains("Résultats écrits dans", "X1 fr")
            assertThat(Files.readString(root.resolve("out/X1.md"))).contains("samplePercent=100", "## 5. Taps bruités", "Durée de l'analyse")
        }

        @Test
        fun `l'échantillon en argument remplace celui de la configuration`(@TempDir root: Path) {
            prepare(root)

            val (code, _, _) = cli(*args(root, "7"))

            assertThat(code).isEqualTo(AnalyzeExtremeCli.EXIT_OK)
            assertThat(Files.readString(root.resolve("out/X1.md"))).contains("samplePercent=7, mixedSamplePercent=7")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un nombre d'arguments faux affiche l'usage`() {
            val (code, _, err) = cli("a", "b")

            assertThat(code).isEqualTo(AnalyzeExtremeCli.EXIT_USAGE)
            assertThat(err).contains("Usage : analyzeExtreme")
        }

        @Test
        fun `un échantillon invalide affiche l'usage`(@TempDir root: Path) {
            for (bad in listOf("0", "101", "abc")) {
                val (code, _, err) = cli(*args(root, bad))

                assertThat(code).isEqualTo(AnalyzeExtremeCli.EXIT_USAGE)
                assertThat(err).contains("Usage")
            }
        }

        @Test
        fun `des fichiers absents sont signalés`(@TempDir root: Path) {
            val (code, _, err) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeExtremeCli.EXIT_FAILURE)
            assertThat(err).contains("Lecture ou écriture impossible", "buildWordLists")
        }

        @Test
        fun `une étiquette de langue inconnue est signalée`(@TempDir root: Path) {
            prepare(root, listOf("fr", "xx", "en", "en"))

            val (code, _, err) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeExtremeCli.EXIT_FAILURE)
            assertThat(err).contains("Étiquette de langue inconnue ligne 2", "xx")
        }

        @Test
        fun `un corpus mixte et ses étiquettes de tailles différentes sont refusés`() {
            assertThatThrownBy {
                ExtremeAnalysis(small).run(
                    input(Language.FR, frList, frTest, KeyboardLayout.AZERTY),
                    input(Language.EN, enList, enTest, KeyboardLayout.QWERTY),
                    frTest,
                    listOf(Language.FR),
                )
            }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("ne correspondent pas")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `l'échantillon 1 et l'échantillon 100 sont acceptés`(@TempDir root: Path) {
            prepare(root)

            assertThat(cli(*args(root, "1")).first).isEqualTo(AnalyzeExtremeCli.EXIT_OK)
            assertThat(cli(*args(root, "100")).first).isEqualTo(AnalyzeExtremeCli.EXIT_OK)
        }

        @Test
        fun `un échantillon réduit n'analyse qu'une partie des phrases`() {
            val config = small.copy(samplePercent = 1, mixedSamplePercent = 25)

            val report = ExtremeAnalysis(config).run(
                input(Language.FR, frList, frTest, KeyboardLayout.AZERTY),
                input(Language.EN, enList, enTest, KeyboardLayout.QWERTY),
                frTest + enTest,
                listOf(Language.FR, Language.FR, Language.EN, Language.EN),
            )

            // 25 % de 4 phrases : une seule phrase du corpus mixte.
            assertThat(report).contains("### mixte : 3 mots")
        }

        @Test
        fun `les trois codes de sortie sont distincts`() {
            assertThat(setOf(AnalyzeExtremeCli.EXIT_OK, AnalyzeExtremeCli.EXIT_FAILURE, AnalyzeExtremeCli.EXIT_USAGE)).hasSize(3)
        }
    }
}
