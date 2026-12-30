package nextglyph.tools.analysis.nc4

import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.ngram.NgramPruning
import nextglyph.engine.predict.Prudence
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

class AnalyzeNc4CliTest {

    private val small = Nc4Config(sentences = 2, unknownSentences = 1, sigmas = listOf(0.0), threads = 1, prudences = listOf(Prudence.NORMAL))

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

    private fun cli(vararg args: String): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = AnalyzeNc4Cli.run(arrayOf(*args), PrintStream(out, true, Charsets.UTF_8), PrintStream(err, true, Charsets.UTF_8), small)
        return Triple(code, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
    }

    private fun args(root: Path, vararg more: String) = arrayOf(
        root.resolve("corpus").toString(), root.resolve("lexicons").toString(), root.resolve("out/nc4.md").toString(), *more,
    )

    private fun sample(lines: List<String>, config: Nc4Config, known: (String) -> Boolean = { true }) =
        AnalyzeNc4Cli.sample(lines, "fr", Tokenizer(Language.FR), config, known)

    private fun words(sentence: Nc4Sentence) = sentence.words.filter { it.typed }.map { it.text }

    @Nested
    inner class HappyPath {
        @Test
        fun `la commande mesure les deux langues sans puis avec la correction et écrit le rapport`(@TempDir root: Path) {
            prepare(root)

            val (code, out, err) = cli(*args(root))

            assertThat(err).isEmpty()
            assertThat(code).isEqualTo(AnalyzeNc4Cli.EXIT_OK)
            val report = Files.readString(root.resolve("out/nc4.md"))
            assertThat(out).contains(report, "NC4 ", "Résultats écrits dans")
            // 3 mots + 4 mots en français, 5 en anglais.
            assertThat(report).contains("| NORMAL | 0.00 | avant | 12 |", "| NORMAL | 0.00 | après | 12 |", "critère respecté")
        }

        @Test
        fun `le nombre de phrases passé en argument remplace celui de la configuration`(@TempDir root: Path) {
            prepare(root)
            Files.write(root.resolve("corpus/fr-test.txt"), listOf("Le chat dort bien.", "Le chat dort bien."))

            val (code, _, _) = cli(*args(root, "1"))

            assertThat(code).isEqualTo(AnalyzeNc4Cli.EXIT_OK)
            assertThat(Files.readString(root.resolve("out/nc4.md"))).contains("| avant | 9 |")
        }

        @Test
        fun `la graine passée en argument change le tirage des phrases`(@TempDir root: Path) {
            prepare(root)
            Files.write(root.resolve("corpus/fr-test.txt"), listOf("Je suis monsieur.", "Le chat."))

            val counts = (1..8).map { seed ->
                assertThat(cli(*args(root, "1", "0", seed.toString())).first).isEqualTo(AnalyzeNc4Cli.EXIT_OK)
                Files.readString(root.resolve("out/nc4.md")).substringAfter("| avant | ").substringBefore(" |")
            }

            // Une phrase par langue : deux ou trois mots en français selon la graine, cinq en anglais.
            assertThat(counts.distinct()).containsExactlyInAnyOrder("7", "8")
        }

        @Test
        fun `le rapport donne la graine et la règle mesurée`(@TempDir root: Path) {
            prepare(root)
            fun header(vararg more: String): String {
                assertThat(cli(*args(root, *more)).first).isEqualTo(AnalyzeNc4Cli.EXIT_OK)
                return Files.readString(root.resolve("out/nc4.md")).substringBefore("| disposition")
            }

            assertThat(header()).contains("Graine 104", "2 phrases et 1 de plus", "`extremeSoloThreshold = null`", "propose aussi")
            assertThat(header("1", "0", "7", "0.5")).contains("Graine 7", "1 phrases et 0 de plus", "`extremeSoloThreshold = 0.5`", "corrige aussi seul")
            assertThat(header("1", "0", "7", "accord")).contains("`extremeSoloThreshold = null`")
        }

        @Test
        fun `le nombre de phrases hors lexique passé en argument remplace celui de la configuration`(@TempDir root: Path) {
            prepare(root)
            Files.write(root.resolve("corpus/fr-test.txt"), listOf("Le zébu dort.", "Le zébu dort."))

            val counts = listOf("0", "1").map { unknown ->
                assertThat(cli(*args(root, "1", unknown)).first).isEqualTo(AnalyzeNc4Cli.EXIT_OK)
                Files.readString(root.resolve("out/nc4.md")).substringAfter("| avant | ").substringBefore(" |")
            }

            // Trois mots français par phrase et cinq anglais : la phrase hors lexique s'ajoute avec « 1 ».
            assertThat(counts).containsExactly("8", "11")
        }

        @Test
        fun `l'échantillon ajoute les phrases à mot hors lexique après les phrases quelconques`() {
            val lines = listOf("Le chat.", "Le chien.", "La maison.", "Un zébu.", "Le zébu.")
            val config = small.copy(sentences = 1, unknownSentences = 5)

            val sample = sample(lines, config) { it != "zebu" }

            assertThat(sample.drop(1)).isNotEmpty().allSatisfy { assertThat(words(it)).contains("zebu") }
            assertThat(sample.map { it.language }).containsOnly("fr")
            assertThat(sample.count { "zebu" in words(it) }).isEqualTo(2)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `des arguments invalides affichent l'usage`(@TempDir root: Path) {
            val cases = listOf(
                emptyArray(), args(root).copyOf(2).map { it!! }.toTypedArray(), args(root, "0"), args(root, "x"),
                args(root, "1", "-1"), args(root, "1", "x"), args(root, "1", "1", "x"), args(root, "1", "1", "1", "x"),
                args(root, "1", "1", "1", "1.5"), args(root, "1", "1", "1", "-0.1"), args(root, "1", "1", "1", "accord", "1"),
            )

            for (arguments in cases) {
                val (code, _, err) = cli(*arguments)

                assertThat(code).`as`(arguments.joinToString()).isEqualTo(AnalyzeNc4Cli.EXIT_USAGE)
                assertThat(err).startsWith("Usage : analyzeExtremeCorrection")
            }
        }

        @Test
        fun `des lexiques absents sont signalés`(@TempDir root: Path) {
            val (code, _, err) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeNc4Cli.EXIT_FAILURE)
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

                assertThat(code).`as`(name).isEqualTo(AnalyzeNc4Cli.EXIT_FAILURE)
                assertThat(err).isNotBlank()
            }
        }

