package nextglyph.tools.training

import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.WordFilter
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class BuildTrainingPhrasesCliTest {

    @TempDir
    lateinit var temp: Path

    private lateinit var dataDir: Path
    private lateinit var wordlistsDir: Path
    private lateinit var outputDir: Path
    private lateinit var manifest: Path

    /** Vocabulaire neutre par langue : assez de combinaisons pour 200 phrases distinctes. */
    private val vocabulary = mapOf(
        Language.FR to listOf(
            "le", "chat", "dort", "dans", "un", "grand", "jardin", "et", "petit", "chien",
            "court", "vite", "ceci", "est", "une", "phrase", "de", "test", "belle", "voiture",
        ),
        Language.EN to listOf(
            "the", "cat", "runs", "in", "a", "big", "garden", "and", "small", "dog",
            "this", "is", "an", "easy", "test", "with", "words", "very", "nice", "house",
        ),
        Language.ES to listOf(
            "el", "gato", "corre", "en", "un", "gran", "jardin", "y", "pequeño", "perro",
            "esto", "es", "una", "frase", "de", "prueba", "con", "palabras", "muy", "bonita",
        ),
        Language.NL to listOf(
            "de", "kat", "rent", "in", "een", "grote", "tuin", "en", "kleine", "hond",
            "dit", "is", "een", "mooie", "zin", "met", "woorden", "heel", "leuke", "huis",
        ),
    )

    @BeforeEach
    fun setUp() {
        dataDir = Files.createDirectories(temp.resolve("data"))
        wordlistsDir = Files.createDirectories(temp.resolve("wordlists"))
        outputDir = temp.resolve("output")
        for (language in listOf(Language.FR, Language.EN, Language.ES, Language.NL)) {
            val fileName = "${language.code}-sentences.tsv.bz2"
            writeBzip2(dataDir.resolve(fileName), validSentences(language, PhraseRules.PHRASES_PER_LANGUAGE + 40), language)
            writeWordList(wordlistsDir.resolve("${language.code}.tsv"), vocabulary.getValue(language))
        }
        manifest = temp.resolve("sources.json")
        writeManifest(Language.FR, Language.EN, Language.ES, Language.NL)
    }

    /** Écrit le manifeste des sources Tatoeba des langues données. */
    private fun writeManifest(vararg languages: Language) {
        val sources = StringBuilder()
        for (language in languages) {
            val fileName = "${language.code}-sentences.tsv.bz2"
            if (sources.isNotEmpty()) sources.append(",")
            sources.append(
                "{\"id\":\"tatoeba-${language.tatoebaCode}-sentences\",\"language\":\"${language.code}\",\"need\":\"c\"," +
                    "\"url\":\"https://exemple/${language.code}/${fileName}\",\"sha256\":\"${"0".repeat(64)}\"," +
                    "\"size\":1,\"license\":\"CC BY 2.0 FR\"}",
            )
        }
        Files.writeString(manifest, "{\"sources\":[$sources]}", Charsets.UTF_8)
    }

    @Nested
    inner class HappyPath {

        @Test
        fun `quatre fichiers de 200 phrases sont écrits, au format attendu`() {
            val out = log()

            val code = BuildTrainingPhrasesCli.run(args(), out.stream, err().stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_OK)
            for (language in listOf(Language.FR, Language.EN, Language.ES, Language.NL)) {
                val file = outputDir.resolve("${language.code}.tsv")
                assertThat(file).exists()
                val lines = Files.readAllLines(file, Charsets.UTF_8)
                assertThat(lines).hasSize(PhraseRules.PHRASES_PER_LANGUAGE)
                for (line in lines) {
                    assertThat(line).matches("\\d+\\t.+")
                    assertThat(line.substringAfter('\t')).endsWith(".")
                }
                assertThat(lines.map { it.substringBefore('\t').toLong() }).doesNotHaveDuplicates()
            }
        }

        @Test
        fun `le rapport de couverture est imprimé`() {
            val out = log()

            BuildTrainingPhrasesCli.run(args(), out.stream, err().stream)

            val text = out.text()
            assertThat(text).contains("Couverture des lettres a-z (sur 26)")
            assertThat(text).contains("Paires de lettres voisines couvertes")
            assertThat(text).contains("| fr | azerty |")
            assertThat(text).contains("| nl | alphabetique |")
        }

        @Test
        fun `deux exécutions donnent des fichiers identiques octet pour octet`() {
            BuildTrainingPhrasesCli.run(args(), log().stream, err().stream)
            val first = readOutputs()
            BuildTrainingPhrasesCli.run(args(), log().stream, err().stream)
            val second = readOutputs()

            assertThat(second.keys).isEqualTo(first.keys)
            for (key in first.keys) {
                assertThat(String(second.getValue(key), Charsets.UTF_8))
                    .isEqualTo(String(first.getValue(key), Charsets.UTF_8))
            }
        }

        @Test
        fun `le rapport donne la couverture par langue, grille et palier`() {
            val out = log()

            BuildTrainingPhrasesCli.run(args(), out.stream, err().stream)

            val text = out.text()
            assertThat(text).contains("Couverture des lettres a-z (sur 26) :")
            assertThat(text).contains("Paires de lettres voisines couvertes (sur le total de la grille) :")
            // Deux lignes vides séparent les deux tableaux du reste de la sortie,
            // plus l'élément vide final dû au dernier retour à la ligne.
            assertThat(text.split(Regex("\r?\n")).count { it.isEmpty() }).isEqualTo(3)
            assertThat(text).contains("| langue | 10 phrases | 50 phrases | 200 phrases |")
            assertThat(text).contains("|---| --- | --- | --- |")
            assertThat(text).contains("| langue | grille | 10 phrases | 50 phrases | 200 phrases |")
            assertThat(text).contains("|---|---| --- | --- | --- |")
            for (code in listOf("fr", "en", "es", "nl")) {
                assertThat(text).containsPattern("\\| $code \\| \\d+/26 \\| \\d+/26 \\| \\d+/26 \\|")
                assertThat(text).containsPattern("\\| $code \\| azerty \\| \\d+/\\d+ \\| \\d+/\\d+ \\| \\d+/\\d+ \\|")
                assertThat(text).containsPattern("\\| $code \\| alphabetique \\| \\d+/\\d+ \\| \\d+/\\d+ \\| \\d+/\\d+ \\|")
            }
        }

        @Test
        fun `la progression par langue est tracée sur la sortie`() {
            val out = log()

            BuildTrainingPhrasesCli.run(args(), out.stream, err().stream)

            val text = out.text()
            assertThat(text).contains("Langue fr : lecture de")
            assertThat(text).contains("Langue nl : lecture de")
            assertThat(text).contains("200 phrases écrites (bassin : 240)")
            assertThat(text).contains("240 distinctes, 0 exclues à la main, 240 candidates")
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `mauvais nombre d'arguments`() {
            val err = err()

            val code = BuildTrainingPhrasesCli.run(arrayOf("a", "b"), log().stream, err.stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_USAGE)
            assertThat(err.text()).contains("Usage")
        }

        @Test
        fun `manifeste introuvable`() {
            val err = err()

            val code = BuildTrainingPhrasesCli.run(arrayOf(temp.resolve("absent.json").toString(), "a", "b", "c"), log().stream, err.stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_FAILURE)
            assertThat(err.text()).contains("Manifeste introuvable")
        }

        @Test
        fun `source tatoeba absente du manifeste`() {
            writeManifest(Language.FR, Language.EN, Language.ES)
            val err = err()

            val code = BuildTrainingPhrasesCli.run(args(), log().stream, err.stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_FAILURE)
            assertThat(err.text()).contains("absente du manifeste")
        }

        @Test
        fun `manifeste invalide`() {
            Files.writeString(manifest, "{ pas du json", Charsets.UTF_8)
            val err = err()

            val code = BuildTrainingPhrasesCli.run(args(), log().stream, err.stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_FAILURE)
            assertThat(err.text()).contains("Manifeste invalide")
        }

        @Test
        fun `liste de mots absente`() {
            Files.delete(wordlistsDir.resolve("fr.tsv"))
            val err = err()

            val code = BuildTrainingPhrasesCli.run(args(), log().stream, err.stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_FAILURE)
            assertThat(err.text()).contains("Liste de mots absente")
        }

        @Test
        fun `corpus absent`() {
            Files.delete(dataDir.resolve("en-sentences.tsv.bz2"))
            val err = err()

            val code = BuildTrainingPhrasesCli.run(args(), log().stream, err.stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_FAILURE)
            assertThat(err.text()).contains("Fichier absent")
        }

        @Test
        fun `bassin trop petit pour 200 phrases`() {
            writeBzip2(dataDir.resolve("nl-sentences.tsv.bz2"), validSentences(Language.NL, 50), Language.NL)
            val err = err()

            val code = BuildTrainingPhrasesCli.run(args(), log().stream, err.stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_FAILURE)
            assertThat(err.text()).contains("requises")
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `exactement 200 phrases candidates suffisent`() {
            writeBzip2(dataDir.resolve("es-sentences.tsv.bz2"), validSentences(Language.ES, PhraseRules.PHRASES_PER_LANGUAGE), Language.ES)

            val code = BuildTrainingPhrasesCli.run(args(), log().stream, err().stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_OK)
            assertThat(Files.readAllLines(outputDir.resolve("es.tsv"), Charsets.UTF_8))
                .hasSize(PhraseRules.PHRASES_PER_LANGUAGE)
        }

        @Test
        fun `les phrases dupliquées ne comptent qu'une fois`() {
            val valid = validSentences(Language.FR, PhraseRules.PHRASES_PER_LANGUAGE)
            writeBzip2(dataDir.resolve("fr-sentences.tsv.bz2"), valid + valid.asReversed(), Language.FR)

            val code = BuildTrainingPhrasesCli.run(args(), log().stream, err().stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_OK)
            val lines = Files.readAllLines(outputDir.resolve("fr.tsv"), Charsets.UTF_8)
            assertThat(lines).hasSize(PhraseRules.PHRASES_PER_LANGUAGE)
            assertThat(lines.map { it.substringAfter('\t') }).doesNotHaveDuplicates()
        }

        @Test
        fun `une ligne de corpus mal formée est ignorée sans échouer`() {
            val withJunk = validSentences(Language.FR, PhraseRules.PHRASES_PER_LANGUAGE) +
                listOf("pas-des-colonnes", "\tspa\ttexte sans identifiant")
            writeBzip2(dataDir.resolve("fr-sentences.tsv.bz2"), withJunk, Language.FR)

            val code = BuildTrainingPhrasesCli.run(args(), log().stream, err().stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_OK)
        }

        @Test
        fun `une phrase exclue à la main n'entre jamais dans la sélection`() {
            val valid = validSentences(Language.FR, PhraseRules.PHRASES_PER_LANGUAGE + 40)
            val withExcluded = valid.dropLast(1).mapIndexed { index, text -> (index + 1L) to text } +
                listOf(3701L to valid.last())
            writeBzip2WithIds(dataDir.resolve("fr-sentences.tsv.bz2"), withExcluded, Language.FR)
            val out = log()

            val code = BuildTrainingPhrasesCli.run(args(), out.stream, err().stream)

            assertThat(code).isEqualTo(BuildTrainingPhrasesCli.EXIT_OK)
            assertThat(out.text()).contains("1 exclues à la main")
            val ids = Files.readAllLines(outputDir.resolve("fr.tsv"), Charsets.UTF_8)
                .map { it.substringBefore('\t').toLong() }
            assertThat(ids).hasSize(PhraseRules.PHRASES_PER_LANGUAGE)
            assertThat(ids).doesNotContain(3701L)
        }

        @Test
        fun `loadPool dédoublonne, écarte les exclues et compte les rejets`() {
            val indexes = TrainingGrids.all().map { PairIndex.of(it) }
            val sentences = listOf(
                1L to "le chat dort dans un grand jardin.",
                2L to "le chat dort dans un grand jardin.",
                3L to "la guerre dort, le chat court vite.",
                4L to "le petit chien dort dans le grand jardin.",
                3590L to "le chat dort ici, vite et bien.",
            )
            val file = dataDir.resolve("mini.tsv.bz2")
            writeBzip2WithIds(file, sentences, Language.FR)
            val out = log()

            val pool = BuildTrainingPhrasesCli.loadPool(file, Language.FR, wordKeys(Language.FR), indexes, out.stream)

            assertThat(pool.map { it.id }).containsExactly(1L, 4L)
            val text = out.text()
            assertThat(text).contains("5 phrases lues, 4 distinctes, 1 exclues à la main, 2 candidates")
            assertThat(text).contains("mot interdit : sujet sensible : 1")
        }

        @Test
        fun `readWordKeys ignore les lignes vides et les mots refusés`() {
            Files.write(wordlistsDir.resolve("fr.tsv"), listOf("le\t5", "", "chat\t3", "12\t1"), Charsets.UTF_8)

            val keys = BuildTrainingPhrasesCli.readWordKeys(wordlistsDir.resolve("fr.tsv"))

            assertThat(keys).containsExactlyInAnyOrder("le", "chat")
        }

        @Test
        fun `readWordKeys refuse une liste sans mot acceptable`() {
            Files.write(wordlistsDir.resolve("fr.tsv"), listOf("", "12\t1"), Charsets.UTF_8)

            assertThatThrownBy { BuildTrainingPhrasesCli.readWordKeys(wordlistsDir.resolve("fr.tsv")) }
                .isInstanceOf(TrainingPhrasesException::class.java)
                .hasMessageContaining("Liste de mots vide")
        }

        @Test
        fun `writeTsv crée les dossiers parents et écrit des lignes LF`() {
            val indexes = TrainingGrids.all().map { PairIndex.of(it) }
            val path = outputDir.resolve("a").resolve("b").resolve("fr.tsv")

            BuildTrainingPhrasesCli.writeTsv(path, listOf(CandidatePhrase(7L, "le chat dort ici.", indexes)))

            assertThat(String(Files.readAllBytes(path), Charsets.UTF_8)).isEqualTo("7\tle chat dort ici.\n")
        }
    }

    // ------------------------------------------------------------------
    // Aides : corpus de test, listes de mots, fichiers bz2.
    // ------------------------------------------------------------------

    private fun args(): Array<String> = arrayOf(
        manifest.toString(),
        dataDir.toString(),
        wordlistsDir.toString(),
        outputDir.toString(),
    )

    /** 320 phrases brutes de six mots (trois mots variables, trois répétés) ; presque toutes valides. */
    private fun rawSentences(language: Language): List<String> {
        val words = vocabulary.getValue(language)
        val fixed = words.first()
        val target = PhraseRules.PHRASES_PER_LANGUAGE + 120
        val raw = ArrayList<String>()
        outer@ for (a in words) {
            for (b in words) {
                for (c in words) {
                    raw += "$a $b $c $fixed $fixed $fixed."
                    if (raw.size >= target) break@outer
                }
            }
        }
        return raw.distinct()
    }

    /** Les [count] premières phrases du vocabulaire qui satisfont toutes les règles. */
    private fun validSentences(language: Language, count: Int): List<String> {
        val keys = wordKeys(language)
        return rawSentences(language).filter { phrase ->
            PhraseRules.check(phrase, language, keys) is PhraseRules.Verdict.Accepted
        }.take(count)
    }

    private fun wordKeys(language: Language): Set<String> =
        vocabulary.getValue(language).mapNotNull { word ->
            (WordFilter.check(word) as? WordFilter.Verdict.Accepted)?.key
        }.toSet()

    private fun writeWordList(path: Path, words: List<String>) {
        Files.write(path, words.map { "$it\t1" }, Charsets.UTF_8)
    }

    private fun writeBzip2(path: Path, sentences: List<String>, language: Language) {
        writeBzip2WithIds(path, sentences.mapIndexed { index, text -> (index + 1L) to text }, language)
    }

    private fun writeBzip2WithIds(path: Path, sentences: List<Pair<Long, String>>, language: Language) {
        val bytes = ByteArrayOutputStream()
        BZip2CompressorOutputStream(bytes).use { stream ->
            for ((id, sentence) in sentences) {
                stream.write("$id\t${language.tatoebaCode}\t$sentence\n".toByteArray(Charsets.UTF_8))
            }
        }
        Files.write(path, bytes.toByteArray())
    }

    /** Sortie capturée : le flux à passer à l'outil, le texte à relire. */
    private class Log {
        val bytes = ByteArrayOutputStream()
        val stream: PrintStream = PrintStream(bytes, true, Charsets.UTF_8)
        fun text(): String = String(bytes.toByteArray(), Charsets.UTF_8)
    }

    private fun log(): Log = Log()

    private fun err(): Log = Log()

    private fun readOutputs(): Map<String, ByteArray> =
        listOf("fr", "en", "es", "nl").associateWith { Files.readAllBytes(outputDir.resolve("$it.tsv")) }
}
