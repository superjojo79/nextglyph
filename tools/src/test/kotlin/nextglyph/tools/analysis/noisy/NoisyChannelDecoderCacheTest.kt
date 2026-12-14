package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.ngram.NgramPruning
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.ln

/** Décodeur et a priori : caches bornés, élagage du faisceau, bornes du nombre d'erreurs, lecture des suivants. */
class NoisyChannelDecoderCacheTest {

    private fun lexicon(vararg forms: Pair<String, Long>): LexiconSet {
        val builder = LexiconBuilder("en")
        for ((form, frequency) in forms) builder.add(form, frequency)
        return LexiconSet(builder.build())
    }

    private val likelihood = TapLikelihood(KeyboardLayouts.QWERTY, 0.3)

    private fun centered(typed: String): List<TypedTap?> = typed.map { TypedTap(it, 0.0, 0.0) }

    private fun model(vararg sentences: String): NgramModel {
        val builder = NgramModelBuilder("fr", NgramPruning(minBigramCount = 1, minTrigramCount = 1, minTrigramGain = 0.0))
        for (sentence in sentences) builder.addSentence(sentence.split(' '), 3)
        return NgramModel.load(ByteBuffer.wrap(builder.build()))
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le cache garde chaque préfixe lu une seule fois`() {
            val decoder = NoisyChannelDecoder(lexicon("cat" to 10L), likelihood)

            decoder.decode("cat", centered("cat"), 0)

            // Préfixes : vide, c, ca, cat.
            assertThat(decoder.cacheSize).isEqualTo(4)
        }

        @Test
        fun `un second décodage du même mot ne lit aucun nouveau préfixe`() {
            val decoder = NoisyChannelDecoder(lexicon("cat" to 10L), likelihood)
            decoder.decode("cat", centered("cat"), 0)

            decoder.decode("cat", centered("cat"), 0)

            assertThat(decoder.cacheSize).isEqualTo(4)
        }

        @Test
        fun `le cache est vidé quand il atteint sa limite`() {
            val decoder = NoisyChannelDecoder(lexicon("cat" to 10L, "dog" to 5L), likelihood, cacheLimit = 3)

            decoder.decode("cat", centered("cat"), 0)

            assertThat(decoder.cacheSize).isLessThanOrEqualTo(3)
            assertThat(decoder.decode("cat", centered("cat"), 0).map { it.word }).containsExactly("cat")
        }

        @Test
        fun `le faisceau garde le mot le plus probable à chaque lettre`() {
            // « cxt » : cat et cut sont à une erreur ; seul l'a priori les départage, et un faisceau d'un mot garde cat.
            val decoder = NoisyChannelDecoder(lexicon("cat" to 1000L, "cut" to 10L), likelihood, beam = 1)

            val result = decoder.decode("cxt", centered("cxt"), 1)

            assertThat(result.map { it.word }).containsExactly("cat")
        }

        @Test
        fun `un mot de la limite d'erreurs exacte est gardé et celui qui la dépasse est écarté`() {
            val decoder = NoisyChannelDecoder(lexicon("cat" to 10L), likelihood)

            assertThat(decoder.decode("dst", centered("dst"), 2).map { it.word }).containsExactly("cat")
            assertThat(decoder.decode("dst", centered("dst"), 1)).isEmpty()
            assertThat(decoder.decode("dst", centered("dst"), 2).single().errors).isEqualTo(2)
        }

        @Test
        fun `le résultat décrit le mot, les erreurs et les scores`() {
            val hypothesis = NoisyChannelDecoder(lexicon("cat" to 10L), likelihood).decode("cat", centered("cat"), 0).single()

            assertThat(hypothesis.toString()).contains("cat", "errors=0")
            assertThat(hypothesis.logPrior).isCloseTo(0.0, offset(1e-9))
            assertThat(hypothesis.errors).isZero()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un cache de zéro préfixe est refusé`() {
            assertThatThrownBy { NoisyChannelDecoder(lexicon("cat" to 10L), likelihood, cacheLimit = 0) }
                .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("cache")
        }

        @Test
        fun `un préfixe de mot qui n'est pas un mot n'est pas une hypothèse`() {
            val decoder = NoisyChannelDecoder(lexicon("cart" to 10L), likelihood)

            assertThat(decoder.decode("car", centered("car"), 1)).isEmpty()
        }

        @Test
        fun `un trait d'union tapé là où le mot a une apostrophe n'est pas substitué`() {
            val decoder = NoisyChannelDecoder(lexicon("don't" to 10L), likelihood)

            assertThat(decoder.decode("don-t", centered("don-t"), 3)).isEmpty()
        }

        @Test
        fun `un cache de contexte de zéro mot est refusé`() {
            assertThatThrownBy { ContextPrior(null, cacheLimit = 0) }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("cache")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un faisceau de la taille exacte des états ne perd rien`() {
            val decoder = NoisyChannelDecoder(lexicon("cat" to 10L, "cut" to 10L), likelihood, beam = 2)

            assertThat(decoder.decode("cxt", centered("cxt"), 1).map { it.word }).containsExactlyInAnyOrder("cat", "cut")
        }

        @Test
        fun `un cache d'un seul préfixe reste correct`() {
            val decoder = NoisyChannelDecoder(lexicon("cat" to 10L), likelihood, cacheLimit = 1)

            assertThat(decoder.decode("cat", centered("cat"), 0).map { it.word }).containsExactly("cat")
            assertThat(decoder.cacheSize).isEqualTo(1)
        }

        @Test
        fun `les suivants sont limités au nombre demandé`() {
            val prior = ContextPrior(model("je suis ici", "je suis ici", "je suis ici", "je vais là", "je vais là", "je mange"), followers = 1)

            // Un seul suivant gardé : « suis » ; « vais » est perdu et ne garde que la part unigramme.
            val kept = prior.logPrior("je", "suis", ln(0.01))
            val lost = prior.logPrior("je", "vais", ln(0.01))

            assertThat(kept).isGreaterThan(ln(0.01))
            assertThat(exp(lost)).isCloseTo(0.3 * 0.01, offset(1e-12))
        }

        @Test
        fun `le cache des suivants est borné`() {
            val prior = ContextPrior(model("je suis ici", "tu es ici", "il est ici"), cacheLimit = 1)

            prior.logPrior("je", "suis", ln(0.01))
            prior.logPrior("tu", "es", ln(0.01))
            prior.logPrior("il", "est", ln(0.01))

            assertThat(prior.cacheSize).isEqualTo(1)
        }

        @Test
        fun `le cache des suivants garde chaque mot précédent`() {
            val prior = ContextPrior(model("je suis ici", "tu es ici"))

            prior.logPrior("je", "suis", ln(0.01))
            prior.logPrior("tu", "es", ln(0.01))
            prior.logPrior("je", "suis", ln(0.01))

            assertThat(prior.cacheSize).isEqualTo(2)
        }

        @Test
        fun `la probabilité du bigramme se somme sur les formes d'un même mot`() {
            val prior = ContextPrior(model("je suis ici", "je suis la"), lambda = 1.0)

            val value = exp(prior.logPrior("je", "suis", ln(0.5)))

            assertThat(value).isCloseTo(1.0, offset(1e-6))
        }
    }
}
