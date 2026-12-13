package nextglyph.tools.analysis.noisy

import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NoisyChannelReportTest {

    private val config = NoisyChannelConfig(thresholds = listOf(0.5, 0.9))
    private val report = NoisyChannelReport(config)

    private fun experiment(language: Language, sigma: Double): NoisyExperiment {
        val experiment = NoisyExperiment(language, sigma)
        val tally = MethodTally(2)
        tally.add(0, intArrayOf(MethodTally.FIXED, MethodTally.NONE))
        tally.add(1, intArrayOf(MethodTally.WRONG, MethodTally.COMPLETION))
        experiment.tallies["méthode"] = linkedMapOf("faute : 1 lettre fausse" to tally)
        experiment.count("mots")
        return experiment
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `les sections sont triées par langue puis par sigma`() {
            val text = report.render(
                listOf(experiment(Language.FR, 0.35), experiment(Language.EN, 0.35), experiment(Language.FR, 0.25), experiment(Language.EN, 0.25)),
            )

            val order = Regex("## (..), σ = ([0-9.]+)").findAll(text).map { it.groupValues[1] + it.groupValues[2] }.toList()
            assertThat(order).containsExactly("en0.25", "en0.35", "fr0.25", "fr0.35")
        }

        @Test
        fun `une ligne de méthode donne le rang et le résultat de chaque seuil`() {
            val text = report.render(listOf(experiment(Language.FR, 0.3)))

            assertThat(text).contains("| méthode | 2 | 50,0 % | 100,0 % | 50,0 % / 50,00 % | 0,0 % / 0,00 % (+ 50,00 % complétions) |")
        }

        @Test
        fun `les compteurs de l'expérience sont listés`() {
            assertThat(report.render(listOf(experiment(Language.FR, 0.3)))).contains("mots : 1.")
        }

        @Test
        fun `les groupes sont triés par nom puis mots hors lexique puis espaces`() {
            val e = experiment(Language.FR, 0.3)
            val tally = MethodTally(2)
            tally.add(0, intArrayOf(0, 0))
            e.tallies["méthode"]!!["espace oubliée, sans faute"] = tally
            e.tallies["méthode"]!!["hors lexique, tapé juste (ne pas toucher)"] = tally
            e.tallies["méthode"]!!["autre"] = tally

            val text = report.render(listOf(e))

            val titles = Regex("### (.*)").findAll(text).map { it.groupValues[1] }.toList()
            assertThat(titles).containsExactly("autre", "faute : 1 lettre fausse", "hors lexique, tapé juste (ne pas toucher)", "espace oubliée, sans faute")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans variante du mode extrême la section est omise`() {
            assertThat(report.render(listOf(experiment(Language.FR, 0.3)))).doesNotContain("Mode extrême")
        }

        @Test
        fun `sans résultat le rapport ne contient que son titre`() {
            val text = report.render(emptyList())

            assertThat(text).contains("# Résultats bruts").doesNotContain("##")
        }

        @Test
        fun `une méthode absente d'un groupe laisse ce groupe sans ligne pour elle`() {
            val e = experiment(Language.FR, 0.3)
            e.tallies["autre méthode"] = linkedMapOf("autre groupe" to MethodTally(2).also { it.add(0, intArrayOf(0, 0)) })

            val text = report.render(listOf(e))

            assertThat(text.lines().filter { it.startsWith("| autre méthode") }).hasSize(1)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un compteur sans mot affiche des tirets et pas un quotient indéfini`() {
            val e = NoisyExperiment(Language.FR, 0.3)
            e.extreme["vide"] = ExtremeBlockCounters()

            val text = report.render(listOf(e))

            assertThat(text).contains("| vide | 0 | - | - (de 0) | - | - | 0,00 |").doesNotContain("NaN")
        }

        @Test
        fun `la section du mode extrême donne les pourcentages de chaque variante`() {
            val e = NoisyExperiment(Language.FR, 0.3)
            val counters = ExtremeBlockCounters()
            counters.word(blocked = true, wrongText = false, hadError = true)
            counters.word(blocked = false, wrongText = true, hadError = false)
            counters.letter(false)
            counters.letter(true)
            counters.active(4)
            e.extreme["spec"] = counters

            val text = report.render(listOf(e))

            assertThat(text).contains("| spec | 2 | 50,00 % | 100,0 % (de 1) | 50,00 % | 50,00 % | 4,00 |")
        }
    }
}
