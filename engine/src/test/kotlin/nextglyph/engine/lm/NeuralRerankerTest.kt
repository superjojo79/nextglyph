package nextglyph.engine.lm

import nextglyph.engine.predict.Candidate
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.exp

class NeuralRerankerTest {

    // Le biais de sortie préfère « ab_ » (6) à « a_ » (5).
    private val model = NeuralLm.load(tinyModel(intArrayOf(0, 0, 0, 0, 0, 0, 3)))
    private val a = Candidate("a", "a", 0.6)
    private val ab = Candidate("ab", "ab", 0.3)

    private fun reranker(weight: Double = NeuralReranker.DEFAULT_WEIGHT) = NeuralReranker(model, "a. ab", weight)

    @Nested
    inner class HappyPath {
        @Test
        fun `le candidat préféré du modèle passe devant à masse égale`() {
            val result = reranker().rerank(listOf(a, ab))

            assertThat(result.map { it.text }).containsExactly("ab", "a")
            assertThat(result.sumOf { it.probability }).isCloseTo(0.9, offset(1e-9))
        }

        @Test
        fun `les probabilités suivent la formule du rapport`() {
            val result = reranker(1.0).rerank(listOf(a, ab))

            // Les deux mots ne diffèrent que du biais : le rapport vaut (0,3 / 0,6) · e³.
            assertThat(result[0].probability / result[1].probability).isCloseTo(0.5 * exp(3.0), offset(1e-3))
        }

        @Test
        fun `le juge reçoit la probabilité de chaque texte après le contexte`() {
            val (pa, pab) = reranker().contextProbabilities(listOf("a", "ab"))

            // Les deux mots ne diffèrent que du biais : le rapport vaut e³.
            assertThat(pab / pa).isCloseTo(exp(3.0), offset(1e-2))
            assertThat(pab).isGreaterThan(pa).isLessThanOrEqualTo(1.0)
            assertThat(reranker().contextProbabilities(listOf("!?")).single()).isCloseTo(1e-7, offset(1e-12))
            assertThat(reranker().contextProbabilities(emptyList())).isEmpty()
        }

        @Test
        fun `les mots sont découpés comme à l'entraînement`() {
            assertThat(LmWords.split("J’ai vu l'arbre, 12 fois ; aujourd'hui !"))
                .containsExactly("j'", "ai", "vu", "l'", "arbre", BpeEncoder.NUMBER_TOKEN, "fois", "aujourd'hui")
        }
    }

    @Nested
    inner class Spellings {
        @Test
        fun `une élision en cours et les variantes typographiques sont lues comme à l'entraînement`() {
            assertThat(LmWords.split("je vois l'")).containsExactly("je", "vois", "l'")
            assertThat(LmWords.split("qu’")).containsExactly("qu'")
            assertThat(LmWords.split("lʼarbre peut‑être")).containsExactly("l'", "arbre", "peut-être")
            assertThat(LmWords.split("e" + 769.toChar() + "te" + 769.toChar())).hasSize(1)
            assertThat(LmWords.split("les amis' ")).containsExactly("les", "amis")
            assertThat(LmWords.split("l'eau don't", "en")).containsExactly("l'eau", "don't")
            assertThat(LmWords.split("d' ", "es")).containsExactly("d")
        }

        @Test
        fun `un mot démesuré est inconnu et un long contexte reste borné`() {
            assertThat(model.encoder.encode("a".repeat(49))).containsExactly(BpeEncoder.UNKNOWN)
            assertThat(model.encoder.encode("a".repeat(48))).hasSize(48)
            assertThat(NeuralReranker(model, "ab ".repeat(100_000)).rerank(listOf(a, ab))).hasSize(2)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un poids ou un nombre de candidats invalides sont refusés`() {
            assertThatThrownBy { reranker(-1.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { reranker(Double.POSITIVE_INFINITY) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { reranker().rerank(listOf(a, ab), 0) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un candidat sans mot est relégué`() {
            val result = reranker().rerank(listOf(Candidate("x", "!?", 0.6), ab))

            assertThat(result.map { it.text }).containsExactly("ab", "!?")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un seul candidat ou un seul à reclasser ne changent rien`() {
            assertThat(reranker().rerank(emptyList())).isEmpty()
            assertThat(reranker().rerank(listOf(a))).containsExactly(a)
            assertThat(reranker().rerank(listOf(a, ab), 1)).containsExactly(a, ab)
        }

        @Test
        fun `au-delà des premiers les candidats restent à leur place`() {
            val last = Candidate("ab", "ab", 0.05)
            val result = reranker().rerank(listOf(a, ab, last), 2)

            assertThat(result.last()).isEqualTo(last)
            assertThat(result.first().text).isEqualTo("ab")
        }

        @Test
        fun `un poids nul garde l'ordre et les probabilités du moteur`() {
            val result = reranker(0.0).rerank(listOf(a, ab))

            assertThat(result.map { it.text }).containsExactly("a", "ab")
            assertThat(result[0].probability).isCloseTo(0.6, offset(1e-9))
        }

        @Test
        fun `une masse du moteur supérieure à 1 ne donne jamais une probabilité supérieure à 1`() {
            val result = NeuralReranker(model, "a", 50.0).rerank(listOf(Candidate("a", "a", 0.9), Candidate("ab", "ab", 0.2)))

            assertThat(result.first().probability).isLessThanOrEqualTo(1.0)
            assertThat(result.sumOf { it.probability }).isCloseTo(1.0, offset(1e-9))
        }

        @Test
        fun `une probabilité nulle ne produit pas de valeur indéfinie`() {
            val result = reranker().rerank(listOf(Candidate("a", "a", 0.0), Candidate("ab", "ab", 0.0)))

            assertThat(result.map { it.probability }).containsOnly(0.0)
            assertThat(LmWords.split("")).isEmpty()
        }
    }
}
