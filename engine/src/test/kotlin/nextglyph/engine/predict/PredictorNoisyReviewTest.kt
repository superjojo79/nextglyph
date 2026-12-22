package nextglyph.engine.predict

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.learn.LearnOutcome
import nextglyph.engine.learn.LearningConfig
import nextglyph.engine.learn.PersonalDictionary
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.predict.noisy.NoisyConfig
import nextglyph.engine.predict.noisy.NoisyCorrector
import nextglyph.engine.session.PredictionStack
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Points de la revue adversariale de la correction automatique sûre (issue #104, §10.4, §10.5, §12). */
class PredictorNoisyReviewTest {

    private val french = listOf(
        "bonjour" to 40_000L, "important" to 30_000L, "le" to 200_000L, "de" to 1_000_000L, "je" to 100_000L, "un" to 90_000L,
    )
    private val set = LexiconSet(LexiconFixtures.lexicon(french, "fr"))
    private val settings = PredictionSettings()

    private fun predictor() = Predictor(mapOf("fr" to set), KeyboardLayouts.AZERTY)

    private fun taps(word: String) = WordTaps(word.map { TypedTap(it, 0.0, 0.0) })

    private fun Predictor.at(text: String) = predict(text, initialLanguageState("fr"), settings, taps(text))

    private fun corrector() = NoisyCorrector(listOf(set), KeyboardLayouts.AZERTY, NoisyConfig())

    private fun NoisyCorrector.judge(word: String, previous: String?) =
        judge(word, taps(word).taps, nextglyph.engine.adapt.TapSpatialModel.NONE, previous, doubleArrayOf(1.0))

    @Nested
    inner class HappyPath {
        @Test
        fun `une faute laissée telle quelle est signalée`() {
            val p = predictor().at("bonjpur")

            assertThat(p.case).isEqualTo(SpaceCase.LITERAL)
            assertThat(p.held).isTrue()
        }

        @Test
        fun `une faute probable n'est apprise qu'après cinq validations`() {
            val dictionary = PersonalDictionary()
            val p = predictor().at("bonjpur")
            val language = predictor().initialLanguageState("fr")

            val outcomes = List(5) { dictionary.onValidated(p, language, settings) }

            assertThat(outcomes.dropLast(1)).containsOnly(LearnOutcome.PENDING)
            assertThat(outcomes.last()).isEqualTo(LearnOutcome.PROMOTED)
        }

        @Test
        fun `le correcteur préparé reprend l'échelle d'un correcteur des mêmes lexiques`() {
            val first = corrector().also { it.prepare() }
            val second = corrector().also { it.prepare(first) }

            assertThat(second.natsPerLetter(0)).isEqualTo(first.natsPerLetter(0))
        }

        @Test
        fun `oublier efface l'avis, le mot précédent et les distributions`() {
            val noisy = corrector().also { it.models = listOf(NgramFixtures.model(listOf("le bonjour" to 5))) }
            noisy.judge("bonjpur", "le")
            assertThat(noisy.isForgotten).isFalse()

            noisy.forget()

            assertThat(noisy.isForgotten).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une élision sans apostrophe n'est pas amputée de sa lettre`() {
            val p = predictor().at("simportant")

            assertThat(p.inserted).isNotEqualTo("important")
        }

        @Test
        fun `un seuil de mot retenu nul est refusé`() {
            assertThatThrownBy { LearningConfig(heldOccurrences = 0) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un mot inconnu loin de tout mot n'est pas retenu`() {
            assertThat(predictor().at("zzzzzz").held).isFalse()
        }

        @Test
        fun `le seuil d'un mot retenu n'est jamais inférieur au seuil normal`() {
            val dictionary = PersonalDictionary(LearningConfig(minOccurrences = 8))

            val outcomes = List(8) { dictionary.observe("bonjpur", "fr", true, settings, held = true) }

            assertThat(outcomes.dropLast(1)).containsOnly(LearnOutcome.PENDING)
            assertThat(outcomes.last()).isEqualTo(LearnOutcome.PROMOTED)
        }

        @Test
        fun `changer de bigrammes invalide le dernier avis`() {
            val noisy = corrector()
            val without = noisy.judge("bonjpur", "le")

            noisy.models = listOf(NgramFixtures.model(listOf("le bonjour" to 50)))

            assertThat(noisy.judge("bonjpur", "le")).isNotSameAs(without)
        }

        @Test
        fun `la construction des prédicteurs les prépare et ils savent oublier`() {
            val stack = PredictionStack.build(mapOf("fr" to set), KeyboardLayouts.AZERTY)
            stack.base.at("bonjpur")

            stack.forget()

            assertThat(stack.base.at("bonjpur").held).isTrue()
        }
    }
}
