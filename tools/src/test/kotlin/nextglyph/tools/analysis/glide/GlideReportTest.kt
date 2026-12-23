package nextglyph.tools.analysis.glide

import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GlideReportTest {

    private val report = GlideReport(GlideFixtures.config().copy(keyWeight = 2.0, keyBonus = 0.3, spatialScale = 0.6, priorWeight = 0.5))

    private fun outcome(target: String, rank: Int, contextRank: Int, plausible: Boolean = true, session: String = "a", exhausted: Boolean = false) =
        GlideOutcome(GlideSample(session, target, null, emptyList(), plausible), rank, contextRank, "autre", exhausted)

    private fun outcomes(top1: Int, top3: Int, total: Int) =
        List(total) { val rank = if (it < top1) 1 else if (it < top3) 3 else 0; outcome("mot", rank, rank) }

    private fun result(outcomes: List<GlideOutcome>, unknown: Int = 0): GlideGroupResult {
        val group = GlideGroup("Groupe témoin", Language.FR)
        for (o in outcomes) group.samples += o.sample
        if (unknown > 0) group.excluded[Exclusion.OUT_OF_LEXICON] = unknown
        return GlideGroupResult(group, outcomes, Latency(1.234, 5.0, 7), 3, 0.5, 0.75)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `rend les tableaux d'un groupe`() {
            val outcomes = List(8) { outcome("mot", 0, 1) } +
                outcome("l'amie", 0, 3, session = "b") +
                outcome("ordinateur", 0, 0, plausible = false, exhausted = true) +
                outcome("table", 2, 2, session = "b")
            val many = outcomes + List(2) { outcome("mot", 1, 1) }

            val text = report.render(listOf(result(many, unknown = 7)))

            assertThat(text).contains(
                "## Groupe témoin",
                "Saisies : 20, évaluées : 13, hors lexique : 35.00 %.",
                "- écartées, hors lexique : 7",
                "- écartées, deux doigts : 0",
                "| toutes | 13 | avec | 76.92 [",
                "| toutes | 13 | sans | 15.38 [",
                "| plausibles | 12 | avec | 83.33 [",
                "En comptant les mots hors lexique comme des échecs : top-1 50.00 %, top-3 60.00 %.",
                "| 2–3 lettres | 10 | 100.00 | 100.00 |",
                "| 4–6 lettres | 2 | 0.00 | 100.00 |",
                "| 7 lettres et plus | 1 | 0.00 | 0.00 |",
                "| mots à apostrophe | 1 | 0.00 | 100.00 |",
                "Top-1 par session (1 sessions d'au moins 10 traces), min / p10 / médiane / p90 / max : 90.91 / 90.91 / 90.91 / 90.91 / 90.91 %.",
                "médiane 1.23 ms, p95 5.00 ms.",
                "Budget épuisé : 1 traces.",
                "(3 traces, avec contexte) : top-1 50.00 %, avec un élagage beaucoup plus large 75.00 %.",
                "keyWeight 2.00, keyBonus 0.30, spatialScale 0.60, priorWeight 0.50",
            )
        }

        @Test
        fun `le critère exige top-1 et top-3`() {
            assertThat(report.criterion(outcomes(85, 94, 100))).isEqualTo("atteint")
            assertThat(report.criterion(outcomes(84, 94, 100))).isEqualTo("non atteint")
            assertThat(report.criterion(outcomes(85, 93, 100))).isEqualTo("non atteint")
        }

        @Test
        fun `liste les confusions fréquentes`() {
            val text = report.confusions("FR", List(3) { outcome("mot", 0, 0) })

            assertThat(text).contains("### Confusions fréquentes, FR", "| mot → autre | 3 |")
        }

        @Test
        fun `seuls les rangs un à trois comptent dans chaque tableau`() {
            val words = listOf("az" to 1, "abz" to 3, "abcz" to 0, "abcdez" to 2, "abcdefz" to 3, "a'z" to 4)
            val outcomes = words.map { (word, rank) -> outcome(word, rank, rank) }

            val text = report.render(listOf(result(outcomes, unknown = 2)))

            assertThat(text).contains(
                "| toutes | 6 | sans | 16.67 [16.67 ; 16.67] | 66.67 [66.67 ; 66.67] |",
                "| toutes | 6 | avec | 16.67 [16.67 ; 16.67] | 66.67 [66.67 ; 66.67] |",
                "En comptant les mots hors lexique comme des échecs : top-1 12.50 %, top-3 50.00 %.",
                "| 2–3 lettres | 3 | 33.33 | 66.67 |",
                "| 4–6 lettres | 2 | 0.00 | 50.00 |",
                "| 7 lettres et plus | 1 | 0.00 | 100.00 |",
                "| mots à apostrophe | 1 | 0.00 | 0.00 |",
            )
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un échantillon de plusieurs tirages nul est refusé par la configuration`() {
            assertThatThrownBy { GlideReport(GlideConfig(replicates = 0)) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un groupe vide est rendu sans valeur`() {
            val text = report.render(listOf(result(emptyList())))

            assertThat(text).contains("| toutes | 0 | sans | — | — |", "| 2–3 lettres | 0 | — | — |", "**sans objet**")
            assertThat(text).doesNotContain("comme des échecs", "Top-1 par session")
        }

        @Test
        fun `sans paire fréquente le tableau est remplacé par une phrase`() {
            val text = report.confusions("FR", List(2) { outcome("mot", 0, 0) })

            assertThat(text).contains("Aucune paire vue au moins 3 fois.").doesNotContain("|---|")
        }
    }
}
