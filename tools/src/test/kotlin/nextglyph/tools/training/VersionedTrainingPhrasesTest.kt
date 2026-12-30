package nextglyph.tools.training

import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Relit les quatre fichiers versionnés `ime/src/main/assets/training/<langue>.tsv` : format,
 * unicité des identifiants et respect des filtres structurels (la liste de mots n'est pas
 * disponible en test unitaire, l'appartenance des mots est vérifiée par l'outil à la construction).
 */
class VersionedTrainingPhrasesTest {

    private val trainingDir: Path = repoRoot().resolve("ime/src/main/assets/training")

    @Nested
    inner class HappyPath {

        @Test
        fun `les quatre langues ont chacune 200 phrases au format identifiant TAB phrase`() {
            for (language in listOf(Language.FR, Language.EN, Language.ES, Language.NL)) {
                val lines = lines(language)

                assertThat(lines).hasSize(PhraseRules.PHRASES_PER_LANGUAGE)
                for (line in lines) {
                    assertThat(line).matches("\\d+\\t.+\\S")
                    val id = line.substringBefore('\t').toLong()
                    assertThat(id).isPositive()
                    val text = line.substringAfter('\t')
                    assertThat(text).doesNotContain("\t")
                    assertThat(text).doesNotContain("\n")
                }
            }
        }

        @Test
        fun `chaque phrase satisfait les filtres structurels`() {
            for (language in listOf(Language.FR, Language.EN, Language.ES, Language.NL)) {
                for (line in lines(language)) {
                    val verdict = PhraseRules.structuralVerdict(line.substringAfter('\t'), language)
                    assertThat(verdict)
                        .`as`("phrase %s", line.substringBefore('\t'))
                        .isEqualTo(PhraseRules.Verdict.Accepted)
                }
            }
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `les identifiants sont uniques dans chaque fichier`() {
            for (language in listOf(Language.FR, Language.EN, Language.ES, Language.NL)) {
                val ids = lines(language).map { it.substringBefore('\t').toLong() }

                assertThat(ids).doesNotHaveDuplicates()
                assertThat(ids.size).isEqualTo(ids.toSet().size)
            }
        }

        @Test
        fun `aucune phrase exclue à la main n'est présente`() {
            for (language in listOf(Language.FR, Language.EN, Language.ES, Language.NL)) {
                val excluded = ExcludedSentences.ids(language)
                val ids = lines(language).map { it.substringBefore('\t').toLong() }

                for (id in ids) assertThat(excluded).`as`("identifiant %s", id).doesNotContain(id)
            }
        }

        @Test
        fun `le dossier ne contient que les quatre langues attendues`() {
            val names = Files.list(trainingDir).use { stream -> stream.map(Path::getFileName).map { it.toString() }.sorted().toList() }

            assertThat(names).containsExactly("en.tsv", "es.tsv", "fr.tsv", "nl.tsv")
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `les bornes de longueur et de mots sont respectées partout`() {
            for (language in listOf(Language.FR, Language.EN, Language.ES, Language.NL)) {
                for (text in lines(language).map { it.substringAfter('\t') }) {
                    assertThat(text.length).isBetween(PhraseRules.MIN_CHARS, PhraseRules.MAX_CHARS)
                    assertThat(text.last()).isIn('.', '!', '?')
                }
            }
        }

        @Test
        fun `les fichiers sont en UTF-8 strict avec fins de ligne LF uniquement`() {
            for (language in listOf(Language.FR, Language.EN, Language.ES, Language.NL)) {
                val bytes = Files.readAllBytes(trainingDir.resolve("${language.code}.tsv"))

                assertThat(bytes).isNotEmpty()
                assertThat(bytes.last()).isEqualTo('\n'.code.toByte())
                // UTF-8 strict : tout octet mal formé lève une exception.
                val text = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                assertThat(text).doesNotContain("\r")
            }
        }
    }

    private fun lines(language: Language): List<String> {
        val file = trainingDir.resolve("${language.code}.tsv")
        assertThat(file).`as`("fichier versionné %s", file).exists()
        return Files.readAllLines(file, Charsets.UTF_8)
    }

    private fun repoRoot(): Path =
        generateSequence(Paths.get("").toAbsolutePath()) { it.parent }
            .firstOrNull { Files.exists(it.resolve("settings.gradle.kts")) }
            ?: throw AssertionError("Racine du dépôt introuvable depuis ${Paths.get("").toAbsolutePath()}")
}
