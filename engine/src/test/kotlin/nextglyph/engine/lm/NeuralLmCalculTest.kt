package nextglyph.engine.lm

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NeuralLmCalculTest {

    private val rich = RichModel()
    private val model = NeuralLm.load(rich.bytes())
    private val tolerance = offset(1e-4)

    private fun assertClose(actual: FloatArray, expected: DoubleArray) {
        assertThat(actual).hasSize(expected.size)
        for (i in expected.indices) assertThat(actual[i].toDouble()).isCloseTo(expected[i], tolerance)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `l'état initial suit le calcul de référence du LSTM`() {
            assertClose(model.start().logProbs, rich.reference(emptyList()))
        }

        @Test
        fun `l'état suit la référence après plusieurs sous-mots`() {
            var state = model.start()
            val tokens = mutableListOf<Int>()
            for (token in listOf(5, 4, 6, 3)) {
                state = model.advance(state, token)
                tokens += token
                assertClose(state.logProbs, rich.reference(tokens))
            }
        }

        @Test
        fun `la log-probabilité d'une suite de mots est la somme de référence`() {
            val scorer = SentenceScorer(model, listOf("a"))
            val first = rich.reference(listOf(5))
            val second = rich.reference(listOf(5, 6))

            assertThat(scorer.logProb("ab")).isCloseTo(first[6], tolerance)
            assertThat(scorer.logProb("ab", "a")).isCloseTo(first[6] + second[5], tolerance)
            // Un second appel passe par le cache et donne la même valeur.
            assertThat(scorer.logProb("ab", "a")).isCloseTo(first[6] + second[5], tolerance)
        }

        @Test
        fun `ajouter un mot au contexte change les prédictions suivantes`() {
            val scorer = SentenceScorer(model)
            val before = scorer.logProb("a")
            scorer.append("a")

            assertThat(before).isCloseTo(rich.reference(emptyList())[5], tolerance)
            assertThat(scorer.logProb("ab")).isCloseTo(rich.reference(listOf(5))[6], tolerance)
            scorer.append("ab")
            assertThat(scorer.logProb("a")).isCloseTo(rich.reference(listOf(5, 6))[5], tolerance)
        }

        @Test
        fun `un mot de deux lettres fusionne en un seul sous-mot`() {
            val encoder = model.encoder

            assertThat(encoder.encode("ab")).containsExactly(6)
            assertThat(encoder.encode("aab")).containsExactly(3, 6)
            // Seule la fin du mot fusionne : « b » seul n'existe pas, il devient inconnu.
            assertThat(encoder.encode("abab")).containsExactly(3, 1, 6)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un sous-mot hors vocabulaire est refusé`() {
            assertThatThrownBy { model.advance(model.start(), 99) }.isInstanceOf(IndexOutOfBoundsException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les dimensions qui ne sont pas multiples de quatre sont calculées en entier`() {
            // 6 colonnes de plongement et 5 de couche cachée : bloc de quatre plus reste.
            assertClose(model.advance(model.start(), BpeEncoder.UNKNOWN).logProbs, rich.reference(listOf(1)))
        }

        @Test
        fun `les tailles et les fusions sont bornées au plus juste`() {
            // Les tailles valent 1 à 65 536 : au-delà, la taille est refusée avant la lecture des matrices.
            assertThatThrownBy { NeuralLm.load(tinyModel(embed = 65_537)) }.hasMessageContaining("taille de plongement")
            assertThatThrownBy { NeuralLm.load(tinyModel(embed = 65_536)) }.hasMessageContaining("au lieu de")
            assertThatThrownBy { NeuralLm.load(tinyModel(embed = 1)) }.hasMessageContaining("au lieu de")
            assertThatThrownBy { NeuralLm.load(tinyModel(embed = -1)) }.hasMessageContaining("taille de plongement")
            // Une fusion vaut 0 à 6 dans un vocabulaire de 7 symboles.
            assertThat(NeuralLm.load(tinyModel(merge = 0 to 6)).encoder.encode("a")).containsExactly(5)
            assertThatThrownBy { NeuralLm.load(tinyModel(merge = 7 to 3)) }.hasMessageContaining("hors vocabulaire")
            assertThatThrownBy { NeuralLm.load(tinyModel(merge = -1 to 3)) }.hasMessageContaining("hors vocabulaire")
            assertThatThrownBy { NeuralLm.load(tinyModel(merge = 3 to -1)) }.hasMessageContaining("hors vocabulaire")
        }

        @Test
        fun `un logit très grand reste une probabilité finie`() {
            val state = NeuralLm.load(tinyModel(intArrayOf(127, -128, 0, 0, 0, 0, 0))).start()

            assertThat(state.logProbs[0].toDouble()).isLessThanOrEqualTo(0.0).isGreaterThan(-1e-3)
            assertThat(state.logProbs[1].toDouble()).isCloseTo(-255.0, offset(1e-2))
        }

        @Test
        fun `un caractère hors plan de base reste un seul symbole`() {
            // U+1D49C occupe deux unités UTF-16 mais un seul point de code : un symbole, donc un seul sous-mot.
            assertThat(model.encoder.encode("\uD835\uDC9C")).containsExactly(BpeEncoder.UNKNOWN)
        }

        @Test
        fun `un vocabulaire sans les identifiants réservés est refusé`() {
            val bytes = java.nio.ByteBuffer.allocate(21).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .put("NGLM1".toByteArray()).putInt(2).putInt(1).putInt(1).putInt(0).array()

            assertThatThrownBy { NeuralLm.load(bytes) }.hasMessageContaining("vocabulaire trop petit")
        }

        @Test
        fun `un contexte vide donne le même résultat qu'aucun contexte`() {
            assertThat(SentenceScorer(model, emptyList()).logProb("a")).isEqualTo(SentenceScorer(model).logProb("a"))
        }
    }
}
