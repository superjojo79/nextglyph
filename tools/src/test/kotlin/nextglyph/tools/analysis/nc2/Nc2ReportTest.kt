package nextglyph.tools.analysis.nc2

import nextglyph.tools.analysis.noisy.ExtremeBlockCounters
import nextglyph.tools.analysis.noisy.MethodTally
import nextglyph.tools.analysis.noisy.NoisyExperiment
import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class Nc2ReportTest {
    private val config = Nc2Config(thresholds = listOf(0.9), buckets = listOf(10), users = 1, trainingWords = emptyList(), threads = 1)

    private fun tally(rank: Int, outcome: Int): MethodTally = MethodTally(1).also { it.add(rank, intArrayOf(outcome)) }

    private fun experiment(language: Language = Language.FR, sigma: Double = 0.25) = NoisyExperiment(language, sigma)

    private fun render(vararg results: NoisyExperiment) = Nc2Report(config).render(results.toList())

    @Nested
    inner class HappyPath {
        @Test
        fun `un tableau par groupe, une ligne par utilisateur et méthode`() {
            val r = experiment()
            r.oovNatsPerLetter = 1.5
            r.tallies["u — m"] = linkedMapOf("groupe" to tally(0, MethodTally.FIXED))

            val report = render(r)

            assertThat(report).contains("## fr, σ = 0.25", "Échelle des mots hors lexique : 1,50 nats par lettre.", "### groupe")
            assertThat(report).contains("| u — m | 1 | 100,0 % | 100,0 % | 100,0 % / 0,00 % |")
        }

        @Test
        fun `le tableau du mode extrême coupe la clé en décalages, modèle et tranche`() {
            val r = experiment()
            val c = ExtremeBlockCounters()
            c.letter(true)
            c.letter(false)
            c.word(blocked = false, wrongText = true, hadError = true)
            r.extreme["décalages ×1.0 | modèle X | 0–10 mots"] = c

            val report = render(r)

            assertThat(report).contains("| décalages ×1.0 | modèle X | 0–10 mots | 1 | 50,00 % | 0,00 % | 100,00 % |")
        }

        @Test
        fun `les compléments et les compteurs libres sont recopiés`() {
            val r = experiment()
            r.count("compteur : 3")
            r.tallies["m"] = linkedMapOf("g" to MethodTally(1).also { it.add(-1, intArrayOf(MethodTally.COMPLETION)) })

            val report = render(r)

            assertThat(report).contains("compteur : 3 : 1.").contains("(+ 100,00 % complétions)")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans résultat le rapport ne contient que l'en-tête`() {
            val report = render()

            assertThat(report).startsWith("# Résultats bruts de `:tools:analyzeNc2` (NC2)")
            assertThat(report).doesNotContain("## ")
        }

        @Test
        fun `sans mode extrême la section n'est pas écrite`() {
            assertThat(render(experiment())).doesNotContain("Mode extrême")
        }

        @Test
        fun `un groupe sans mot affiche un tiret`() {
            val r = experiment()
            r.tallies["m"] = linkedMapOf("g" to MethodTally(1))

            assertThat(render(r)).contains("| m | 0 | - | - | - / - |")
        }

        @Test
        fun `une clé extrême sans séparateur est tolérée`() {
            val r = experiment()
            r.extreme["seul"] = ExtremeBlockCounters()

            assertThat(render(r)).contains("| seul |  |  | 0 |")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les langues et les σ sont triés`() {
            val report = render(experiment(Language.FR, 0.35), experiment(Language.EN, 0.25), experiment(Language.FR, 0.25))

            val order = Regex("## (en|fr), σ = ([0-9.]+)").findAll(report).map { it.groupValues[1] + it.groupValues[2] }.toList()
            assertThat(order).containsExactly("en0.25", "fr0.25", "fr0.35")
        }

        @Test
        fun `les groupes de toutes les fautes passent avant les autres et le hors lexique après`() {
            val r = experiment()
            r.tallies["m"] = linkedMapOf(
                StructureExperiment.CLEAN_UNKNOWN to tally(0, MethodTally.NONE),
                "b autre" to tally(0, MethodTally.NONE),
                StructureExperiment.ALL_FAULTS to tally(0, MethodTally.NONE),
                "a autre" to tally(0, MethodTally.NONE),
            )

            val order = Regex("### (.*)").findAll(render(r)).map { it.groupValues[1] }.toList()

            assertThat(order).containsExactly(StructureExperiment.ALL_FAULTS, "a autre", "b autre", StructureExperiment.CLEAN_UNKNOWN)
        }

        @Test
        fun `la configuration est décrite sur une ligne`() {
            val report = render()

            assertThat(report.lines().single { it.startsWith("Configuration :") }).contains("graine 20261214", "tranches [10]", "utilisateurs 1")
        }
    }
}
