package nextglyph.ime

import nextglyph.engine.training.TrainingSentences
import nextglyph.engine.training.game.DictationWords
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.random.Random

/**
 * Phrases d'entraînement embarquées (issue #107) : un fichier par langue, lu en entier par [TrainingSentences].
 * Les tests unitaires Gradle s'exécutent dans le dossier du module : `src/main/assets` s'y résout.
 */
class TrainingAssetsTest {

    private val languages = listOf("fr", "en", "es", "nl")

    private fun file(language: String) = File("src/main/assets/training/$language.tsv")

    private fun content(language: String): String {
        assertThat(file(language)).describedAs("phrases « $language »").isFile()
        return file(language).readText()
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `chaque langue a ses phrases, assez pour une séance`() {
            for (language in languages) {
                assertThat(TrainingSentences.parse(content(language))).describedAs(language)
                    .hasSizeGreaterThanOrEqualTo(TrainingSentences.SESSION_SIZE)
            }
        }

        @Test
        fun `chaque langue fournit une séance complète de mots dictés`() {
            for (language in languages) {
                val sentences = TrainingSentences.parse(content(language))

                assertThat(DictationWords.draw(sentences, language, Random(1))).describedAs(language)
                    .hasSize(DictationWords.SESSION_SIZE)
            }
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `aucune ligne n'est écartée à la lecture`() {
            for (language in languages) {
                val content = content(language)
                val lines = content.lineSequence().count { it.isNotBlank() }

                assertThat(TrainingSentences.parse(content)).describedAs(language).hasSize(lines)
            }
        }

        @Test
        fun `les graphies indécises relevées dans le corpus français ne sont pas dictées`() {
            val sentences = TrainingSentences.parse(content("fr")).associateBy { it.id }
            // Numéros relevés à la main (DictationWords) : un changement du corpus doit faire relire la liste.
            val undecidable = mapOf(
                3459L to "trouvée",
                3177L to "réveillé",
                829656L to "cafté",
                3300L to "elle",
                12752851L to "explication",
            )
            for ((id, word) in undecidable) {
                val sentence = requireNotNull(sentences[id]) { "Phrase $id absente du corpus français." }

                assertThat(sentence.text).contains(word)
                assertThat(DictationWords.candidates(sentence, "fr").map { it.word }).doesNotContain(word)
            }
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `aucun identifiant n'est répété dans une langue`() {
            for (language in languages) {
                val ids = TrainingSentences.parse(content(language)).map { it.id }

                assertThat(ids).describedAs(language).doesNotHaveDuplicates()
            }
        }
    }
}
