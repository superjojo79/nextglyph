package nextglyph.engine.extreme

import nextglyph.engine.adapt.TapDecoderConfig
import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeDecoderTest {

    private val layout = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)

    /** 360 px de large (40 px par case), 38 px par rangée, sans espacement : x en cases × 40, y en rangées × 38. */
    private val geometry = KeyboardGeometry.compute(layout, 360f, 38f, 0f)
    private val config = TapDecoderConfig()
    private val decoder = ExtremeDecoder(layout)
    private val out = ExtremeDecoding()
    private val flat = DoubleArray(AlphabeticGrid.SIZE) { 1.0 }

    private fun mask(letters: String): Int = letters.fold(0) { acc, c -> acc or (1 shl AlphabeticGrid.indexOf(c)) }

    private fun decode(x: Double, y: Double, mask: Int = AlphabeticGrid.FULL_MASK, relative: DoubleArray = flat): String? =
        if (decoder.decode((x * 40).toFloat(), (y * 38).toFloat(), geometry, mask, relative, out)) out.key?.label else null

    /** Modèle appris fictif : décale de ([dx], [dy]) cases la lettre [only], ou toutes les lettres si elle est omise. */
    private fun shifted(dx: Float, dy: Float, only: Char? = null) = object : TapSpatialModel {
        override fun offsetX(letter: Char) = if (only == null || letter == only) dx else 0f
        override fun offsetY(letter: Char) = if (only == null || letter == only) dy else 0f
        override fun sigmaScaleX(letter: Char) = 1f
        override fun sigmaScaleY(letter: Char) = 1f
    }

    private fun decodeWith(model: TapSpatialModel, x: Double, y: Double, mask: Int): String? =
        if (decoder.decode((x * 40).toFloat(), (y * 38).toFloat(), geometry, mask, flat, out, model)) out.key?.label else null

    @Nested
    inner class HappyPath {
        @Test
        fun `le décalage appris déplace la frontière entre deux lettres vers la lettre décalée`() {
            // Sans modèle, la frontière entre a (0,5) et b (1,5) est à 1,0 ; avec b décalée de 0,2 case, elle passe à 1,1.
            assertThat(decodeWith(TapSpatialModel.NONE, 1.05, 0.5, mask("ab"))).isEqualTo("b")
            assertThat(decodeWith(shifted(0.2f, 0f, 'b'), 1.05, 0.5, mask("ab"))).isEqualTo("a")
            assertThat(decodeWith(shifted(0.2f, 0f, 'b'), 1.15, 0.5, mask("ab"))).isEqualTo("b")
        }

        @Test
        fun `le décalage vertical appris déplace la frontière entre deux rangées`() {
            assertThat(decodeWith(TapSpatialModel.NONE, 0.5, 1.05, mask("aj"))).isEqualTo("j")
            assertThat(decodeWith(shifted(0f, 0.3f, 'a'), 0.5, 1.05, mask("aj"))).isEqualTo("a")
        }

        @Test
        fun `le noyau reste celui de la case visible malgré le décalage`() {
            assertThat(decodeWith(shifted(0.4f, 0.4f), 0.5, 0.5, mask("ab"))).isEqualTo("a")
            assertThat(out.decision).isEqualTo(ExtremeDecision.CORE)
        }

        @Test
        fun `un modèle vide donne le même résultat que sans modèle`() {
            for (x in listOf(0.2, 0.9, 1.3, 2.7)) {
                assertThat(decodeWith(shifted(0f, 0f), x, 0.5, mask("abc"))).isEqualTo(decodeWith(TapSpatialModel.NONE, x, 0.5, mask("abc")))
            }
        }
        @Test
        fun `la frontière entre deux lettres suit la formule du diagramme de puissance`() {
            // Frontière horizontale entre a (poids 1) et b (poids au plancher) : x = 1 + σ² · λ · |ln plancher|.
            val relative = DoubleArray(AlphabeticGrid.SIZE) { 0.0 }
            relative[0] = 1.0
            val boundary = 1.0 + config.sigma * config.sigma * config.lambda * -kotlin.math.ln(config.minPrior.toDouble())

            assertThat(decode(boundary - 0.01, 0.5, mask("ab"), relative)).isEqualTo("a")
            assertThat(decode(boundary + 0.01, 0.5, mask("ab"), relative)).isEqualTo("b")
        }

        @Test
        fun `la frontière verticale suit la même formule`() {
            val relative = DoubleArray(AlphabeticGrid.SIZE) { 0.0 }
            relative[0] = 1.0
            val boundary = 1.0 + config.sigma * config.sigma * config.lambda * -kotlin.math.ln(config.minPrior.toDouble())

            assertThat(decode(0.5, boundary - 0.01, mask("aj"), relative)).isEqualTo("a")
            assertThat(decode(0.5, boundary + 0.01, mask("aj"), relative)).isEqualTo("j")
        }

        @Test
        fun `le décodage de la rangée de fonctions et du noyau retourne vrai`() {
            assertThat(decoder.decode(180f, 38f * 3 + 10f, geometry, mask("a"), flat, out)).isTrue()
            assertThat(decoder.decode(20f, 19f, geometry, mask("a"), flat, out)).isTrue()
            assertThat(decoder.decode(200f, 19f, geometry, mask("a"), flat, out)).isTrue()
        }

        @Test
        fun `un tap hors du clavier efface le résultat précédent`() {
            decode(0.5, 0.5)
            decoder.decode(-5f, 10f, geometry, mask("a"), flat, out)

            assertThat(out.key).isNull()
            assertThat(out.redistributed).isFalse()
        }

        @Test
        fun `un tap au centre d'une lettre active donne cette lettre`() {
            assertThat(decode(0.5, 0.5)).isEqualTo("a")
            assertThat(out.decision).isEqualTo(ExtremeDecision.CORE)
            assertThat(out.redistributed).isFalse()
        }

        @Test
        fun `un tap sur la rangée de fonctions donne la touche touchée`() {
            decoder.decode(180f, 38f * 3 + 10f, geometry, mask("a"), flat, out)

            assertThat(out.key?.kind).isEqualTo(KeyKind.SPACE)
            assertThat(out.decision).isEqualTo(ExtremeDecision.FUNCTION_KEY)
        }

        @Test
        fun `un tap dans une case inactive va à la lettre active la plus proche`() {
            assertThat(decode(1.4, 0.5, mask("ac"))).isEqualTo("a")
            assertThat(out.redistributed).isTrue()
            assertThat(decode(1.6, 0.5, mask("ac"))).isEqualTo("c")
        }

        @Test
        fun `une seule lettre active reçoit toute la zone`() {
            for (x in listOf(0.2, 4.5, 8.8)) for (y in listOf(0.1, 1.5, 2.9)) assertThat(decode(x, y, mask("e"))).isEqualTo("e")
        }

        @Test
        fun `une lettre plus probable gagne du terrain sur la frontière`() {
            val relative = DoubleArray(AlphabeticGrid.SIZE) { 1.0 }
            relative[AlphabeticGrid.indexOf('c')] = 0.05
            val active = mask("ac")

            assertThat(decode(1.0, 0.5, active, relative)).isEqualTo("a")
            assertThat(decode(1.0, 0.5, active, flat)).isIn("a", "c")
            assertThat(decode(1.45, 0.5, active, relative)).isEqualTo("a")
        }

        @Test
        fun `le résultat est réutilisable après un tap hors clavier`() {
            decoder.decode(-5f, 10f, geometry, mask("a"), flat, out)

            assertThat(out.key).isNull()
            assertThat(out.rowIndex).isEqualTo(-1)
            assertThat(out.keyIndex).isEqualTo(-1)
            assertThat(decode(0.5, 0.5)).isEqualTo("a")
            assertThat(out.rowIndex).isZero()
            assertThat(out.keyIndex).isZero()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `l'apostrophe n'est jamais décalée par le modèle`() {
            // z (7,5) décalée à 7,8 ; ' (8,5) reste en place : le point 8,2 est plus proche de '.
            assertThat(decodeWith(shifted(0.3f, 0f), 8.2, 2.5, mask("z'"))).isEqualTo("'")
        }

        @Test
        fun `un tap hors du clavier ne donne rien`() {
            assertThat(decoder.decode(-1f, -1f, geometry, AlphabeticGrid.FULL_MASK, flat, out)).isFalse()
            assertThat(decoder.decode(1000f, 10f, geometry, AlphabeticGrid.FULL_MASK, flat, out)).isFalse()
        }

        @Test
        fun `un masque vide ou hors grille est refusé`() {
            assertThatThrownBy { decode(0.5, 0.5, 0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { decode(0.5, 0.5, 1 shl 27) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `des poids de mauvaise taille sont refusés`() {
            assertThatThrownBy { decode(0.5, 0.5, relative = DoubleArray(26)) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une géométrie d'une autre disposition est refusée`() {
            val other = KeyboardGeometry.compute(ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY), 360f, 38f, 0f)

            assertThatThrownBy { decoder.decode(10f, 10f, other, AlphabeticGrid.FULL_MASK, flat, out) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le bord exact du noyau, en largeur et en hauteur, est dans le noyau`() {
            decoder.decode(30f, 19f, geometry, mask("ab"), flat, out)
            assertThat(out.decision).isEqualTo(ExtremeDecision.CORE)
            decoder.decode(20f, 28.5f, geometry, mask("ab"), flat, out)
            assertThat(out.decision).isEqualTo(ExtremeDecision.CORE)
            decoder.decode(31f, 19f, geometry, mask("ab"), flat, out)
            assertThat(out.decision).isEqualTo(ExtremeDecision.ZONE)
            decoder.decode(20f, 29f, geometry, mask("ab"), flat, out)
            assertThat(out.decision).isEqualTo(ExtremeDecision.ZONE)
        }

        @Test
        fun `à égalité exacte de score, la case touchée l'emporte sur la première lettre`() {
            val noCore = ExtremeDecoder(layout, TapDecoderConfig(coreFraction = 0f))

            noCore.decode(40f, 19f, geometry, mask("ab"), flat, out)

            assertThat(out.key?.label).isEqualTo("b")
            assertThat(out.redistributed).isFalse()
        }

        @Test
        fun `le bord du noyau appartient au noyau et juste au-delà la zone décide`() {
            val inside = 0.5 + 0.25 * 0.999
            assertThat(decode(inside, 0.5, mask("ab"))).isEqualTo("a")
            assertThat(out.decision).isEqualTo(ExtremeDecision.CORE)

            decode(0.5 + 0.25 * 1.2, 0.5, mask("ab"))
            assertThat(out.decision).isEqualTo(ExtremeDecision.ZONE)
        }

        @Test
        fun `sans noyau, un tap au centre passe par la zone`() {
            val noCore = ExtremeDecoder(layout, TapDecoderConfig(coreFraction = 0f))

            noCore.decoder(0.5, 0.5)

            assertThat(out.decision).isEqualTo(ExtremeDecision.ZONE)
            assertThat(out.key?.label).isEqualTo("a")
        }

        @Test
        fun `à score égal la case touchée l'emporte`() {
            val sigmaOnly = ExtremeDecoder(layout, TapDecoderConfig(coreFraction = 0f))

            // Frontière entre a et b (x = 1 case), poids égaux : la case touchée l'emporte des deux côtés.
            sigmaOnly.decoder(0.999, 0.5)
            assertThat(out.key?.label).isEqualTo("a")
            sigmaOnly.decoder(1.001, 0.5)
            assertThat(out.key?.label).isEqualTo("b")
        }

        @Test
        fun `le plancher de r empêche un poids nul d'annuler une lettre active`() {
            val relative = DoubleArray(AlphabeticGrid.SIZE) { 0.0 }

            assertThat(decode(0.5, 0.5, mask("ab"), relative)).isEqualTo("a")
            assertThat(decode(1.5, 0.5, mask("ab"), relative)).isEqualTo("b")
        }

        @Test
        fun `un tap sur un emplacement vide est redistribué`() {
            val classic = ExtremeLayouts.of(ExtremeLayoutKind.CLASSIC, LayoutKind.QWERTY)
            val geo = KeyboardGeometry.compute(classic, 360f, 38f, 0f)
            val empty = (0 until 3).flatMap { r -> classic.rows[r].keys.indices.map { r to it } }
                .firstOrNull { (r, k) -> classic.rows[r].keys[k].kind == KeyKind.EMPTY }

            if (empty != null) {
                val rect = geo.rows[empty.first][empty.second]
                ExtremeDecoder(classic).decode(rect.centerX, rect.centerY, geo, AlphabeticGrid.FULL_MASK, flat, out)

                assertThat(out.key?.kind).isNotEqualTo(KeyKind.EMPTY)
                assertThat(out.redistributed).isTrue()
            }
        }
    }

    private fun ExtremeDecoder.decoder(x: Double, y: Double) {
        decode((x * 40).toFloat(), (y * 38).toFloat(), geometry, mask("abcdefghijklmnopqrstuvwxyz'"), flat, out)
    }
}
