package nextglyph.engine.predict.noisy

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.ln

/** Juge neuronal de la correction automatique (issue #105) : mélange des a priori. */
class NoisyVerdictTest {

    // Scores : chat = 0,6 · 0,1 = 0,06 ; char = 0,2 · 0,1 = 0,02 ; reste (voulu tel quel) = 0,02.
    private val verdict = NoisyVerdict(
        listOf(NoisyWord("chat", ln(0.6), ln(0.1), 0.6), NoisyWord("char", ln(0.2), ln(0.1), 0.2)),
        ln(0.02),
    )

    @Nested
    inner class HappyPath {
        @Test
        fun `le modèle remplace l'a priori à hauteur de son poids`() {
            val judged = verdict.withContext(mapOf("chat" to 0.5, "char" to 0.1), 0.5)

            // chat : 0,6 · 0,3 = 0,18 ; char : 0,2 · 0,1 = 0,02 ; reste : 0,02.
            assertThat(judged.word).isEqualTo("chat")
            assertThat(judged.posterior).isCloseTo(0.18 / 0.22, offset(1e-12))
            assertThat(judged.ranked[1].posterior).isCloseTo(0.02 / 0.22, offset(1e-12))
            assertThat(judged.ranked[0].logPrior).isCloseTo(ln(0.3), offset(1e-12))
            assertThat(judged.ranked[0].logLikelihood).isEqualTo(ln(0.6))
        }

        @Test
        fun `le juge peut changer le mot retenu et l'avis reste rejugeable`() {
            val judged = verdict.withContext(mapOf("chat" to 0.0001, "char" to 0.9), 1.0)

            assertThat(judged.word).isEqualTo("char")
            assertThat(judged.withContext(emptyMap(), 0.5).posterior).isCloseTo(judged.posterior, offset(1e-12))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un poids hors de 0 à 1 est refusé`() {
            assertThatThrownBy { verdict.withContext(emptyMap(), -0.1) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { verdict.withContext(emptyMap(), 1.1) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un poids nul ou un mot non soumis gardent l'a priori du décodeur`() {
            assertThat(verdict.withContext(mapOf("chat" to 0.9), 0.0).posterior).isCloseTo(0.6, offset(1e-12))
            val judged = verdict.withContext(mapOf("chat" to 0.5), 0.5)

            assertThat(judged.ranked.single { it.word == "char" }.logPrior).isCloseTo(ln(0.1), offset(1e-12))
        }

        @Test
        fun `la confiance baisse quand la phrase n'attend pas le mot`() {
            // chat : 0,6 · 0,05 = 0,03, face à char 0,02 et au reste 0,02.
            assertThat(verdict.withContext(mapOf("chat" to 0.0), 0.5).posterior).isCloseTo(0.03 / 0.07, offset(1e-12))
        }

        @Test
        fun `des scores tous nuls laissent l'avis du décodeur`() {
            val alone = NoisyVerdict(listOf(NoisyWord("chat", ln(0.6), ln(0.1), 1.0)), Double.NEGATIVE_INFINITY)

            assertThat(alone.withContext(mapOf("chat" to 0.0), 1.0)).isSameAs(alone)
        }
    }
}
