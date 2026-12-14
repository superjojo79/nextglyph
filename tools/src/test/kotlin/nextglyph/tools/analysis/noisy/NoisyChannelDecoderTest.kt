package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NoisyChannelDecoderTest {

    private fun lexicon(vararg forms: Pair<String, Long>): LexiconSet {
        val builder = LexiconBuilder("en")
        for ((form, frequency) in forms) builder.add(form, frequency)
        return LexiconSet(builder.build())
    }

    private val words = lexicon("cat" to 1000L, "car" to 3000L, "cut" to 500L, "dog" to 2000L, "don't" to 800L)
    private val likelihood = TapLikelihood(KeyboardLayouts.QWERTY, 0.3)
    private val decoder = NoisyChannelDecoder(words, likelihood)

    private fun centered(typed: String): List<TypedTap?> = typed.map { TypedTap(it, 0.0, 0.0) }

    @Nested
    inner class HappyPath {
        @Test
        fun `un mot tapé exactement est le premier hypothèse sans erreur`() {
            val result = decoder.decode("cat", centered("cat"), 2)

            assertThat(result.first().word).isEqualTo("cat")
            assertThat(result.first().errors).isZero()
        }

        @Test
        fun `une frappe vers la bonne lettre voisine fait préférer le mot voulu`() {
            // Taper « cst » avec le doigt de s décalé vers a : « cat » l'emporte ; « car » demande deux erreurs.
            val taps = listOf(TypedTap('c', 0.0, 0.0), TypedTap('s', -0.45, 0.0), TypedTap('t', 0.0, 0.0))

            val result = decoder.decode("cst", taps, 1)

            assertThat(result.first().word).isEqualTo("cat")
            assertThat(result.map { it.word }).doesNotContain("car")
        }

        @Test
        fun `la fréquence départage deux mots également vraisemblables`() {
            val result = decoder.decode("cax", centered("cax"), 1)

            // x n'est voisin ni de r ni de t : seule la fréquence compte, car (3000) devant cat (1000).
            assertThat(result.map { it.word }.take(2)).containsExactly("car", "cat")
        }

        @Test
        fun `le score est la somme de la vraisemblance et de l'a priori`() {
            val hypothesis = decoder.decode("dog", centered("dog"), 0).single()

            assertThat(hypothesis.score).isEqualTo(hypothesis.logLikelihood + hypothesis.logPrior)
        }

        @Test
        fun `un caractère hors de a à z est conservé tel quel`() {
            val result = decoder.decode("don't", centered("don't"), 1)

            assertThat(result.first().word).isEqualTo("don't")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un texte vide est refusé`() {
            assertThatThrownBy { decoder.decode("", emptyList(), 1) }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("vide")
        }

        @Test
        fun `un nombre de frappes différent du texte est refusé`() {
            assertThatThrownBy { decoder.decode("cat", centered("ca"), 1) }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("Une frappe par caractère")
        }

        @Test
        fun `un nombre d'erreurs négatif est refusé`() {
            assertThatThrownBy { decoder.decode("cat", centered("cat"), -1) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un faisceau nul est refusé`() {
            assertThatThrownBy { NoisyChannelDecoder(words, likelihood, 0) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un texte qui ne ressemble à aucun mot ne donne aucune hypothèse`() {
            assertThat(decoder.decode("zzz", centered("zzz"), 1)).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `zéro erreur autorisée ne garde que le mot exact`() {
            assertThat(decoder.decode("cst", centered("cst"), 0)).isEmpty()
            assertThat(decoder.decode("cat", centered("cat"), 0).map { it.word }).containsExactly("cat")
        }

        @Test
        fun `une erreur autorisée exclut un mot à deux lettres de distance`() {
            val result = decoder.decode("dat", centered("dat"), 1)

            assertThat(result.map { it.word }).doesNotContain("dog").contains("cat")
        }

        @Test
        fun `un faisceau d'une seule branche garde l'hypothèse la plus probable à chaque lettre`() {
            val narrow = NoisyChannelDecoder(words, likelihood, beam = 1)

            val result = narrow.decode("cat", centered("cat"), 1)

            assertThat(result).hasSize(1)
            assertThat(result.single().word).isEqualTo("cat")
        }

        @Test
        fun `un mot d'une seule lettre est décodé`() {
            val one = lexicon("a" to 100L, "i" to 80L)
            val result = NoisyChannelDecoder(one, likelihood).decode("a", centered("a"), 1)

            assertThat(result.map { it.word }).containsExactly("a", "i")
        }

        @Test
        fun `une frappe sans position pénalise fortement la substitution`() {
            val result = decoder.decode("cat", listOf(null, null, null), 1)

            assertThat(result.first().word).isEqualTo("cat")
            assertThat(result.first().score).isGreaterThan(result.last().score)
        }
    }
}
