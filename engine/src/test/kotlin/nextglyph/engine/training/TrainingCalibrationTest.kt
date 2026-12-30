package nextglyph.engine.training

import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.learn.SpatialModel
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class TrainingCalibrationTest {

    private val cells = KeyCells(KeyboardGeometry.compute(KeyboardLayouts.AZERTY, 360f, 52f))
    private val model = SpatialModel()

    /** Frappe à +0,3 touche à droite du centre de [aim], décodée [decoded]. */
    private fun tap(aim: Char, decoded: Char = aim, informative: Boolean = true): TrainingTap {
        val rect = cells.geometry.rows.flatten().first { it.key.label == aim.toString() }
        return TrainingTap(cells, rect.centerX + rect.width * 0.3f, rect.centerY, decoded, informative)
    }

    private fun word(expected: String, taps: List<TrainingTap?> = expected.map { tap(it) }) = CalibrationWord(expected, taps)

    @Nested
    inner class HappyPath {
        @Test
        fun `un mot bien tapé calibre chacune de ses lettres`() {
            assertThat(TrainingCalibration.apply(listOf(word("sol")), model)).isEqualTo(3)

            assertThat(model.sampleCount('s')).isEqualTo(1)
            assertThat(model.offsetX('s')).isPositive()
        }

        @Test
        fun `l'étiquette est la lettre attendue, pas la lettre décodée`() {
            val missed = word("sol", listOf(tap('s'), tap('o', decoded = 'p'), tap('l')))

            assertThat(TrainingCalibration.apply(listOf(missed), model)).isEqualTo(3)

            assertThat(model.sampleCount('o')).isEqualTo(1)
            assertThat(model.sampleCount('p')).isZero()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un mot trop différent n'apprend rien`() {
            val wrong = word("sol", listOf(tap('s', 'q'), tap('o', 'p'), tap('l', 'm')))

            assertThat(TrainingCalibration.apply(listOf(wrong), model)).isZero()
        }

        @Test
        fun `les frappes non informatives et les mots sans aucune frappe n'apprennent rien`() {
            val silent = word("sol", "sol".map { tap(it, informative = false) })
            val untapped = word("sol", listOf(null, null, null))

            assertThat(TrainingCalibration.apply(listOf(silent, untapped), model)).isZero()
            assertThat(model.sampleCount('s')).isZero()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une lettre sans frappe n'empêche pas d'apprendre les autres`() {
            val partial = word("sol", listOf(null, tap('o'), tap('l')))

            assertThat(TrainingCalibration.apply(listOf(partial), model)).isEqualTo(2)
            assertThat(model.sampleCount('s')).isZero()
        }

        @Test
        fun `une lettre répétée ne dépasse pas le plafond dans un même mot`() {
            assertThat(TrainingCalibration.apply(listOf(word("aaaa")), model, maxSamples = 3)).isEqualTo(3)
            assertThat(model.sampleCount('a')).isEqualTo(3)
        }

        @Test
        fun `un plafond nul ou une liste vide ne changent rien`() {
            assertThat(TrainingCalibration.apply(listOf(word("sol")), model, maxSamples = 0)).isZero()
            assertThat(TrainingCalibration.apply(emptyList(), model)).isZero()
            assertThat(model.sampleCount('s')).isZero()
        }
    }
}
