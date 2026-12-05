package nextglyph.tools.lexicons

import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.ngram.NgramPruning
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path

class BuildLanguageLexiconsCliTest {

    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()
    private val stdout: String get() = out.toString(Charsets.UTF_8)
    private val stderr: String get() = err.toString(Charsets.UTF_8)
    private val keepAll = NgramPruning(minBigramCount = 1, minTrigramCount = 1, minTrigramGain = 0.0)

    private fun write(path: Path, vararg lines: String) {
        Files.createDirectories(path.parent)
        Files.write(path, lines.toList())
    }

    private fun spanish(dir: Path) {
        write(dir.resolve("lists/es.tsv"), "la\t100", "casa\t50", "grande\t20", "año\t5")
        write(dir.resolve("corpus/es-train.txt"), "La casa grande.", "La casa grande.")
        write(dir.resolve("corpus/es-test.txt"), "La casa grande.")
    }

    private fun run(dir: Path, cli: BuildLanguageLexiconsCli = BuildLanguageLexiconsCli(pruning = keepAll)): Int =
        cli.run(
            arrayOf(dir.resolve("lists").toString(), dir.resolve("corpus").toString(), dir.resolve("out").toString()),
            PrintStream(out, true, Charsets.UTF_8), PrintStream(err, true, Charsets.UTF_8),
        )

    @Nested
    inner class HappyPath {
        @Test
        fun `construit lexique et modèle de la langue dont la liste existe, et seulement celle-là`(@TempDir dir: Path) {
            spanish(dir)

            val code = run(dir)

            assertThat(code).isZero()
            val lexicon = Lexicon.load(ByteBuffer.wrap(Files.readAllBytes(dir.resolve("out/es.nglx"))))
            assertThat(lexicon.languageTag).isEqualTo("es")
            assertThat(lexicon.displayForms("ano").map { it.form }).containsExactly("año")
            val model = NgramModel.load(ByteBuffer.wrap(Files.readAllBytes(dir.resolve("out/es.ngrm"))))
            assertThat(model.vocabularySize).isGreaterThan(0)
            assertThat(dir.resolve("out/nl.nglx")).doesNotExist()
            assertThat(dir.resolve("out/fr.ngrm")).doesNotExist()
            assertThat(dir.resolve("out/report.md")).exists()
            assertThat(dir.resolve("out/ngram-report.md")).exists()
            assertThat(stderr).isEmpty()
        }

        @Test
        fun `aucune liste de langue de paquet - rien à faire, succès`(@TempDir dir: Path) {
            write(dir.resolve("lists/fr.tsv"), "de\t1")

            val code = run(dir)

            assertThat(code).isZero()
            assertThat(stdout).contains("rien à construire")
            assertThat(dir.resolve("out")).doesNotExist()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `nombre d'arguments incorrect - usage`() {
            val code = BuildLanguageLexiconsCli().run(arrayOf("a"), PrintStream(out), PrintStream(err, true, Charsets.UTF_8))

            assertThat(code).isEqualTo(1)
            assertThat(stderr).contains("Usage : buildLanguageLexicons")
        }

        @Test
        fun `corpus de test absent - échec signalé`(@TempDir dir: Path) {
            write(dir.resolve("lists/es.tsv"), "la\t100")
            Files.createDirectories(dir.resolve("corpus"))

            val code = run(dir)

            assertThat(code).isEqualTo(1)
            assertThat(stderr).isNotEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `budget de lexique d'un octet de moins que la taille - échec, rapport écrit quand même`(@TempDir dir: Path) {
            spanish(dir)

            val code = run(dir, BuildLanguageLexiconsCli(lexiconBudget = 10, pruning = keepAll))

            assertThat(code).isEqualTo(1)
            assertThat(stderr).contains("au-delà du budget de 10 octets")
            assertThat(dir.resolve("out/report.md")).exists()
        }

        @Test
        fun `les budgets des langues de paquet dépassent ceux de l'APK`() {
            assertThat(BuildLanguageLexiconsCli.LANGUAGE_LEXICON_BUDGET_BYTES).isGreaterThan(SIZE_BUDGET_BYTES)
            assertThat(BuildLanguageLexiconsCli.LANGUAGE_NGRAM_BUDGET_BYTES)
                .isGreaterThan(nextglyph.tools.ngrams.NGRAM_SIZE_BUDGET_BYTES)
        }
    }
}
