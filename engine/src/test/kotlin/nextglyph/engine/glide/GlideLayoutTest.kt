package nextglyph.engine.glide

import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyRow
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GlideLayoutTest {

    private fun geometry(layout: KeyboardLayout = KeyboardLayouts.QWERTY) = KeyboardGeometry.compute(layout, 1000f, 100f, 20f)

    /** La disposition [KeyboardLayouts.QWERTY] sous une rangée de chiffres. */
    private fun withDigits() = KeyboardLayout(
        LayoutKind.QWERTY,
        listOf(KeyRow((0..9).map { Key.character('0' + it) })) + KeyboardLayouts.QWERTY.rows,
    )

    @Nested
    inner class HappyPath {
        @Test
        fun `le chemin ignore apostrophe et trait d'union et fusionne les lettres répétées`() {
            assertThat(GlideLayout.keysOf("l'allee-")).containsExactly(11, 0, 11, 4)
            assertThat(GlideFixtures.layout.path("a'a")).containsExactly(GlideFixtures.centres.getValue('a'))
        }

        @Test
        fun `la touche apostrophe est gardée`() {
            val layout = GlideLayout(GlideFixtures.centres + ('\'' to Point(9.0, 3.0)))

            assertThat(layout.apostrophe).isEqualTo(Point(9.0, 3.0))
            assertThat(GlideFixtures.layout.apostrophe).isNull()
        }

        @Test
        fun `les centres d'une géométrie sont en unités de touche, rangées à 1,2`() {
            val layout = GlideLayout.of(geometry())!!

            assertThat(layout.letterCentres).hasSize(26)
            val rects = geometry().rows.flatten().associateBy { it.key.label }
            for (letter in 'a'..'z') {
                val rect = rects.getValue("$letter")
                val found = layout.centre(letter - 'a')
                assertThat(found.x).isCloseTo(rect.centerX / 100.0, offset(1e-6))
                assertThat(found.y).isCloseTo(0.6 + 1.2 * rect.rowIndex, offset(1e-6))
            }
            // Rangée 2 du QWERTY : retrait de 0,3 touche et lettres de 0,95.
            assertThat(layout.centre(0).x).isCloseTo(0.775, offset(1e-6))
        }

        @Test
        fun `un point en pixels suit la même conversion que les centres`() {
            val point = GlideLayout.converter(geometry())(250f, 170f)

            assertThat(point.x).isCloseTo(2.5, offset(1e-9))
            assertThat(point.y).isCloseTo(1.8, offset(1e-9))
        }

        @Test
        fun `une rangée au-dessus des lettres ne décale pas les unités`() {
            val above = geometry(withDigits())

            assertThat(GlideLayout.of(above)!!.centre('q' - 'a').y).isCloseTo(0.6, offset(1e-6))
            assertThat(GlideLayout.converter(above)(0f, 110f).y).isCloseTo(0.0, offset(1e-9))
            assertThat(GlideLayout.of(geometry(KeyboardLayouts.AZERTY))!!.centre(0).y).isCloseTo(0.6, offset(1e-6))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse une disposition incomplète`() {
            assertThatThrownBy { GlideLayout(GlideFixtures.centres - 'z') }.hasMessageContaining("z")
        }

        @Test
        fun `une géométrie sans toutes les lettres ne donne rien`() {
            val digits = KeyboardLayout(LayoutKind.QWERTY, listOf(KeyRow((0..9).map { Key.character('0' + it) })))

            assertThat(GlideLayout.of(geometry(digits))).isNull()
            assertThat(GlideLayout.converter(geometry(digits))(100f, -10f).y).isCloseTo(0.0, offset(1e-9))
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un mot sans lettre n'a pas de touche`() {
            assertThat(GlideLayout.keysOf("'-")).isEmpty()
        }

        @Test
        fun `une seule lettre manquante suffit à refuser la géométrie`() {
            val rows = KeyboardLayouts.QWERTY.rows.map { row ->
                KeyRow(row.keys.map { if (it.label == "m") Key.letter('é', it.restWidth) else it }, row.leadingInset)
            }

            assertThat(GlideLayout.of(geometry(KeyboardLayout(LayoutKind.QWERTY, rows)))).isNull()
        }
    }
}
