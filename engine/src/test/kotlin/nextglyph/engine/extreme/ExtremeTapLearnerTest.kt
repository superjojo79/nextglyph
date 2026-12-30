package nextglyph.engine.extreme

import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.learn.SpatialModel
import nextglyph.engine.predict.FieldProfile
import nextglyph.engine.predict.PredictionSettings
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeTapLearnerTest {

    private val layout = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)

    /** 40 px par case, 38 px par rangée : le centre de `a` est (20 ; 19), celui de `b` (60 ; 19). */
    private val cells = ExtremeCells(KeyboardGeometry.compute(layout, 360f, 38f, 0f))
    private val settings = PredictionSettings()
    private val model = SpatialModel()
    private val learner = ExtremeTapLearner()

    private fun centerX(letter: Char): Float = (AlphabeticGrid.column(AlphabeticGrid.indexOf(letter)) + 0.5f) * 40f

    private fun centerY(letter: Char): Float = (AlphabeticGrid.row(AlphabeticGrid.indexOf(letter)) + 0.5f) * 38f

    /** Frappe visant [letter] avec un décalage de ([dx], [dy]) cases ; décodée comme [decoded] (par défaut la même lettre). */
    private fun stage(letter: Char, dx: Float = 0f, dy: Float = 0f, decoded: Char = letter, informative: Boolean = true) =
        learner.stage(cells, centerX(letter) + dx * 40f, centerY(letter) + dy * 38f, decoded, informative)

    @Nested
    inner class HappyPath {
        @Test
        fun `une frappe informative décalée est apprise sous la lettre du mot validé`() {
            stage('a', dx = 0.2f)
            stage('b', dx = 0.2f)

            val kept = learner.confirm("ab", model, settings)

            assertThat(kept).isEqualTo(2)
            assertThat(model.sampleCount('a')).isEqualTo(1)
            assertThat(model.sampleCount('b')).isEqualTo(1)
            assertThat(model.offsetX('a')).isPositive()
            assertThat(learner.size).isZero()
        }

        @Test
        fun `l'étiquette est la lettre du mot validé, pas la lettre décodée`() {
            // Visait `a`, décodée `b` (proche) : le mot validé dit `a`.
            learner.stage(cells, centerX('a') + 0.45f * 40f, centerY('a'), 'b', true)

            val kept = learner.confirm("a", model, settings)

            assertThat(kept).isEqualTo(1)
            assertThat(model.sampleCount('a')).isEqualTo(1)
            assertThat(model.sampleCount('b')).isZero()
            assertThat(model.offsetX('a')).isPositive()
        }

        @Test
        fun `les frappes non informatives gardent leur place mais ne sont pas apprises`() {
            stage('c', informative = false)
            stage('a', dy = 0.1f)
            stage('t', informative = false)

            val kept = learner.confirm("cat", model, settings)

            assertThat(kept).isEqualTo(1)
            assertThat(model.sampleCount('a')).isEqualTo(1)
            assertThat(model.sampleCount('c')).isZero()
        }

        @Test
        fun `la majuscule du mot validé ne change rien`() {
            stage('a')

            assertThat(learner.confirm("A", model, settings)).isEqualTo(1)
        }

        @Test
        fun `effacer une lettre retire sa frappe et le mot suivant reste aligné`() {
            stage('a')
            stage('z', dx = 0.3f)
            assertThat(learner.discardLast()).isTrue()
            stage('b')

            assertThat(learner.confirm("ab", model, settings)).isEqualTo(2)
            assertThat(model.sampleCount('z')).isZero()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un mot de longueur différente du nombre de frappes n'apprend rien et vide l'attente`() {
            stage('a')
            stage('b')

            assertThat(learner.confirm("abc", model, settings)).isZero()
            assertThat(learner.size).isZero()
            assertThat(model.isEmpty).isTrue()
        }

        @Test
        fun `un mot sans frappe n'apprend rien`() {
            assertThat(learner.confirm("a", model, settings)).isZero()
            assertThat(learner.confirm("", model, settings)).isZero()
        }

        @Test
        fun `un mot qui diffère de plus de deux lettres de ce qui a été décodé est écarté`() {
            stage('a', decoded = 'b')
            stage('b', decoded = 'c')
            stage('c', decoded = 'd')

            assertThat(learner.confirm("abc", model, settings)).isZero()
            assertThat(model.isEmpty).isTrue()
        }

        @Test
        fun `les lettres accentuées, l'apostrophe et le trait d'union ne sont pas apprises`() {
            stage('e')
            stage('t')
            learner.stage(cells, centerX('e'), centerY('e'), 'e', true)

            assertThat(learner.confirm("été", model, settings)).isEqualTo(1)
            assertThat(model.sampleCount('t')).isEqualTo(1)
            assertThat(model.sampleCount('e')).isZero()
            stage('c')
            stage('\'')
            stage('e')

            assertThat(learner.confirm("c'e", model, settings)).isEqualTo(2)
            stage('a')
            stage('b')

            assertThat(learner.confirm("a-", model, settings)).isEqualTo(1)
        }

        @Test
        fun `une frappe à plus d'une demi-case de la lettre du mot est ignorée par le modèle`() {
            learner.stage(cells, centerX('a') + 0.8f * 40f, centerY('a'), 'b', true)

            assertThat(learner.confirm("a", model, settings)).isZero()
            assertThat(model.isEmpty).isTrue()
        }

        @Test
        fun `rien n'est appris là où l'apprentissage est interdit`() {
            stage('a')

            assertThat(learner.confirm("a", model, PredictionSettings(profile = FieldProfile.NUMERIC))).isZero()
            stage('a')

            assertThat(learner.confirm("a", model, PredictionSettings(incognito = true))).isZero()
            assertThat(model.isEmpty).isTrue()
        }

        @Test
        fun `un point non fini n'est jamais appris`() {
            learner.stage(cells, Float.NaN, 10f, 'a', true)
            learner.stage(cells, 10f, Float.POSITIVE_INFINITY, 'b', true)

            assertThat(learner.confirm("ab", model, settings)).isZero()
            assertThat(model.isEmpty).isTrue()
        }

        @Test
        fun `un mot annulé n'apprend rien`() {
            stage('a')
            learner.discardStaged()

            assertThat(learner.size).isZero()
            assertThat(learner.confirm("a", model, settings)).isZero()
        }

        @Test
        fun `effacer sans frappe en attente est sans effet`() {
            assertThat(learner.discardLast()).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une lettre qui a atteint le nombre maximal d'échantillons n'en reçoit plus`() {
            stage('a')
            stage('a')
            stage('b')

            assertThat(learner.confirm("aab", model, settings, maxSamples = 1)).isEqualTo(2)
            assertThat(model.sampleCount('a')).isEqualTo(1)
            stage('a')
            assertThat(learner.confirm("a", model, settings, maxSamples = 1)).isZero()
            assertThat(learner.size).isZero()
        }

        @Test
        fun `deux lettres qui diffèrent sont acceptées, trois ne le sont plus`() {
            stage('a', decoded = 'b')
            stage('b', decoded = 'c')
            stage('c')

            assertThat(learner.confirm("abc", model, settings)).isEqualTo(3)
            stage('a', decoded = 'b')
            stage('b', decoded = 'c')
            stage('c', decoded = 'd')

            assertThat(learner.confirm("abc", model, settings)).isZero()
        }

        @Test
        fun `un mot de 64 lettres est appris, de 65 il ne l'est pas`() {
            repeat(ExtremeTapLearner.MAX_STAGED) { stage('a') }
            val kept = learner.confirm("a".repeat(ExtremeTapLearner.MAX_STAGED), SpatialModel(), settings)
            repeat(ExtremeTapLearner.MAX_STAGED + 1) { stage('a') }

            assertThat(kept).isEqualTo(ExtremeTapLearner.MAX_STAGED)
            assertThat(learner.size).isEqualTo(ExtremeTapLearner.MAX_STAGED)
            assertThat(learner.confirm("a".repeat(ExtremeTapLearner.MAX_STAGED + 1), model, settings)).isZero()
            assertThat(model.isEmpty).isTrue()
        }

        @Test
        fun `une frappe à une demi-case exactement est retenue`() {
            learner.stage(cells, centerX('a') + 0.5f * 40f, centerY('a'), 'b', true)

            assertThat(learner.confirm("a", model, settings)).isEqualTo(1)
        }

        @Test
        fun `la perte d'une frappe par débordement ne contamine pas le mot suivant`() {
            repeat(ExtremeTapLearner.MAX_STAGED + 1) { stage('a') }
            learner.confirm("a", model, settings)
            stage('b')

            assertThat(learner.confirm("b", model, settings)).isEqualTo(1)
        }
    }
}
