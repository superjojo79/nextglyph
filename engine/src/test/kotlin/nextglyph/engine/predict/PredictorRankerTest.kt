package nextglyph.engine.predict

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lm.NeuralLm
import nextglyph.engine.lm.NeuralReranker
import nextglyph.engine.lm.tinyModel
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class PredictorRankerTest {

    private val predictor = Predictor(
        mapOf("fr" to LexiconSet(LexiconFixtures.lexicon(listOf("bonjour" to 1000L, "bonsoir" to 10L)))),
        KeyboardLayouts.AZERTY,
    )
    private val state = predictor.initialLanguageState("fr")
    private val settings = PredictionSettings()

    private fun predict(ranker: CandidateRanker?) = predictor.predict("bon", state, settings, ranker = ranker)

    /** Inverse l'ordre du moteur et donne [top] au premier. */
    private fun reversed(top: Double) = CandidateRanker { list ->
        list.reversed().mapIndexed { i, c -> c.copy(probability = if (i == 0) top else (1.0 - top) / (list.size - 1)) }
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `l'avis réordonne les candidats et la barre`() {
            val result = predict(reversed(0.99))

            assertThat(result.candidates.first().text).isEqualTo("bonsoir")
            assertThat(result.case).isEqualTo(SpaceCase.DOMINANT)
            assertThat(result.inserted).isEqualTo("bonsoir")
        }

        @Test
        fun `sans avis disponible le moteur décide comme avant`() {
            val plain = predict(null)
            val without = predict { null }

            assertThat(without.candidates).isEqualTo(plain.candidates)
            assertThat(without.case to without.inserted).isEqualTo(plain.case to plain.inserted)
        }

        @Test
        fun `le reclasseur neuronal sert de second avis`() {
            val ranker = NeuralReranker(NeuralLm.load(tinyModel()))

            assertThat(predict(ranker).candidates.map { it.text }).containsExactlyInAnyOrder("bonjour", "bonsoir")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une erreur de l'avis n'est pas masquée`() {
            assertThatThrownBy { predict { error("avis en échec") } }.hasMessageContaining("avis en échec")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sous 0,95 un mot reclassé n'est pas inséré seul`() {
            val result = predict(reversed(0.94))

            assertThat(result.case).isEqualTo(SpaceCase.LITERAL)
            assertThat(result.inserted).isEqualTo("bon")
        }

        @Test
        fun `à 0,95 il l'est`() {
            assertThat(predict(reversed(0.95)).case).isEqualTo(SpaceCase.DOMINANT)
        }

        @Test
        fun `l'avis n'est pas demandé pour un seul candidat`() {
            val single = Predictor(mapOf("fr" to LexiconSet(LexiconFixtures.lexicon(listOf("bonjour" to 10L)))), KeyboardLayouts.AZERTY)

            val result = single.predict("bonj", single.initialLanguageState("fr"), settings, ranker = { error("inutile") })

            assertThat(result.candidates.map { it.text }).containsExactly("bonjour")
        }

        @Test
        fun `la barre garde au plus le nombre de candidats du moteur`() {
            val many = Predictor(
                mapOf("fr" to LexiconSet(LexiconFixtures.lexicon(listOf("bonjour" to 10L, "bonsoir" to 9L, "bonne" to 8L)))),
                KeyboardLayouts.AZERTY,
                PredictionConfig(formsPerPrefix = 2),
            )

            val result = many.predict("bon", many.initialLanguageState("fr"), settings, ranker = { it })

            assertThat(result.candidates).hasSizeLessThanOrEqualTo(2)
        }
    }
}
