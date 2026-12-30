package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyRow
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.ln

/** Vraisemblance des frappes du décodeur à canal bruité (issue #104, §10.4). */
class NoisyTapModelTest {

    private val model = NoisyTapModel(KeyboardLayouts.AZERTY, 0.30)
    private val none = TapSpatialModel.NONE

    @Nested
    inner class HappyPath {
        @Test
        fun `une frappe au centre de la touche voulue est la plus vraisemblable`() {
            val center = model.logLikelihood(TypedTap('o', 0.0, 0.0), 'o', 'o', none)

            assertThat(center).isCloseTo(-ln(0.30 * 0.30), within(1e-9))
            assertThat(model.logLikelihood(TypedTap('o', 0.0, 0.0), 'o', 'p', none)).isLessThan(center)
        }

        @Test
        fun `une frappe au bord de deux touches est aussi vraisemblable pour chacune`() {
            val tap = TypedTap('p', -0.5, 0.0)

            assertThat(model.logLikelihood(tap, 'p', 'o', none)).isCloseTo(model.logLikelihood(tap, 'p', 'p', none), within(1e-9))
        }

        @Test
        fun `le décalage appris déplace le centre de la touche voulue`() {
            val tap = TypedTap('o', 0.2, 0.0)
            val learned = object : TapSpatialModel {
                override fun offsetX(letter: Char): Float = if (letter == 'o') 0.2f else 0f
                override fun offsetY(letter: Char): Float = 0f
                override fun sigmaScaleX(letter: Char): Float = 1f
                override fun sigmaScaleY(letter: Char): Float = 1f
            }

            assertThat(model.logLikelihood(tap, 'o', 'o', learned)).isCloseTo(-ln(0.30 * 0.30), within(1e-6))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un écart-type nul ou infini est refusé`() {
            assertThatThrownBy { NoisyTapModel(KeyboardLayouts.AZERTY, 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyTapModel(KeyboardLayouts.AZERTY, Double.POSITIVE_INFINITY) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `sans position, seule la lettre tapée est vraisemblable`() {
            assertThat(model.logLikelihood(null, 'o', 'o', none)).isZero()
            assertThat(model.logLikelihood(null, 'o', 'p', none)).isEqualTo(NoisyTapModel.NO_TAP_MISMATCH)
        }

        @Test
        fun `un caractère voulu hors des lettres reçoit la pénalité`() {
            assertThat(model.logLikelihood(TypedTap('o', 0.0, 0.0), 'o', '\'', none)).isEqualTo(NoisyTapModel.NO_TAP_MISMATCH)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une lettre absente de la disposition est traitée comme une frappe sans position`() {
            val tap = TypedTap('é', 0.0, 0.0)

            assertThat(model.logLikelihood(tap, 'é', 'é', none)).isZero()
            assertThat(model.logLikelihood(tap, 'é', 'e', none)).isEqualTo(NoisyTapModel.NO_TAP_MISMATCH)
        }

        @Test
        fun `la vraisemblance part des centres et des largeurs de la disposition donnée`() {
            fun letter(label: String, width: Float) = Key(KeyKind.LETTER, label, width)
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(
                    // Retrait 0,5 puis a (1), b (2), z (3), une touche « q » qui n'est pas une lettre, et un second « a » ignoré.
                    KeyRow(listOf(letter("a", 1f), letter("b", 2f), letter("z", 3f), Key(KeyKind.CHARACTER, "q", 1f), letter("a", 2.5f)), 0.5f),
                    KeyRow(listOf(letter("c", 10f))),
                ),
            )
            val uneven = NoisyTapModel(layout, 0.30)
            val learned = object : TapSpatialModel {
                override fun offsetX(letter: Char): Float = 0.1f
                override fun offsetY(letter: Char): Float = -0.2f
                override fun sigmaScaleX(letter: Char): Float = 2f
                override fun sigmaScaleY(letter: Char): Float = 3f
            }
            // Centres et largeurs : a (1 ; 0) 1, b (2,5 ; 0) 2, z (5 ; 0) 3, c (5 ; 1) 10.
            val keys = mapOf('a' to Triple(1.0, 0.0, 1.0), 'b' to Triple(2.5, 0.0, 2.0), 'z' to Triple(5.0, 0.0, 3.0), 'c' to Triple(5.0, 1.0, 10.0))

            for ((typed, from) in keys) for ((intended, to) in keys) {
                val sx = 0.3 * to.third * 2
                val sy = 0.3 * 3
                val dx = (from.first + 0.25 * from.third - to.first - 0.1 * to.third) / sx
                val dy = (from.second + 0.1 - to.second + 0.2) / sy

                assertThat(uneven.logLikelihood(TypedTap(typed, 0.25, 0.1), typed, intended, learned))
                    .`as`("$typed lu $intended").isCloseTo(-(dx * dx + dy * dy) / 2 - ln(sx * sy), within(1e-6))
            }
            assertThat(uneven.logLikelihood(TypedTap('q', 0.0, 0.0), 'q', 'a', learned)).isEqualTo(NoisyTapModel.NO_TAP_MISMATCH)
            assertThat(uneven.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', 'q', learned)).isEqualTo(NoisyTapModel.NO_TAP_MISMATCH)
        }

        @Test
        fun `les lettres a et z ont une position, frappées comme voulues`() {
            val center = -ln(0.30 * 0.30)

            for (letter in "az") {
                assertThat(model.logLikelihood(TypedTap(letter, 0.0, 0.0), letter, letter, none)).`as`("$letter").isCloseTo(center, within(1e-9))
            }
        }

        @Test
        fun `une lettre voulue que la disposition ne porte pas est traitée comme une frappe sans position`() {
            val top = NoisyTapModel(KeyboardLayout(LayoutKind.AZERTY, KeyboardLayouts.AZERTY.rows.take(1)), 0.30)

            assertThat(top.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', 'q', none)).isEqualTo(NoisyTapModel.NO_TAP_MISMATCH)
            assertThat(top.logLikelihood(TypedTap('q', 0.0, 0.0), 'q', 'q', none)).isZero()
        }

        @Test
        fun `l'échelle apprise élargit la gaussienne de la touche voulue`() {
            val tap = TypedTap('p', 0.0, 0.0)
            val wide = object : TapSpatialModel {
                override fun offsetX(letter: Char): Float = 0f
                override fun offsetY(letter: Char): Float = 0f
                override fun sigmaScaleX(letter: Char): Float = if (letter == 'o') 2f else 1f
                override fun sigmaScaleY(letter: Char): Float = if (letter == 'o') 2f else 1f
            }

            assertThat(model.logLikelihood(tap, 'p', 'o', wide)).isGreaterThan(model.logLikelihood(tap, 'p', 'o', none))
        }
    }
}
