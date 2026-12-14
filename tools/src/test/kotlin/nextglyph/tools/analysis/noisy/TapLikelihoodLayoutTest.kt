package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyRow
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.ln

/** Dispositions artificielles : seules les touches lettre `a`–`z` comptent, la première occurrence d'une lettre gagne. */
class TapLikelihoodLayoutTest {

    private val sigma = 0.3

    /**
     * Rangée 0 (10 u) : `a` [0 ; 1,5[ (centre 0,75), caractère `b` (pas une lettre), `é`, `a` bis [4,5 ; 6[ (centre 5,25), `z` [6 ; 7,5[ (centre 6,75),
     * `` ` `` et `{` (juste avant `a` et juste après `z`) de 1,25 u. Les cinq premières touches font 1,5 u.
     */
    private val layout = KeyboardLayout(
        LayoutKind.QWERTY,
        listOf(
            KeyRow(
                listOf(
                    Key.letter('a', 1.5f), Key(KeyKind.CHARACTER, "b", 1.5f), Key.letter('é', 1.5f), Key.letter('a', 1.5f), Key.letter('z', 1.5f),
                    Key.letter('`', 1.25f), Key.letter('{', 1.25f),
                ),
            ),
        ),
    )
    private val likelihood = TapLikelihood(layout, sigma)

    private fun peak(width: Double = 1.5) = -ln(width * sigma * sigma)

    @Nested
    inner class HappyPath {
        @Test
        fun `la première touche d'une lettre fixe son centre`() {
            // Le doigt posé sur le centre du second a (dx = -1 sur z, soit x = 5,25) : pour la lettre voulue a, c'est 4,5 unités du centre 0,75.
            val tap = TypedTap('z', -1.0, 0.0)

            val value = likelihood.logLikelihood(tap, 'z', 'a')

            val expected = -((4.5 / (sigma * 1.5)).let { it * it }) / 2 + peak()
            assertThat(value).isCloseTo(expected, offset(1e-9))
        }

        @Test
        fun `la lettre z est une lettre de la disposition`() {
            assertThat(likelihood.logLikelihood(TypedTap('z', 0.0, 0.0), 'z', 'z')).isCloseTo(peak(), offset(1e-9))
        }

        @Test
        fun `la lettre a est une lettre de la disposition`() {
            assertThat(likelihood.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', 'a')).isCloseTo(peak(), offset(1e-9))
        }

        @Test
        fun `la largeur de la touche voulue règle l'écart type horizontal`() {
            // Frappe à 0,5 largeur de a, exprimée sur a : (0,5 × 1,5) / (σ × 1,5) = 0,5/σ.
            val value = likelihood.logLikelihood(TypedTap('a', 0.5, 0.0), 'a', 'a')

            assertThat(value).isCloseTo(-((0.5 / sigma).let { it * it }) / 2 + peak(), offset(1e-9))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une touche de caractère n'est pas une lettre voulue possible`() {
            assertThat(likelihood.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', 'b')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
        }

        @Test
        fun `une frappe sur une touche de caractère ne donne pas de densité`() {
            assertThat(likelihood.logLikelihood(TypedTap('b', 0.0, 0.0), 'b', 'a')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
            assertThat(likelihood.logLikelihood(TypedTap('b', 0.0, 0.0), 'b', 'b')).isEqualTo(0.0)
        }

        @Test
        fun `une lettre accentuée de la disposition n'est pas une lettre a à z`() {
            assertThat(likelihood.logLikelihood(TypedTap('é', 0.0, 0.0), 'é', 'é')).isEqualTo(0.0)
            assertThat(likelihood.logLikelihood(TypedTap('é', 0.0, 0.0), 'é', 'a')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
        }

        @Test
        fun `les caractères voisins de a et de z dans la table ne sont pas des lettres`() {
            assertThat(likelihood.logLikelihood(TypedTap('`', 0.0, 0.0), '`', '`')).isEqualTo(0.0)
            assertThat(likelihood.logLikelihood(TypedTap('{', 0.0, 0.0), '{', '{')).isEqualTo(0.0)
            assertThat(likelihood.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', '`')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
            assertThat(likelihood.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', '{')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
            assertThat(likelihood.logLikelihood(TypedTap('`', 0.0, 0.0), '`', 'a')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
            assertThat(likelihood.logLikelihood(TypedTap('{', 0.0, 0.0), '{', 'z')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
        }

        @Test
        fun `une lettre absente de la disposition vaut zéro si elle est la tapée et la pénalité sinon`() {
            assertThat(likelihood.logLikelihood(TypedTap('q', 0.0, 0.0), 'q', 'q')).isEqualTo(0.0)
            assertThat(likelihood.logLikelihood(TypedTap('q', 0.0, 0.0), 'q', 'a')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
            assertThat(likelihood.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', 'q')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un écart type juste au dessus de zéro est accepté`() {
            assertThat(TapLikelihood(layout, Double.MIN_VALUE)).isNotNull
        }

        @Test
        fun `une disposition sans lettre a à z donne partout zéro ou la pénalité`() {
            val empty = TapLikelihood(
                KeyboardLayout(LayoutKind.QWERTY, listOf(KeyRow(listOf(Key(KeyKind.SPACE, "", 10f))))), sigma,
            )

            assertThat(empty.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', 'a')).isEqualTo(0.0)
            assertThat(empty.logLikelihood(TypedTap('a', 0.0, 0.0), 'a', 'b')).isEqualTo(TapLikelihood.NO_TAP_MISMATCH)
        }

        @Test
        fun `le retrait d'une rangée décale les centres`() {
            val shifted = TapLikelihood(
                KeyboardLayout(LayoutKind.QWERTY, listOf(KeyRow(listOf(Key.letter('a', 1f), Key.letter('b', 1f), Key(KeyKind.SPACE, "", 6f)), leadingInset = 2f))), sigma,
            )

            // a centre 2,5 ; b centre 3,5 : une frappe sur a à dx = 1 est au centre de b.
            val value = shifted.logLikelihood(TypedTap('a', 1.0, 0.0), 'a', 'b')

            assertThat(value).isCloseTo(-ln(sigma * sigma), offset(1e-9))
        }

        @Test
        fun `la rangée donne l'ordonnée du centre`() {
            val rows = TapLikelihood(
                KeyboardLayout(LayoutKind.QWERTY, listOf(KeyRow(listOf(Key.letter('a', 1f), Key(KeyKind.SPACE, "", 9f))), KeyRow(listOf(Key.letter('b', 1f), Key(KeyKind.SPACE, "", 9f))))), sigma,
            )

            val value = rows.logLikelihood(TypedTap('a', 0.0, 1.0), 'a', 'b')

            assertThat(value).isCloseTo(-ln(sigma * sigma), offset(1e-9))
        }
    }
}
