package nextglyph.tools.analysis.glide

import nextglyph.tools.analysis.AnalysisException
import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class GlideAnalysisTest {

    @TempDir
    lateinit var root: Path

    private val log = ArrayList<String>()

    private fun analysis(): GlideAnalysis {
        val (data, lexicons) = GlideFixtures.corpus(root)
        return GlideAnalysis(data, lexicons, GlideFixtures.config()) { log += it }
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `évalue chaque groupe de test sur ses seules saisies`() {
            val text = analysis().run()

            val groups = text.split("\n## ").drop(1)
            assertThat(groups).hasSize(3)
            assertThat(groups[0]).startsWith("Test swipe-1, QWERTY anglais").contains("Saisies : 1, évaluées : 1", "| toutes | 1 | avec | 100.00 [")
            assertThat(groups[1]).startsWith("swipe5, AZERTY français").contains("Saisies : 2, évaluées : 2", "| toutes | 2 | avec | 50.00 [", "| plausibles | 1 | avec | 100.00 [")
            assertThat(groups[1]).contains("(2 traces, avec contexte) : top-1 50.00 %, avec un élagage beaucoup plus large 50.00 %.")
            assertThat(groups[2]).startsWith("swipe5, QWERTY français").contains("Saisies : 1, évaluées : 1")
            assertThat(text).contains("### Confusions fréquentes, swipe5, AZERTY français")
            assertThat(text).doesNotContain("### Confusions fréquentes, Test swipe-1")
            assertThat(log).contains("Lecture de test.jsonl", "Lecture de swipe5.jsonl", "swipe5, AZERTY français : 2 traces")
        }

        @Test
        fun `la grille ne lit que le jeu de développement`() {
            val analysis = analysis()
            Files.delete(root.resolve("data/test.jsonl"))

            val text = analysis.tune(listOf(0.0, 0.7), listOf(1.0, 2.0), listOf(0.6), listOf(0.5, 0.8))

            assertThat(text).contains("développement", "2 traces", "| 0.00 | 1.00 | 0.60 | 0.50 | 100.00 | 100.00 |", "| 0.70 | 2.00 | 0.60 | 0.80 | 100.00 | 100.00 |")
            assertThat(text.lines().filter { it.startsWith("| 0.") }).hasSize(8)
        }

        @Test
        fun `la grille par défaut croise toutes les valeurs`() {
            val rows = analysis().tune().lines().filter { it.startsWith("| ") && it[2].isDigit() }

            assertThat(rows).hasSize(4 * 3 * 3 * 3)
            assertThat(rows.first()).startsWith("| 0.00 | 1.50 | 0.30 | 0.40 |")
            assertThat(rows.last()).startsWith("| 0.70 | 3.00 | 0.60 | 0.60 |")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `signale un lexique absent`() {
            val analysis = analysis()
            Files.delete(root.resolve("lexicons/en.nglx"))

            assertThatThrownBy { analysis.run() }.isInstanceOf(AnalysisException::class.java).hasMessageContaining("en.nglx")
        }

        @Test
        fun `refuse un échantillon vide`() {
            assertThatThrownBy { GlideAnalysis.spread(listOf(1), 0) }.hasMessageContaining("échantillon")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `l'échantillon régulier garde tout ou s'étale sur la liste`() {
            assertThat(GlideAnalysis.spread(listOf(1, 2, 3), 3)).containsExactly(1, 2, 3)
            assertThat(GlideAnalysis.spread((0 until 10).toList(), 4)).containsExactly(0, 2, 5, 7)
        }

        @Test
        fun `un groupe sans saisie donne une grille à zéro`() {
            val analysis = analysis()
            val empty = GlideSource("vide", "swipe5.jsonl", Language.EN, "azerty")

            val text = analysis.tune(listOf(0.5), listOf(2.0), listOf(0.6), listOf(0.5), empty)

            assertThat(text).contains("0 traces", "| 0.50 | 2.00 | 0.60 | 0.50 | 0.00 | 0.00 |")
        }
    }
}
