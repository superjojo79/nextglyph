package nextglyph.engine.lm

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.exp
import kotlin.math.ln

class NeuralLmTest {

    private fun file(bias: IntArray = IntArray(7), magic: String = "NGLM1", embed: Int = 2, merge: Pair<Int, Int> = 3 to 4) =
        tinyModel(bias, magic, embed, merge)

    @Nested
    inner class HappyPath {
        @Test
        fun `le découpage applique les fusions et marque la fin du mot`() {
            val encoder = NeuralLm.load(file()).encoder

            assertThat(encoder.encode("ab")).containsExactly(6)
            assertThat(encoder.encode("aab")).containsExactly(3, 6)
            assertThat(encoder.encode("ba")).containsExactly(1, 5)
        }

        @Test
        fun `la log-probabilité est la somme des sous-mots`() {
            val bias = intArrayOf(0, 0, 0, 2, 0, 0, 1)
            val total = bias.sumOf { exp(it.toDouble()) }
            val scorer = SentenceScorer(NeuralLm.load(file(bias)), listOf("ab"))

            assertThat(scorer.logProb("aab")).isCloseTo(ln(exp(2.0) / total) + ln(exp(1.0) / total), org.assertj.core.data.Offset.offset(1e-5))
            assertThat(scorer.logProb("ab", "ab")).isCloseTo(2 * ln(exp(1.0) / total), org.assertj.core.data.Offset.offset(1e-5))
        }

        @Test
        fun `une matrice quantifiée applique son échelle par ligne`() {
            val matrix = QuantizedMatrix(2, 2, floatArrayOf(0.5f, 2f), byteArrayOf(1, 2, 3, -4))
            val out = floatArrayOf(1f, 0f)

            matrix.addTimes(floatArrayOf(2f, 1f), out)

            assertThat(out).containsExactly(3f, 4f)
            assertThat(matrix.row(1)).containsExactly(6f, -8f)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un en-tête inconnu est refusé`() {
            assertThatThrownBy { NeuralLm.load(file(magic = "NGLM9")) }
                .isInstanceOf(NeuralLmFormatException::class.java).hasMessageContaining("en-tête")
        }

        @Test
        fun `un fichier tronqué ou trop long est refusé`() {
            val bytes = file()

            assertThatThrownBy { NeuralLm.load(bytes.copyOf(bytes.size - 3)) }.hasMessageContaining("tronqué")
            assertThatThrownBy { NeuralLm.load(bytes.copyOf(8)) }.hasMessageContaining("tronqué")
            assertThatThrownBy { NeuralLm.load(bytes + 0) }.hasMessageContaining("en trop")
        }

        @Test
        fun `des dimensions ou des fusions incohérentes sont refusées`() {
            assertThatThrownBy { NeuralLm.load(file(embed = 5)) }.hasMessageContaining("au lieu de")
            assertThatThrownBy { NeuralLm.load(file(embed = 0)) }.hasMessageContaining("plongement")
            assertThatThrownBy { NeuralLm.load(file(merge = 3 to 7)) }.hasMessageContaining("hors vocabulaire")
        }

        @Test
        fun `un mot vide ou une suite vide sont refusés`() {
            val model = NeuralLm.load(file())

            assertThatThrownBy { model.encoder.encode("") }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { SentenceScorer(model).logProb() }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le jeton nombre et les caractères inconnus ont leurs identifiants réservés`() {
            val encoder = NeuralLm.load(file()).encoder

            assertThat(encoder.encode(BpeEncoder.NUMBER_TOKEN)).containsExactly(BpeEncoder.NUMBER)
            assertThat(encoder.encode("z")).containsExactly(BpeEncoder.UNKNOWN)
        }

        @Test
        fun `les probabilités du sous-mot suivant somment à un`() {
            val state = NeuralLm.load(file(intArrayOf(127, -128, 0, 0, 0, 0, 0))).start()

            assertThat(state.logProbs.sumOf { exp(it.toDouble()) }).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-5))
        }
    }
}
