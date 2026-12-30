package nextglyph.tools.analysis.cost

import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.ngram.NgramPruning
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Tokenizer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random

class AnalyzeCostCliTest {

    private val small = CostConfig(words = 3, warmupWords = 2, warmupPasses = 1)

    private val french = listOf("je", "suis", "monsieur", "le", "chat", "dort", "bien")
    private val english = listOf("the", "cat", "sleeps", "very", "well")

    private fun prepare(root: Path) {
        val corpus = Files.createDirectories(root.resolve("corpus"))
        val lexicons = Files.createDirectories(root.resolve("lexicons"))
        Files.write(corpus.resolve("fr-test.txt"), listOf("Je suis monsieur.", "Le chat dort bien."))
        Files.write(corpus.resolve("en-test.txt"), listOf("The cat sleeps very well."))
        for ((language, words) in listOf("fr" to french, "en" to english)) {
            for (file in LexiconLanguage.files(language)) {
                val builder = LexiconBuilder(file.language)
                for ((i, word) in words.withIndex()) builder.add(word, 100L + i)
                Files.write(lexicons.resolve(file.name), builder.toByteArray())
            }
            val model = NgramModelBuilder(language, NgramPruning(minBigramCount = 1, minTrigramCount = 1, minTrigramGain = 0.0))
            model.addSentence(words, 2)
            Files.write(lexicons.resolve("$language.ngrm"), model.build())
        }
    }

    private fun cli(vararg args: String, config: CostConfig = small): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        var time = 0L
        val code = AnalyzeCostCli.run(
            arrayOf(*args), PrintStream(out, true, Charsets.UTF_8), PrintStream(err, true, Charsets.UTF_8), config,
            nanoTime = { time += 2_000_000; time },
        )
        return Triple(code, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
    }

    private fun args(root: Path, words: String? = null) = listOfNotNull(
        root.resolve("corpus").toString(), root.resolve("lexicons").toString(), root.resolve("out/cost.md").toString(), words,
    ).toTypedArray()

    @Nested
    inner class HappyPath {
        @Test
        fun `la commande mesure les deux langues et écrit le rapport`(@TempDir root: Path) {
            prepare(root)

            val (code, out, err) = cli(*args(root))

            assertThat(err).isEmpty()
            assertThat(code).isEqualTo(AnalyzeCostCli.EXIT_OK)
            val report = Files.readString(root.resolve("out/cost.md"))
            assertThat(out).contains(report, "Résultats écrits dans")
            assertThat(report).contains("3 mots mesurés et 2 d'échauffement", "| avec décodeur | langue fr |", "| sans décodeur | langue en |")
            assertThat(report).contains("| 2.00 | 2.00 | 2.00 | 2.00 | 0.00 |")
        }

        @Test
        fun `le nombre de mots passé en argument remplace celui de la configuration et garde le reste`(@TempDir root: Path) {
            prepare(root)

            val (code, _, _) = cli(*args(root, "1"))

            assertThat(code).isEqualTo(AnalyzeCostCli.EXIT_OK)
            assertThat(Files.readString(root.resolve("out/cost.md"))).contains("1 mots mesurés et 2 d'échauffement", "1 passes")
        }

        @Test
        fun `l'échantillon garde les mots d'au moins deux lettres avec leur précédent`() {
            val words = AnalyzeCostCli.sample(listOf("Il y a un chat."), Tokenizer(Language.FR), 10, Random(1))

            assertThat(words).containsExactly(CostWord("il", null), CostWord("un", "a"), CostWord("chat", "un"))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `des arguments invalides affichent l'usage`(@TempDir root: Path) {
            val cases = listOf(emptyArray<String>(), args(root).copyOf(2).map { it!! }.toTypedArray(), args(root, "0"), args(root, "x"), args(root, "1") + "2")

            for (arguments in cases) {
                val (code, _, err) = cli(*arguments)

                assertThat(code).`as`(arguments.joinToString()).isEqualTo(AnalyzeCostCli.EXIT_USAGE)
                assertThat(err).startsWith("Usage : analyzeCost")
            }
        }

        @Test
        fun `des lexiques absents sont signalés`(@TempDir root: Path) {
            val (code, _, err) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeCostCli.EXIT_FAILURE)
            assertThat(err).contains("Lecture ou écriture impossible", "buildLexicons")
        }

        @Test
        fun `un lexique ou un modèle corrompu fait échouer la commande`(@TempDir root: Path) {
            for (name in listOf(LexiconLanguage.files("en").first().name, "fr.ngrm")) {
                // Un dossier par cas : un lexique projeté en mémoire ne se réécrit pas sous Windows.
                val case = Files.createDirectory(root.resolve(name.substringBefore('.') + "-cas"))
                prepare(case)
                Files.write(case.resolve("lexicons/$name"), ByteArray(64) { 7 })

                val (code, _, err) = cli(*args(case))

                assertThat(code).`as`(name).isEqualTo(AnalyzeCostCli.EXIT_FAILURE)
                assertThat(err).isNotBlank()
            }
        }

        @Test
        fun `un corpus sans mot utilisable fait échouer la commande`(@TempDir root: Path) {
            prepare(root)
            Files.write(root.resolve("corpus/fr-test.txt"), listOf("12 34."))
            Files.write(root.resolve("corpus/en-test.txt"), listOf("56."))

            val (code, _, err) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeCostCli.EXIT_FAILURE)
            assertThat(err).contains("Aucune frappe à mesurer.")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `l'échantillon s'arrête au nombre demandé`() {
            val sentences = listOf("Je suis monsieur.", "Le chat dort bien.")

            assertThat(AnalyzeCostCli.sample(sentences, Tokenizer(Language.FR), 0, Random(1))).isEmpty()
            assertThat(AnalyzeCostCli.sample(sentences, Tokenizer(Language.FR), 3, Random(1))).hasSize(3)
            assertThat(AnalyzeCostCli.sample(sentences, Tokenizer(Language.FR), 50, Random(1))).hasSize(7)
        }

        @Test
        fun `un fichier de sortie sans dossier parent est accepté tel quel`(@TempDir root: Path) {
            prepare(root)
            val output = root.resolve("cost.md")

            val (code, _, _) = cli(root.resolve("corpus").toString(), root.resolve("lexicons").toString(), output.toString())

            assertThat(code).isEqualTo(AnalyzeCostCli.EXIT_OK)
            assertThat(output).exists()
        }
    }
}
