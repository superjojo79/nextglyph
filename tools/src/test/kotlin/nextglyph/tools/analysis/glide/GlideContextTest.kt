package nextglyph.tools.analysis.glide

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.ln

class GlideContextTest {

    private val model = GlideFixtures.model("de l' amie", "de l' amie", "de la mer")
    private val unigram = ln(0.01)
    private val elided = GlideCandidate("l'amie", "l'", 0.0, unigram)

    @Nested
    inner class HappyPath {
        @Test
        fun `un mot simple reprend le mélange bigramme et unigramme`() {
            val expected = ln(0.7 * model.bigramProbability("de", "la") + 0.3 * 0.01)

            assertThat(GlideContext(model).logPrior("de", GlideCandidate("la", "", 0.0, unigram))).isCloseTo(expected, offset(1e-6))
        }

        @Test
        fun `une élision enchaîne les deux bigrammes`() {
            val bigram = model.bigramProbability("de", "l'") * model.bigramProbability("l'", "amie")

            assertThat(bigram).isPositive()
            assertThat(GlideContext(model).logPrior("de", elided)).isCloseTo(ln(0.7 * bigram + 0.3 * 0.01), offset(1e-9))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse un λ hors de l'intervalle`() {
            assertThatThrownBy { GlideContext(model, 1.5) }.hasMessageContaining("λ")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un mot précédent inconnu ne laisse que la part unigramme`() {
            assertThat(GlideContext(model).logPrior("zzz", elided)).isCloseTo(ln(0.3 * 0.01), offset(1e-9))
        }
    }
}
