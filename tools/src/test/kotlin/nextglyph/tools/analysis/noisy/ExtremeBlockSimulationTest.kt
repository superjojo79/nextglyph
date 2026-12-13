package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconSet
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeBlockSimulationTest {

    private fun lexicon(vararg forms: Pair<String, Long>): LexiconSet {
        val builder = LexiconBuilder("en")
        for ((form, frequency) in forms) builder.add(form, frequency)
        return LexiconSet(builder.build())
    }

    private val words = lexicon("cat" to 1000L, "car" to 900L, "dog" to 2000L, "the" to 5000L, "then" to 300L)
    private val strict = ExtremeVariant("spec", 0.0)
    private val wide = ExtremeVariant("élargi", 1.0)

    private fun simulation(sigma: Double, epsilon: Double = 0.002) =
        ExtremeBlockSimulation(words, KeyboardLayouts.QWERTY, sigma, epsilon)

    @Nested
    inner class HappyPath {
        @Test
        fun `sans bruit le mot est tapé sans blocage ni lettre fausse`() {
            val counters = ExtremeBlockCounters()

            simulation(0.0001).play("cat", strict, 1L, counters)

            assertThat(counters.words).isEqualTo(1)
            assertThat(counters.blocked).isZero()
            assertThat(counters.wrongText).isZero()
            assertThat(counters.letters).isEqualTo(3)
            assertThat(counters.wrongLetters).isZero()
        }

        @Test
        fun `les rangs de la deuxième lettre sont comptés dans la taille moyenne de l'ensemble actif`() {
            val counters = ExtremeBlockCounters()

            simulation(0.0001).play("cat", strict, 1L, counters)

            // Après « c » : seul « a » prolonge un mot ; après « ca » : « t » et « r ».
            assertThat(counters.activeSteps).isEqualTo(2)
            assertThat(counters.meanActive).isEqualTo(1.5)
        }

        @Test
        fun `avec du bruit certaines lettres sont décodées fausses et le mot compte parmi les mots avec erreur`() {
            val counters = ExtremeBlockCounters()
            val noisy = simulation(0.4)

            for (seed in 1L..300L) noisy.play("then", strict, seed, counters)

            assertThat(counters.words).isEqualTo(300)
            assertThat(counters.wrongLetters).isPositive()
            assertThat(counters.wordsWithError).isPositive()
            assertThat(counters.wordsWithError).isLessThanOrEqualTo(counters.words)
        }

        @Test
        fun `les deux variantes jouent le même nombre de mots avec les mêmes frappes`() {
            val a = ExtremeBlockCounters()
            val b = ExtremeBlockCounters()
            val noisy = simulation(0.4)

            for (seed in 1L..100L) {
                noisy.play("then", strict, seed, a)
                noisy.play("then", wide, seed, b)
            }

            assertThat(a.words).isEqualTo(b.words).isEqualTo(100)
            assertThat(a.letters).isPositive()
            assertThat(b.letters).isPositive()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un mot vide est refusé`() {
            assertThatThrownBy { simulation(0.2).play("", strict, 1L, ExtremeBlockCounters()) }
                .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("a–z")
        }

        @Test
        fun `un mot avec apostrophe est refusé`() {
            assertThatThrownBy { simulation(0.2).play("don't", strict, 1L, ExtremeBlockCounters()) }
                .isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un kappa négatif est refusé`() {
            assertThatThrownBy { ExtremeVariant("x", -0.1) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un epsilon de un ou plus est refusé`() {
            assertThatThrownBy { simulation(0.2, epsilon = 1.0) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un kappa nul est accepté`() {
            assertThat(ExtremeVariant("spec", 0.0).kappa).isZero()
        }

        @Test
        fun `la première lettre n'est jamais filtrée`() {
            val counters = ExtremeBlockCounters()

            simulation(0.0001).play("dog", strict, 3L, counters)

            // Un mot de trois lettres : deux rangs d'ensemble actif mesurés (le rang 1 ne l'est pas).
            assertThat(counters.activeSteps).isEqualTo(2)
            assertThat(counters.blocked).isZero()
        }

        @Test
        fun `les compteurs vides ont une moyenne nulle`() {
            assertThat(ExtremeBlockCounters().meanActive).isZero()
        }

        @Test
        fun `un mot bloqué après une lettre fausse est compté dans les deux compteurs`() {
            val counters = ExtremeBlockCounters()

            counters.word(blocked = true, wrongText = false, hadError = true)
            counters.word(blocked = true, wrongText = false, hadError = false)
            counters.word(blocked = false, wrongText = true, hadError = true)

            assertThat(counters.words).isEqualTo(3)
            assertThat(counters.blocked).isEqualTo(2)
            assertThat(counters.wordsWithError).isEqualTo(2)
            assertThat(counters.blockedAfterError).isEqualTo(1)
            assertThat(counters.wrongText).isEqualTo(1)
        }
    }
}
