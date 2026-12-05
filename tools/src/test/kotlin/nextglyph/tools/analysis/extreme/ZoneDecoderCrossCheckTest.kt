package nextglyph.tools.analysis.extreme

import nextglyph.engine.adapt.TapDecoderConfig
import nextglyph.engine.extreme.AlphabeticGrid
import nextglyph.engine.extreme.ExtremeDecoder
import nextglyph.engine.extreme.ExtremeDecoding
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** La simulation (`ZoneDecoder`, en cases) et le décodeur du clavier (`ExtremeDecoder`, en pixels) donnent les mêmes zones. */
class ZoneDecoderCrossCheckTest {

    private val layout = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)
    private val geometry = KeyboardGeometry.compute(layout, 360f, 38f, 0f)
    private val config = TapDecoderConfig()
    private val engine = ExtremeDecoder(layout, config)
    private val simulation = ZoneDecoder(ZoneConfig(config.sigma.toDouble(), config.lambda.toDouble(), config.minPrior.toDouble(), config.coreFraction.toDouble()))

    private fun mismatches(random: Random, points: Int, mask: Int, relative: DoubleArray): Int {
        val out = ExtremeDecoding()
        var wrong = 0
        repeat(points) {
            val x = random.nextDouble() * 9.0
            val y = random.nextDouble() * 3.0
            val expected = simulation.owner(x, y, mask, relative)
            engine.decode((x * 40).toFloat(), (y * 38).toFloat(), geometry, mask, relative, out)
            if (out.key?.label != AlphabeticGrid.CHARS[expected].toString()) wrong++
        }
        return wrong
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `toutes les lettres actives et poids égaux, mêmes zones`() {
            val relative = DoubleArray(AlphabeticGrid.SIZE) { 1.0 }

            assertThat(mismatches(Random(1), 5000, AlphabeticGrid.FULL_MASK, relative)).isZero()
        }

        @Test
        fun `ensembles actifs et poids aléatoires, mêmes zones`() {
            val random = Random(7)
            repeat(40) {
                var mask = random.nextInt(1, 1 shl AlphabeticGrid.SIZE) and AlphabeticGrid.FULL_MASK
                if (mask == 0) mask = 1
                val relative = DoubleArray(AlphabeticGrid.SIZE) { random.nextDouble() }

                assertThat(mismatches(random, 300, mask, relative)).isZero()
            }
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une seule lettre active reçoit toute la zone dans les deux décodeurs`() {
            val relative = DoubleArray(AlphabeticGrid.SIZE) { 1.0 }

            assertThat(mismatches(Random(3), 500, 1 shl AlphabeticGrid.indexOf('e'), relative)).isZero()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `poids nuls ramenés au plancher, mêmes zones`() {
            val relative = DoubleArray(AlphabeticGrid.SIZE) { 0.0 }

            assertThat(mismatches(Random(5), 2000, AlphabeticGrid.FULL_MASK, relative)).isZero()
        }
    }
}
