package nextglyph.engine.extreme

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class AlphabeticGridTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `la grille est faite de trois rangées de neuf cases dans l'ordre alphabétique`() {
            assertThat(AlphabeticGrid.SIZE).isEqualTo(27)
            assertThat(AlphabeticGrid.COLUMNS).isEqualTo(9)
            assertThat(AlphabeticGrid.ROWS).isEqualTo(3)
            assertThat(AlphabeticGrid.CHARS).isEqualTo("abcdefghijklmnopqrstuvwxyz'")
            assertThat(AlphabeticGrid.indexOf('a')).isEqualTo(0)
            assertThat(AlphabeticGrid.indexOf('i')).isEqualTo(8)
            assertThat(AlphabeticGrid.indexOf('j')).isEqualTo(9)
            assertThat(AlphabeticGrid.indexOf('\'')).isEqualTo(26)
        }

        @Test
        fun `la colonne, la rangée et le centre d'une case se déduisent de son index`() {
            val k = AlphabeticGrid.indexOf('k')

            assertThat(AlphabeticGrid.column(k)).isEqualTo(1)
            assertThat(AlphabeticGrid.row(k)).isEqualTo(1)
            assertThat(AlphabeticGrid.centerX(k)).isEqualTo(1.5)
            assertThat(AlphabeticGrid.centerY(k)).isEqualTo(1.5)
            assertThat(AlphabeticGrid.centerY(AlphabeticGrid.indexOf('s'))).isEqualTo(2.5)
        }

        @Test
        fun `le masque plein active les 27 lettres`() {
            assertThat(Integer.bitCount(AlphabeticGrid.FULL_MASK)).isEqualTo(27)
            assertThat((0 until 27).all { AlphabeticGrid.isActive(AlphabeticGrid.FULL_MASK, it) }).isTrue()
        }

        @Test
        fun `une case de 40 sur 38 dp est prévue pour un écran de 360 dp`() {
            assertThat(AlphabeticGrid.CELL_WIDTH_DP).isEqualTo(40.0)
            assertThat(AlphabeticGrid.CELL_HEIGHT_DP).isEqualTo(38.0)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un caractère qui n'est pas une case n'a pas d'index`() {
            assertThat(AlphabeticGrid.indexOf('-')).isEqualTo(-1)
            assertThat(AlphabeticGrid.indexOf('é')).isEqualTo(-1)
            assertThat(AlphabeticGrid.indexOf('A')).isEqualTo(-1)
            assertThat(AlphabeticGrid.indexOf('1')).isEqualTo(-1)
        }

        @Test
        fun `un masque vide n'active aucune lettre`() {
            assertThat((0 until 27).any { AlphabeticGrid.isActive(0, it) }).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la première et la dernière case sont aux coins de la grille`() {
            assertThat(AlphabeticGrid.centerX(0)).isEqualTo(0.5)
            assertThat(AlphabeticGrid.centerY(0)).isEqualTo(0.5)
            assertThat(AlphabeticGrid.centerX(26)).isEqualTo(8.5)
            assertThat(AlphabeticGrid.centerY(26)).isEqualTo(2.5)
        }

        @Test
        fun `un seul bit actif n'active que sa lettre`() {
            val mask = 1 shl AlphabeticGrid.indexOf('z')

            assertThat(AlphabeticGrid.isActive(mask, AlphabeticGrid.indexOf('z'))).isTrue()
            assertThat(AlphabeticGrid.isActive(mask, AlphabeticGrid.indexOf('y'))).isFalse()
            assertThat(AlphabeticGrid.isActive(mask, AlphabeticGrid.indexOf('\''))).isFalse()
        }
    }
}
