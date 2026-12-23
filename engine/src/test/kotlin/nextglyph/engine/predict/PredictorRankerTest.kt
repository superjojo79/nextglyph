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
        fun `le seuil après second avis dépend de la langue de la phrase`() {
            assertThat(Prudence.NORMAL.rankedMinProb("fr")).isEqualTo(0.95)
            assertThat(Prudence.NORMAL.rankedMinProb("en")).isEqualTo(0.995)
            assertThat(Prudence.NORMAL.rankedMinProb("es")).isEqualTo(0.98)
            assertThat(Prudence.CAUTIOUS.rankedMinProb("es")).isEqualTo(0.98)
        }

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
        fun `un avis périmé ou une probabilité impossible sont ignorés`() {
            val stale = predict { listOf(Candidate("autre", "autre", 0.99), it[0]) }
            val shorter = predict { it.take(1) }
            val impossible = predict { list -> list.reversed().map { it.copy(probability = Double.NaN) } }

            for (result in listOf(stale, shorter, impossible)) assertThat(result.candidates).isEqualTo(predict(null).candidates)
        }

        @Test
        fun `le texte proposé par l'avis n'est jamais inséré`() {
            val forged = predict { list -> list.reversed().map { it.copy(text = "mot de passe", probability = if (it.key == "bonsoir") 0.99 else 0.01) } }

            assertThat(forged.inserted).isEqualTo("bonsoir")
        }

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
        fun `en prudence prudente le seuil d'un mot reclassé monte à 0,98`() {
            val cautious = PredictionSettings(prudence = Prudence.CAUTIOUS)
            fun case(top: Double) = predictor.predict("bon", state, cautious, ranker = reversed(top)).case

            assertThat(case(0.979)).isEqualTo(SpaceCase.LITERAL)
            assertThat(case(0.98)).isEqualTo(SpaceCase.DOMINANT)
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

/** Candidats soumis à l'avis : ceux que le moteur calcule avec vingt formes par préfixe, comme au rapport LM1. */
class PredictorRankerPoolTest {

    private val words = (0 until 30).map { "bon" + ('a' + it % 26) + ('a' + it / 26) to (1000L - it) }
    private val lexicons = mapOf("fr" to LexiconSet(LexiconFixtures.lexicon(words)))

    private fun seen(config: PredictionConfig): List<String> {
        val predictor = Predictor(lexicons, KeyboardLayouts.AZERTY, config, cacheSize = 4)
        val state = predictor.initialLanguageState("fr")
        var offered = emptyList<String>()
        repeat(2) { predictor.predict("bon", state, PredictionSettings(), ranker = { offered = it.map(Candidate::key); null }) }
        return offered
    }

    @org.junit.jupiter.api.Nested
    inner class HappyPath {
        @org.junit.jupiter.api.Test
        fun `l'avis voit vingt candidats`() {
            val wide = Predictor(lexicons, KeyboardLayouts.AZERTY, PredictionConfig(formsPerPrefix = 20))
            val engine = wide.predict("bon", wide.initialLanguageState("fr"), PredictionSettings()).candidates.map { it.key }

            org.assertj.core.api.Assertions.assertThat(seen(PredictionConfig())).hasSize(20).isEqualTo(engine)
        }
    }

    @org.junit.jupiter.api.Nested
    inner class ErrorCases {
        @org.junit.jupiter.api.Test
        fun `sans avis le moteur garde ses six candidats`() {
            val predictor = Predictor(lexicons, KeyboardLayouts.AZERTY)

            org.assertj.core.api.Assertions.assertThat(
                predictor.predict("bon", predictor.initialLanguageState("fr"), PredictionSettings()).candidates,
            ).hasSize(6)
        }
    }

    @org.junit.jupiter.api.Nested
    inner class BoundaryValues {
        @org.junit.jupiter.api.Test
        fun `une configuration plus large que vingt est respectée`() {
            org.assertj.core.api.Assertions.assertThat(seen(PredictionConfig(formsPerPrefix = 25))).hasSize(25)
        }
    }
}
