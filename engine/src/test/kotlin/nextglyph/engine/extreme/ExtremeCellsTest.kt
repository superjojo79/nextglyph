package nextglyph.engine.extreme

import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeCellsTest {

    private val layout = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)

    /** 360 px de large (40 px par case), 38 px par rangée, sans espacement. */
    private val cells = ExtremeCells(KeyboardGeometry.compute(layout, 360f, 38f, 0f))

    private fun mask(letters: String): Int = letters.fold(0) { acc, c -> acc or (1 shl AlphabeticGrid.indexOf(c)) }

    @Nested
    inner class HappyPath {
        @Test
        fun `une frappe au centre de la case est à zéro`() {
            val offset = cells.offsetOf('b', 60f, 19f)!!

            assertThat(offset.dx).isCloseTo(0.0, Offset.offset(1e-6))
            assertThat(offset.dy).isCloseTo(0.0, Offset.offset(1e-6))
        }

        @Test
        fun `la même frappe est exprimée par rapport à la case de n'importe quelle lettre`() {
            // Centre de `a` (20 ; 19) : une case à gauche de `b`.
            val offset = cells.offsetOf('b', 20f, 19f)!!
            val below = cells.offsetOf('j', 20f, 19f)!!

            assertThat(offset.dx).isCloseTo(-1.0, Offset.offset(1e-6))
            assertThat(offset.dy).isCloseTo(0.0, Offset.offset(1e-6))
            assertThat(below.dx).isCloseTo(0.0, Offset.offset(1e-6))
            assertThat(below.dy).isCloseTo(-1.0, Offset.offset(1e-6))
        }

        @Test
        fun `une voisine active latérale, verticale ou en diagonale compte`() {
            assertThat(cells.hasActiveNeighbour('e', mask("ef"))).isTrue()
            assertThat(cells.hasActiveNeighbour('e', mask("en"))).isTrue()
            assertThat(cells.hasActiveNeighbour('a', mask("k"))).isTrue()
        }

        @Test
        fun `une lettre seule ou aux voisines inactives n'a pas de voisine active`() {
            assertThat(cells.hasActiveNeighbour('e', mask("e"))).isFalse()
            assertThat(cells.hasActiveNeighbour('e', mask("eac"))).isFalse()
        }

        @Test
        fun `les lettres classiques sont repérées dans la géométrie classique`() {
            val classic = ExtremeLayouts.of(ExtremeLayoutKind.CLASSIC, LayoutKind.AZERTY)
            val classicCells = ExtremeCells(KeyboardGeometry.compute(classic, 360f, 38f, 0f))

            assertThat(classicCells.hasActiveNeighbour('a', mask("z"))).isTrue()
            assertThat(classicCells.hasActiveNeighbour('a', mask("p"))).isFalse()
            assertThat(classicCells.layout).isSameAs(classic)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un caractère hors de la grille n'a ni décalage ni voisine`() {
            assertThat(cells.offsetOf('é', 10f, 10f)).isNull()
            assertThat(cells.offsetOf('?', 10f, 10f)).isNull()
            assertThat(cells.hasActiveNeighbour('é', AlphabeticGrid.FULL_MASK)).isFalse()
        }

        @Test
        fun `une disposition qui n'est pas du mode extrême est refusée`() {
            val normal = KeyboardGeometry.compute(KeyboardLayouts.AZERTY, 360f, 38f, 0f)

            assertThatThrownBy { ExtremeCells(normal) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le rayon est inclusif`() {
            // `a` et `b` : centres à exactement une case.
            assertThat(cells.hasActiveNeighbour('a', mask("b"), 1.0)).isTrue()
            assertThat(cells.hasActiveNeighbour('a', mask("b"), 0.99)).isFalse()
        }

        @Test
        fun `la deuxième couronne est hors du rayon par défaut et la diagonale dedans`() {
            assertThat(cells.hasActiveNeighbour('a', mask("c"))).isFalse()
            assertThat(cells.hasActiveNeighbour('a', mask("s"))).isFalse()
            assertThat(cells.hasActiveNeighbour('a', mask("k"))).isTrue()
            assertThat(ExtremeCells.NEIGHBOUR_RADIUS).isEqualTo(1.5)
        }

        @Test
        fun `la lettre elle-même ne compte pas, même seule dans le masque`() {
            assertThat(cells.hasActiveNeighbour('a', mask("a"))).isFalse()
            assertThat(cells.hasActiveNeighbour('a', 0)).isFalse()
        }

        @Test
        fun `l'apostrophe est une case comme les autres`() {
            assertThat(cells.offsetOf('\'', 340f, 95f)!!.dx).isCloseTo(0.0, Offset.offset(1e-6))
            assertThat(cells.hasActiveNeighbour('\'', mask("z"))).isTrue()
        }
    }
}
