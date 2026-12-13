package nextglyph.tools.analysis.noisy

import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.ngram.NgramPruning
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.ln

class ContextPriorTest {

    private fun model(vararg sentences: String): NgramModel {
        val builder = NgramModelBuilder("fr", NgramPruning(minBigramCount = 1, minTrigramCount = 1, minTrigramGain = 0.0))
        for (sentence in sentences) builder.addSentence(sentence.split(' '), 3)
        return NgramModel.load(ByteBuffer.wrap(builder.build()))
    }

    private val ngrams = model("je suis ici", "je suis la", "je suis ici", "tu es ici")
    private val unigram = ln(0.01)

    @Nested
    inner class HappyPath {
        @Test
        fun `sans modèle l'a priori est l'unigramme`() {
            assertThat(ContextPrior(null).logPrior("je", "suis", unigram)).isEqualTo(unigram)
        }

        @Test
        fun `sans mot précédent l'a priori est l'unigramme`() {
            assertThat(ContextPrior(ngrams).logPrior(null, "suis", unigram)).isEqualTo(unigram)
        }

        @Test
        fun `un bigramme fréquent relève l'a priori au dessus de l'unigramme`() {
            assertThat(ContextPrior(ngrams).logPrior("je", "suis", unigram)).isGreaterThan(unigram)
        }

        @Test
        fun `un mot qui ne suit jamais le précédent garde la part unigramme de l'interpolation`() {
            val value = ContextPrior(ngrams, lambda = 0.7).logPrior("je", "tu", unigram)

            assertThat(exp(value)).isCloseTo(0.3 * exp(unigram), offset(1e-12))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un lambda hors de zéro à un est refusé`() {
            assertThatThrownBy { ContextPrior(ngrams, lambda = 1.1) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ContextPrior(ngrams, lambda = -0.1) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un mot précédent inconnu du modèle donne l'unigramme interpolé sans bigramme`() {
            val value = ContextPrior(ngrams).logPrior("inconnu", "suis", unigram)

            assertThat(exp(value)).isCloseTo(0.3 * exp(unigram), offset(1e-12))
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `lambda nul redonne exactement l'unigramme`() {
            assertThat(ContextPrior(ngrams, lambda = 0.0).logPrior("je", "suis", unigram)).isCloseTo(unigram, offset(1e-12))
        }

        @Test
        fun `lambda un ne garde que le bigramme`() {
            val value = ContextPrior(ngrams, lambda = 1.0).logPrior("je", "tu", unigram)

            assertThat(value).isEqualTo(Double.NEGATIVE_INFINITY)
        }

        @Test
        fun `les suivants sont lus une seule fois par mot précédent`() {
            val prior = ContextPrior(ngrams)

            val first = prior.logPrior("je", "suis", unigram)
            val second = prior.logPrior("je", "suis", unigram)

            assertThat(second).isEqualTo(first)
        }
    }
}
