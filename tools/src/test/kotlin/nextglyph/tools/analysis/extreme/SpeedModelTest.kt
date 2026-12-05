package nextglyph.tools.analysis.extreme

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class SpeedModelTest {

    private val coefficients = SpeedCoefficients(a = 0.1, b = 0.2, novice = 0.05, trained = 0.0, escapePenalty = 0.5)

    @Nested
    inner class HappyPath {
        @Test
        fun `la difficulté de Fitts vaut log2 de D sur W plus un`() {
            assertThat(Fitts.indexOfDifficulty(3.0, 1.0)).isCloseTo(2.0, Offset.offset(1e-12))
            assertThat(Fitts.indexOfDifficulty(1.0, 1.0)).isCloseTo(1.0, Offset.offset(1e-12))
            assertThat(Fitts.indexOfDifficulty(72.0, 36.0)).isCloseTo(1.5849625, Offset.offset(1e-6))
        }

        @Test
        fun `le terme de Hick vaut log2 de n plus un`() {
            assertThat(Fitts.hick(1)).isCloseTo(1.0, Offset.offset(1e-12))
            assertThat(Fitts.hick(7)).isCloseTo(3.0, Offset.offset(1e-12))
            assertThat(Fitts.hick(27)).isCloseTo(4.807354922, Offset.offset(1e-6))
        }

        @Test
        fun `le temps est linéaire en frappes, difficulté, recherche et pénalités`() {
            val totals = TimeTotals()
            totals.tap(2.0, 3.0)
            totals.tap(1.0, 1.0)
            totals.escape()
            totals.endWord()

            // 0,1 × 2 + 0,2 × 3 + 0,05 × 4 + 0,5 × 1
            assertThat(totals.seconds(coefficients, 0.05)).isCloseTo(0.2 + 0.6 + 0.2 + 0.5, Offset.offset(1e-12))
            assertThat(totals.seconds(coefficients, 0.0)).isCloseTo(0.2 + 0.6 + 0.5, Offset.offset(1e-12))
            assertThat(totals.taps).isEqualTo(2)
            assertThat(totals.escapes).isEqualTo(1)
            assertThat(totals.words).isEqualTo(1)
            assertThat(totals.tapsPerWord).isEqualTo(2.0)
        }

        @Test
        fun `les mots par minute se déduisent du temps total`() {
            val totals = TimeTotals()
            repeat(2) {
                totals.tap(0.0, 0.0)
                totals.endWord()
            }

            // 2 mots en 2 × 0,1 s.
            assertThat(totals.wordsPerMinute(coefficients, 0.0)).isCloseTo(600.0, Offset.offset(1e-9))
        }

        @Test
        fun `le gain est la part de temps économisée par mot`() {
            val reference = TimeTotals().apply {
                repeat(2) { tap(1.0, 0.0); endWord() }
            }
            val faster = TimeTotals().apply {
                tap(0.5, 0.0)
                endWord()
                tap(0.5, 0.0)
                endWord()
            }

            // Référence : 0,1 + 0,2 = 0,3 s par mot ; candidat : 0,1 + 0,1 = 0,2 s par mot.
            assertThat(speedGain(faster, 0.0, reference, 0.0, coefficients)).isCloseTo(1.0 / 3.0, Offset.offset(1e-12))
            assertThat(speedGain(reference, 0.0, faster, 0.0, coefficients)).isCloseTo(-0.5, Offset.offset(1e-12))
        }

        @Test
        fun `les valeurs par défaut sont celles documentées`() {
            val defaults = SpeedCoefficients()

            assertThat(defaults.a).isEqualTo(0.12)
            assertThat(defaults.b).isEqualTo(0.10)
            assertThat(defaults.novice).isEqualTo(0.06)
            assertThat(defaults.trained).isEqualTo(0.0)
            assertThat(defaults.escapePenalty).isEqualTo(0.5)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une distance négative ou une largeur nulle est refusée`() {
            assertThatThrownBy { Fitts.indexOfDifficulty(-1.0, 1.0) }.hasMessageContaining("distance")
            assertThatThrownBy { Fitts.indexOfDifficulty(1.0, 0.0) }.hasMessageContaining("largeur")
            assertThatThrownBy { Fitts.indexOfDifficulty(Double.NaN, 1.0) }.hasMessageContaining("distance")
            assertThatThrownBy { Fitts.indexOfDifficulty(1.0, Double.POSITIVE_INFINITY) }.hasMessageContaining("largeur")
        }

        @Test
        fun `un nombre de choix négatif est refusé`() {
            assertThatThrownBy { Fitts.hick(-1) }.hasMessageContaining("choix")
        }

        @Test
        fun `un coefficient négatif ou non fini est refusé`() {
            assertThatThrownBy { SpeedCoefficients(a = -0.1) }.hasMessageContaining("coefficients")
            assertThatThrownBy { SpeedCoefficients(b = Double.NaN) }.hasMessageContaining("coefficients")
            assertThatThrownBy { SpeedCoefficients(escapePenalty = -1.0) }.hasMessageContaining("coefficients")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une distance nulle donne une difficulté nulle`() {
            assertThat(Fitts.indexOfDifficulty(0.0, 10.0)).isEqualTo(0.0)
            assertThat(Fitts.hick(0)).isEqualTo(0.0)
        }

        @Test
        fun `sans mot ni temps, les mots par minute et le gain valent zéro`() {
            val empty = TimeTotals()

            assertThat(empty.wordsPerMinute(coefficients, 0.0)).isEqualTo(0.0)
            assertThat(empty.tapsPerWord).isEqualTo(0.0)
            assertThat(speedGain(empty, 0.0, empty, 0.0, coefficients)).isEqualTo(0.0)
        }

        @Test
        fun `un coefficient nul est accepté`() {
            val zero = SpeedCoefficients(a = 0.0, b = 0.0, novice = 0.0, trained = 0.0, escapePenalty = 0.0)
            val totals = TimeTotals().apply { tap(1.0, 1.0) }

            assertThat(totals.seconds(zero, 0.0)).isEqualTo(0.0)
        }
    }
}
