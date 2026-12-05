package nextglyph.engine.extreme

import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyRow
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeLayoutsTest {

    private fun letters(layout: KeyboardLayout, row: Int): String =
        layout.rows[row].keys.filter { it.kind == KeyKind.LETTER || it.kind == KeyKind.CONTEXT_SIGN }.joinToString("") { it.label }

    @Nested
    inner class HappyPath {
        @Test
        fun `la disposition alphabétique est une grille de 3 sur 9`() {
            val layout = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)

            assertThat(layout.rows).hasSize(4)
            assertThat(letters(layout, 0)).isEqualTo("abcdefghi")
            assertThat(letters(layout, 1)).isEqualTo("jklmnopqr")
            assertThat(letters(layout, 2)).isEqualTo("stuvwxyz'")
        }

        @Test
        fun `la rangée de fonctions porte symboles, ✦, espace, entrée et effacement`() {
            for (kind in ExtremeLayoutKind.entries) {
                val kinds = ExtremeLayouts.of(kind, LayoutKind.AZERTY).rows[3].keys.map { it.kind }

                assertThat(kinds).containsExactly(KeyKind.SYMBOLS, KeyKind.FREE, KeyKind.SPACE, KeyKind.ENTER, KeyKind.BACKSPACE)
            }
        }

        @Test
        fun `la disposition classique garde les lettres de l'AZERTY à leur place`() {
            val layout = ExtremeLayouts.of(ExtremeLayoutKind.CLASSIC, LayoutKind.AZERTY)
            val source = KeyboardLayouts.AZERTY

            assertThat(letters(layout, 0)).isEqualTo("azertyuiop")
            assertThat(letters(layout, 1)).isEqualTo("qsdfghjklm")
            assertThat(letters(layout, 2)).isEqualTo("wxcvbn'")
            for (r in 0 until 2) assertThat(layout.rows[r].restWidths).isEqualTo(source.rows[r].restWidths.take(layout.rows[r].keys.size))
            assertThat(layout.rows[1].leadingInset).isEqualTo(source.rows[1].leadingInset)
        }

        @Test
        fun `la disposition classique garde les lettres du QWERTY à leur place`() {
            val layout = ExtremeLayouts.of(ExtremeLayoutKind.CLASSIC, LayoutKind.QWERTY)

            assertThat(letters(layout, 0)).isEqualTo("qwertyuiop")
            assertThat(letters(layout, 1)).isEqualTo("asdfghjkl")
            assertThat(letters(layout, 2)).isEqualTo("zxcvbnm'")
        }

        @Test
        fun `chaque disposition porte les 27 caractères une fois`() {
            for (kind in ExtremeLayoutKind.entries) {
                for (base in LayoutKind.entries) {
                    val layout = ExtremeLayouts.of(kind, base)
                    val chars = (0 until 3).flatMap { r -> layout.rows[r].keys }.filter { it.kind != KeyKind.EMPTY }.map { it.label }

                    assertThat(chars).containsExactlyInAnyOrderElementsOf(AlphabeticGrid.CHARS.map { it.toString() })
                    assertThat(layout.kind).isEqualTo(base)
                }
            }
        }

        @Test
        fun `l'apostrophe est une touche de caractère`() {
            val layout = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.QWERTY)

            assertThat(layout.rows[2].keys.last().kind).isEqualTo(KeyKind.CONTEXT_SIGN)
        }

        @Test
        fun `l'index à plat de la zone retrouve chaque case`() {
            val zone = ExtremeZone(ExtremeLayouts.of(ExtremeLayoutKind.CLASSIC, LayoutKind.AZERTY))

            for (g in 0 until AlphabeticGrid.SIZE) {
                val flat = zone.flatOfGrid[g]
                assertThat(zone.grid[flat]).isEqualTo(g)
                assertThat(zone.flat(zone.row[flat], zone.keyIndex[flat])).isEqualTo(flat)
            }
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une disposition ordinaire n'est pas une disposition extrême`() {
            assertThatThrownBy { ExtremeZone(KeyboardLayouts.AZERTY) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une disposition sans touche ✦ est refusée`() {
            val base = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)
            val noFree = KeyboardLayout(LayoutKind.AZERTY, base.rows.take(3) + KeyRow(listOf(Key(KeyKind.SPACE, "", 10f))))

            assertThatThrownBy { ExtremeZone(noFree) }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("✦")
        }

        @Test
        fun `une disposition aux lettres manquantes est refusée`() {
            val base = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)
            val short = KeyboardLayout(LayoutKind.AZERTY, listOf(base.rows[0], base.rows[1], base.rows[1], base.rows[3]))

            assertThatThrownBy { ExtremeZone(short) }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("27")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les rangées font toutes 10 u`() {
            for (kind in ExtremeLayoutKind.entries) {
                for (base in LayoutKind.entries) {
                    for (row in ExtremeLayouts.of(kind, base).rows) assertThat(row.restUnits).isBetween(9.99f, 10.01f)
                }
            }
        }

        @Test
        fun `la disposition classique complète les rangées courtes par un emplacement vide`() {
            val layout = ExtremeLayouts.of(ExtremeLayoutKind.CLASSIC, LayoutKind.QWERTY)

            assertThat(layout.rows[1].keys.any { it.kind == KeyKind.EMPTY } || layout.rows[1].leadingInset > 0f).isTrue()
            assertThat(layout.rows[2].keys.count { it.kind == KeyKind.EMPTY }).isLessThanOrEqualTo(1)
        }

        @Test
        fun `les constantes décrivent trois rangées de lettres et une de fonctions`() {
            assertThat(ExtremeLayouts.LETTER_ROWS).isEqualTo(3)
            assertThat(ExtremeLayouts.ROWS).isEqualTo(4)
            assertThat(ExtremeLayouts.FUNCTION_ROW).isEqualTo(3)
        }
    }
}
