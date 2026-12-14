package nextglyph.tools.analysis.nc2

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.predict.TypedTap
import nextglyph.tools.analysis.noisy.KeyOffsets
import nextglyph.tools.analysis.noisy.NoisyExperiment
import nextglyph.tools.analysis.noisy.TapLikelihood
import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class LearningExperimentTest {
    private val config = Nc2Fixtures.config()
    private val experiment = LearningExperiment(config)
    private val qwerty = TapLikelihood(KeyboardLayouts.QWERTY, 0.3)

    private fun active(vararg letters: Char) = BooleanArray(26).also { for (c in letters) it[c - 'a'] = true }

    private fun equalMass() = DoubleArray(26) { 1.0 }

    private fun run(c: Nc2Config = config, language: Int = 0): NoisyExperiment {
        val input = Nc2Fixtures.inputs()[language]
        return NoisyExperiment(input.input.language, 0.45).also { LearningExperiment(c).run(input, 0.45, it) }
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `une frappe dans le noyau d'une case active donne sa lettre`() {
            val letter = experiment.decode(TypedTap('f', 0.1, 0.0), active('f', 'g'), equalMass(), qwerty, KeyOffsets.NONE)

            assertThat(letter).isEqualTo('f')
        }

        @Test
        fun `une frappe sur une case inactive va à la lettre active la plus vraisemblable`() {
            val letter = experiment.decode(TypedTap('f', 0.4, 0.0), active('g', 'k'), equalMass(), qwerty, KeyOffsets.NONE)

            assertThat(letter).isEqualTo('g')
        }

        @Test
        fun `l'habitude de l'utilisateur déplace le noyau et le choix`() {
            val xs = DoubleArray(26)
            xs['f' - 'a'] = 0.4
            val habit = KeyOffsets(xs, DoubleArray(26))
            val shifted = TapLikelihood(KeyboardLayouts.QWERTY, 0.3, habit)
            val tap = TypedTap('f', 0.4, 0.0)

            assertThat(experiment.decode(tap, active('f', 'g'), equalMass(), shifted, habit)).isEqualTo('f')
            assertThat(experiment.decode(TypedTap('f', 0.6, 0.0), active('f', 'g'), equalMass(), qwerty, KeyOffsets.NONE)).isEqualTo('g')
        }

        @Test
        fun `chaque mode et chaque tranche reçoit tous les mots de tous les utilisateurs`() {
            val result = run()

            val modes = LearningSource.entries.size + config.trainingWords.size
            assertThat(result.extreme).hasSize(modes * config.offsetScales.size * (config.buckets.size + 1))
            val total = result.extreme.filterKeys { it.startsWith("décalages ×1.0 | ${LearningSource.NONE.label} |") }.values.sumOf { it.words }
            assertThat(total).isEqualTo((config.users * config.streamWords).toLong())
        }

        @Test
        fun `la mesure est reproductible`() {
            val a = run()
            val b = run()

            assertThat(a.extreme.mapValues { it.value.wrongLetters to it.value.blocked }).isEqualTo(b.extreme.mapValues { it.value.wrongLetters to it.value.blocked })
        }

        @Test
        fun `un modèle exact fait moins de lettres fausses qu'aucun modèle quand les décalages sont grands`() {
            val big = Nc2Config(
                sentences = 150, unknownSentences = 0, sigmas = listOf(0.3), offsetSdX = 0.3, offsetSdY = 0.15, offsetScales = listOf(1.0), users = 6,
                streamWords = 150, buckets = emptyList(), trainingWords = emptyList(), threads = 1, transferCorrelation = 1.0,
            )
            val result = run(big, 1)
            fun wrong(source: LearningSource): Double = result.extreme.filterKeys { "| ${source.label} |" in it }.values.let { c -> c.sumOf { it.wrongLetters }.toDouble() / c.sumOf { it.letters } }

            assertThat(wrong(LearningSource.EXACT)).isLessThan(wrong(LearningSource.NONE))
            assertThat(wrong(LearningSource.TRANSFER)).isLessThan(wrong(LearningSource.NONE))
        }

        @Test
        fun `les voisines actives apprennent aussi quand les premières lettres seules ne suffisent pas`() {
            val result = run()

            assertThat(result.extreme.keys.any { LearningSource.NEIGHBOURS.label in it }).isTrue()
            assertThat(LearningExperiment.NEIGHBOUR_RADIUS).isEqualTo(1.5)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un corpus sans mot connu ne produit aucun résultat`() {
            val input = Nc2Fixtures.inputs()[0]
            val empty = nextglyph.tools.analysis.SpaceInput(
                nextglyph.tools.analysis.LanguageInput(input.input.language, input.input.lexicon, input.input.layout, listOf("Zzzz qqqq.")), null,
            )
            val result = NoisyExperiment(Language.FR, 0.3)

            LearningExperiment(config).run(empty, 0.3, result)

            assertThat(result.extreme).isEmpty()
        }

        @Test
        fun `une frappe sans lettre active proche renvoie quand même une lettre active`() {
            val letter = experiment.decode(TypedTap('q', 0.0, 0.0), active('p'), equalMass(), qwerty, KeyOffsets.NONE)

            assertThat(letter).isEqualTo('p')
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un noyau de un quart de touche décalé par l'habitude`() {
            val xs = DoubleArray(26)
            xs['f' - 'a'] = 0.25
            val habit = KeyOffsets(xs, DoubleArray(26))
            val shifted = TapLikelihood(KeyboardLayouts.QWERTY, 0.3, habit)

            assertThat(experiment.decode(TypedTap('f', 0.5, 0.0), active('f', 'g'), equalMass(), shifted, habit)).isEqualTo('f')
            assertThat(experiment.decode(TypedTap('f', 0.2, 0.0), active('f', 'g'), equalMass(), qwerty, KeyOffsets.NONE)).isEqualTo('f')
        }

        @Test
        fun `une seule tranche regroupe tous les mots`() {
            val one = Nc2Config(
                sentences = 150, unknownSentences = 0, sigmas = listOf(0.3), offsetScales = listOf(1.0), users = 1, streamWords = 20,
                buckets = emptyList(), trainingWords = emptyList(), threads = 1,
            )
            val result = run(one)

            assertThat(result.extreme.keys.all { it.endsWith("≥ 0 mots") }).isTrue()
            assertThat(result.extreme.values.all { it.words == 20L }).isTrue()
        }

        @Test
        fun `l'entraînement de un mot est compté dans son propre mode`() {
            val trained = Nc2Config(
                sentences = 150, unknownSentences = 0, sigmas = listOf(0.3), offsetScales = listOf(1.0), users = 1, streamWords = 10,
                buckets = emptyList(), trainingWords = listOf(1), threads = 1,
            )
            val result = run(trained)

            assertThat(result.extreme.keys.any { "entraînement de 1 mots" in it }).isTrue()
        }
    }
}