        @Test
        fun `un corpus sans mot à taper fait échouer la commande`(@TempDir root: Path) {
            prepare(root)
            Files.write(root.resolve("corpus/fr-test.txt"), listOf("12 34."))
            Files.write(root.resolve("corpus/en-test.txt"), listOf("56."))

            val (code, _, err) = cli(*args(root))

            assertThat(code).isEqualTo(AnalyzeNc4Cli.EXIT_FAILURE)
            assertThat(err).contains("Aucune phrase à taper.")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un mot qui n'est pas fait de lettres simples est écrit d'office`() {
            val sample = sample(listOf("J'ai des chats."), small)

            assertThat(sample.single().words.filterNot { it.typed }.map { it.text }).containsExactly("J'")
            assertThat(words(sample.single())).containsExactly("ai", "des", "chats")
        }

        @Test
        fun `un mot écrit d'office ne fait pas d'une phrase une phrase hors lexique`() {
            val lines = listOf("J'ai des chats.", "J'ai des chats.", "J'ai des chats.")

            val sample = sample(lines, small.copy(sentences = 1, unknownSentences = 5)) { it != "J'" }

            assertThat(sample).hasSize(1)
        }

        @Test
        fun `l'échantillon s'arrête aux nombres demandés`() {
            val lines = listOf("Le chat.", "La maison.", "Le jardin.")

            assertThat(sample(lines, small.copy(sentences = 1, unknownSentences = 0))).hasSize(1)
            assertThat(sample(lines, small.copy(sentences = 2, unknownSentences = 0))).hasSize(2)
            assertThat(sample(lines, small.copy(sentences = 1, unknownSentences = 1)) { false }).hasSize(2)
            assertThat(sample(lines, small.copy(sentences = 9, unknownSentences = 9))).hasSize(3)
        }

        @Test
        fun `les seuils 0 et 1 sont acceptés`(@TempDir root: Path) {
            prepare(root)

            for (threshold in listOf("0", "1")) {
                assertThat(cli(*args(root, "1", "0", "1", threshold)).first).isEqualTo(AnalyzeNc4Cli.EXIT_OK)
            }
        }

        @Test
        fun `un argument de phrases hors lexique à zéro est accepté`(@TempDir root: Path) {
            prepare(root)

            val (code, _, _) = cli(*args(root, "1", "0"))

            assertThat(code).isEqualTo(AnalyzeNc4Cli.EXIT_OK)
        }

        @Test
        fun `un fichier de sortie sans dossier parent est accepté tel quel`(@TempDir root: Path) {
            prepare(root)
            val output = root.resolve("nc4.md")

            val (code, _, _) = cli(root.resolve("corpus").toString(), root.resolve("lexicons").toString(), output.toString())

            assertThat(code).isEqualTo(AnalyzeNc4Cli.EXIT_OK)
            assertThat(output).exists()
        }
    }
}
