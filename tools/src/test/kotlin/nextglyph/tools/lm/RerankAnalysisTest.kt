package nextglyph.tools.lm

import nextglyph.engine.lm.*
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.tools.analysis.WordListLoader
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.ngram.NgramPruning
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class RerankAnalysisTest {

    private val words = sequenceOf("bonjour\t100", "monde\t50", "monte\t40", "moule\t30", "moud\t20")
    private val lexicon = LexiconSet(WordListLoader.load(words, "fr"))
    private val ngram: NgramModel = NgramModelBuilder("fr", NgramPruning(minBigramCount = 1, minTrigramCount = 1, minTrigramGain = 0.0))
        .apply { addSentence(listOf("bonjour", "monde"), times = 3) }
        .let { NgramModel.load(ByteBuffer.wrap(it.build())) }

    private fun analysis(typoRate: Double = 0.0) =
        RerankAnalysis(lexicon, ngram, NeuralLm.load(tinyModel()), listOf("bonjour", "monde"), typoRate = typoRate)

    private fun sentence(vararg words: String) = words.map(RerankAnalysis::word)

    private val rankers = listOf(Ranker(Ranker.Kind.ENGINE, 0.0), Ranker(Ranker.Kind.NGRAM, 1.0), Ranker(Ranker.Kind.NEURAL, 1.0))

    @Nested
    inner class HappyPath {
        @Test
        fun `le mot suivant connu coûte un seul appui`() {
            val counters = analysis().evaluate(listOf(sentence("bonjour", "monde")), rankers)[1]

            assertThat(counters.words).isEqualTo(2)
            assertThat(counters.characters).isEqualTo(14)
            assertThat(counters.nextWordHits).isEqualTo(2)
            assertThat(counters.keystrokes).isEqualTo(2)
            assertThat(counters.saved).isEqualTo(12.0 / 14)
            assertThat(counters.topThree).isEqualTo(1.0)
        }

        @Test
        fun `sans faute les mots bien tapés restent intacts`() {
            for (counters in analysis().evaluate(listOf(sentence("bonjour", "monde")), rankers)) {
                assertThat(counters.intact).isEqualTo(2)
                assertThat(counters.damaged).isZero()
                assertThat(counters.typos).isZero()
            }
        }

        @Test
        fun `les compteurs s'additionnent d'une phrase à l'autre`() {
            val one = analysis(1.0).evaluate(listOf(sentence("monde")), rankers)[0]
            val two = analysis(1.0).evaluate(listOf(sentence("monde"), sentence("monde")), rankers)[0]

            assertThat(two.words).isEqualTo(2 * one.words)
            assertThat(two.typos).isEqualTo(2)
            assertThat(two.fixedRate).isBetween(0.0, 1.0)
            assertThat(two.damagedRate).isBetween(0.0, 1.0)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un taux de fautes hors bornes est refusé`() {
            assertThatThrownBy { analysis(2.0).evaluate(listOf(sentence("monde")), rankers) }
                .hasStackTraceContaining("taux de fautes")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un nombre sert de contexte sans être évalué`() {
            val counters = analysis().evaluate(listOf(sentence(BpeEncoder.NUMBER_TOKEN, "monde")), rankers)[0]

            assertThat(counters.words).isEqualTo(1)
        }

        @Test
        fun `sans phrase tous les taux sont nuls`() {
            val counters = analysis().evaluate(emptyList(), rankers)[0]

            assertThat(listOf(counters.saved, counters.topThree, counters.fixedRate, counters.damagedRate)).containsOnly(0.0)
        }

        @Test
        fun `un mot absent des propositions coûte la saisie complète`() {
            val counters = analysis().evaluate(listOf(sentence("zzz")), rankers)[0]

            assertThat(counters.keystrokes).isEqualTo(counters.characters)
        }
    }
}
