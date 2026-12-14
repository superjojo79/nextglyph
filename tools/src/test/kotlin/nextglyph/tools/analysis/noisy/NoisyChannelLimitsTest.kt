package nextglyph.tools.analysis.noisy

import nextglyph.tools.analysis.KeyboardLayout
import nextglyph.tools.analysis.LanguageInput
import nextglyph.tools.analysis.SpaceInput
import nextglyph.tools.analysis.WordListLoader
import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Les plafonds de phrases et de mots de l'expérience, mesurés sur les compteurs exacts d'un corpus uniforme. */
class NoisyChannelLimitsTest {
    private val total = 300
    private val list = listOf("de\t100000000", "je\t100000", "monsieur\t10000", "suis\t5000")

    private fun experiment(config: NoisyChannelConfig, sentence: String = "Je zorglub monsieur."): NoisyExperiment {
        val input = SpaceInput(LanguageInput(Language.FR, WordListLoader.load(list.asSequence(), "fr"), KeyboardLayout.AZERTY, List(total) { sentence }), null)
        return NoisyChannelAnalysis(config).experiment(input, 0.3)
    }

    private fun config(sentences: Int, unknownSentences: Int, extremeWords: Int) = NoisyChannelConfig(
        sentences = sentences, unknownSentences = unknownSentences, extremeWords = extremeWords, sigmas = listOf(0.3), maxErrors = listOf(1),
        thresholds = listOf(0.5), extremeVariants = listOf(ExtremeVariant("spec", 0.0)), threads = 1,
    )

    private fun selected(wanted: Int) = (0 until total).count { NoisyChannelAnalysis.keepFor(it, total, wanted) }

    @Nested
    inner class HappyPath {
        @Test
        fun `les phrases de la première passe sont plafonnées au nombre demandé`() {
            val wanted = 100
            assertThat(selected(wanted)).isGreaterThan(wanted)

            val counts = experiment(config(wanted, 0, 1)).counts

            assertThat(counts["mots"]).isEqualTo(2L * wanted)
        }

        @Test
        fun `les phrases de la passe hors lexique sont plafonnées au nombre demandé`() {
            val wanted = 100
            assertThat(selected(wanted)).isGreaterThan(wanted)

            val counts = experiment(config(1, wanted, 1)).counts

            assertThat(counts["mots hors lexique tapés justes"]).isEqualTo(wanted.toLong())
        }

        @Test
        fun `les mots du mode extrême s'arrêtent à la fin de la phrase qui atteint le plafond`() {
            val result = experiment(config(total, 1, 6))

            assertThat(result.extreme.getValue("spec").words).isEqualTo(6L)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans phrase hors lexique à parcourir le compteur n'existe pas`() {
            assertThat(experiment(config(1, 0, 1)).counts).doesNotContainKey("mots hors lexique tapés justes")
        }

        @Test
        fun `sans mot extrême demandé aucune phrase n'est jouée`() {
            // Le plafond est testé avant chaque phrase : à 0 mot, aucune n'est jouée.
            assertThat(experiment(config(total, 1, 0)).extreme).isEmpty()
        }

        @Test
        fun `un mot hors du lexique n'est jamais joué en mode extrême`() {
            val result = experiment(config(total, 1, 100), sentence = "Zorglub zorglub.")

            assertThat(result.extreme).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un plafond d'un mot joue exactement une phrase`() {
            assertThat(experiment(config(total, 1, 1)).extreme.getValue("spec").words).isEqualTo(2L)
        }

        @Test
        fun `un corpus plus petit que le plafond est joué en entier`() {
            val result = experiment(config(total, total, 10_000))

            assertThat(result.counts["mots"]).isEqualTo(2L * total)
            assertThat(result.counts["mots hors lexique tapés justes"]).isEqualTo(total.toLong())
        }
    }
}
