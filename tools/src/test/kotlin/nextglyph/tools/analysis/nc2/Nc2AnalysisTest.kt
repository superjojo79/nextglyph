package nextglyph.tools.analysis.nc2

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.security.MessageDigest

class Nc2AnalysisTest {
    private val config = Nc2Fixtures.config()

    private fun run(c: Nc2Config = config, log: (String) -> Unit = {}): String = Nc2Analysis(c, log).run(Nc2Fixtures.inputs())

    @Nested
    inner class HappyPath {
        @Test
        fun `le rapport d'un corpus synthétique est reproductible à l'octet près`() {
            val report = run().lines().filterNot { it.startsWith("Configuration :") }.joinToString("\n")
            val digest = MessageDigest.getInstance("SHA-256").digest(report.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

            println("DIGEST $digest")
            assertThat(digest).isEqualTo(GOLDEN_DIGEST)
        }

        @Test
        fun `le rapport a une section par langue et par sigma avec les trois volets`() {
            val report = run()

            assertThat(report).contains("## en, σ = 0.45", "## fr, σ = 0.45")
            assertThat(report).contains("### toutes les fautes", "### hors lexique, tapé juste (ne pas toucher)")
            assertThat(report).contains("### Mode extrême : modèle spatial propre au mode")
            assertThat(report).contains("substitutions seules — NC1 substitutions d≤2", "+ fautes de structure — NC2 éditions d≤3")
            assertThat(report).contains("+ structure + décalage de visée — NC2 éditions d≤2, décalage connu")
        }

        @Test
        fun `chaque sorte de faute a son tableau`() {
            val report = run()

            for (kind in listOf("lettre sautée", "frappe en trop", "deux lettres inversées", "lettre voisine tapée")) assertThat(report).contains("### $kind")
        }

        @Test
        fun `l'avancement est signalé pour chaque volet de chaque langue`() {
            val lines = ArrayList<String>()

            run(log = { synchronized(lines) { lines += it } })

            assertThat(lines.count { it.startsWith("NC2 volet 1 ") }).isEqualTo(2)
            assertThat(lines.count { it.startsWith("NC2 volets 2-3 ") }).isEqualTo(2)
            assertThat(lines).allMatch { Regex("NC2 volets? [0-9-]+ (fr|en) σ=0.45 en [0-9]+ s").matches(it) }
        }

        @Test
        fun `la même graine donne le même rapport et une autre graine un autre`() {
            val a = run()

            assertThat(run()).isEqualTo(a)
            val other = Nc2Config(
                sentences = 150, unknownSentences = 150, sigmas = listOf(0.45), rates = StructureRates(0.1, 0.1, 0.08), offsetSdX = 0.15, offsetSdY = 0.08,
                thresholds = listOf(0.5, 0.9), beam = 100, offsetScales = listOf(1.0, 2.0), users = 2, streamWords = 120, buckets = listOf(30, 80),
                trainingWords = listOf(10), threads = 2, seed = 5L,
            )
            assertThat(run(other).lines().filterNot { it.startsWith("Configuration :") }).isNotEqualTo(a.lines().filterNot { it.startsWith("Configuration :") })
        }

        @Test
        fun `les compteurs de mots du volet 1 sont cohérents`() {
            val input = Nc2Fixtures.inputs()[1]
            val result = Nc2Analysis(config).experiment(input, 0.45)

            val words = result.counts.getValue("substitutions seules : mots")
            val faults = result.counts.getValue("substitutions seules : fautes corrigeables")
            assertThat(words).isGreaterThan(faults)
            assertThat(faults).isGreaterThan(0L)
            assertThat(result.oovNatsPerLetter).isBetween(0.5, 4.0)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `aucune langue est refusée`() {
            assertThatThrownBy { Nc2Analysis(config).run(emptyList()) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un seul fil, un seul utilisateur et un seul mot suffisent`() {
            val tiny = Nc2Config(
                sentences = 1, unknownSentences = 1, sigmas = listOf(0.3), thresholds = listOf(0.5), beam = 10, offsetScales = listOf(1.0), users = 1,
                streamWords = 1, buckets = emptyList(), trainingWords = emptyList(), threads = 1,
            )

            assertThat(run(tiny)).contains("## fr, σ = 0.3")
        }

        @Test
        fun `sans phrase hors lexique le tableau des mots intacts est absent`() {
            val none = Nc2Config(
                sentences = 100, unknownSentences = 0, sigmas = listOf(0.3), thresholds = listOf(0.5), beam = 50, offsetScales = listOf(1.0), users = 1,
                streamWords = 5, buckets = emptyList(), trainingWords = emptyList(), threads = 1,
            )

            assertThat(run(none)).doesNotContain("### hors lexique, tapé juste")
        }
    }

    private companion object {
        const val GOLDEN_DIGEST = "105ed5ad67e3ba0ceb1a75bcb8171c93e34aeeb1b3bd38134e3e4dccf8b40c91"
    }
}
