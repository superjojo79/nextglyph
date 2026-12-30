package nextglyph.tools.training

import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyRow
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class LayoutGeometryTest {

    @Nested
    inner class HappyPath {

        @Test
        fun `alphabétique - voisins horizontaux et verticaux, pas les diagonales`() {
            val grid = LayoutGeometry.neighborPairs(ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY))

            assertThat(grid).contains(Pair('a', 'b'))
            assertThat(grid).contains(Pair('a', 'j'))
            assertThat(grid).contains(Pair('i', 'r'))
            assertThat(grid).contains(Pair('x', 'y'))
            assertThat(grid).doesNotContain(Pair('a', 'k'))
            assertThat(grid).doesNotContain(Pair('j', 'b'))
        }

        @Test
        fun `alphabétique - 40 paires non ordonnées et triées`() {
            val grid = LayoutGeometry.neighborPairs(ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.QWERTY))

            assertThat(grid).hasSize(40)
            assertThat(grid).isEqualTo(grid.sortedWith(compareBy({ it.first }, { it.second })))
            assertThat(grid.map { listOf(it.first, it.second) }.count { it[0] > it[1] }).isZero()
        }

        @Test
        fun `azerty - la lettre a touche z et q`() {
            val pairs = LayoutGeometry.neighborPairs(KeyboardLayouts.AZERTY)

            assertThat(pairs).contains(Pair('a', 'z'))
            assertThat(pairs).contains(Pair('a', 'q'))
            assertThat(pairs).contains(Pair('m', 'p'))
            assertThat(pairs).doesNotContain(Pair('a', 's'))
        }

        @Test
        fun `qwerty - la lettre a touche q et s, la rangée du milieu est décalée`() {
            val pairs = LayoutGeometry.neighborPairs(KeyboardLayouts.QWERTY)

            assertThat(pairs).contains(Pair('a', 'q'))
            assertThat(pairs).contains(Pair('a', 's'))
            assertThat(pairs).contains(Pair('a', 'w'))
            assertThat(pairs).doesNotContain(Pair('a', 'd'))
        }

        @Test
        fun `les trois grilles viennent du moteur et sont distinctes`() {
            val grids = TrainingGrids.all()

            assertThat(grids.map { it.name }).containsExactly(TrainingGrids.AZERTY, TrainingGrids.QWERTY, TrainingGrids.ALPHABETIC)
            assertThat(grids[0].pairs).isNotEqualTo(grids[1].pairs)
            assertThat(grids.all { it.pairs.isNotEmpty() }).isTrue()
        }

        @Test
        fun `le retrait de rangée décale les touches suivantes`() {
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(
                    KeyRow(listOf(Key.letter('a'), Key.empty(9f))),
                    KeyRow(listOf(Key.letter('b'), Key.letter('c'), Key.empty(7f)), 1f),
                ),
            )

            val keys = LayoutGeometry.letterKeys(layout)

            assertThat(keys.map { it.letter }).containsExactly('a', 'b', 'c')
            assertThat(keys[1].start).isEqualTo(1.0)
            assertThat(keys[2].start).isEqualTo(2.0)
            assertThat(LayoutGeometry.neighborPairs(layout)).containsExactly(Pair('b', 'c'))
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `une disposition sans touche lettre n'a aucune paire`() {
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(KeyRow(listOf(Key(KeyKind.SPACE, "", 1f), Key(KeyKind.ENTER, "↵", 9f)))),
            )

            assertThat(LayoutGeometry.neighborPairs(layout)).isEmpty()
            assertThat(LayoutGeometry.letterKeys(layout)).isEmpty()
        }

        @Test
        fun `la touche apostrophe du mode extrême n'est pas une lettre`() {
            val keys = LayoutGeometry.letterKeys(ExtremeLayouts.of(ExtremeLayoutKind.CLASSIC, LayoutKind.QWERTY))

            assertThat(keys.map { it.letter }).doesNotContain('\'')
            assertThat(keys).hasSize(26)
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `deux lettres jointives dans la même rangée sont voisines`() {
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(KeyRow(listOf(Key.letter('a'), Key.letter('b'), Key.empty(8f)))),
            )

            assertThat(LayoutGeometry.neighborPairs(layout)).containsExactly(Pair('a', 'b'))
        }

        @Test
        fun `un simple contact d'angle entre deux rangées ne compte pas`() {
            // Rangée 1 : [0, 1[ ; rangée 2 : [1, 2[ — recouvrement nul.
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(
                    KeyRow(listOf(Key.letter('a'), Key.empty(9f))),
                    KeyRow(listOf(Key.empty(1f), Key.letter('b'), Key.empty(8f))),
                ),
            )

            assertThat(LayoutGeometry.neighborPairs(layout)).isEmpty()
        }

        @Test
        fun `un recouvrement minime entre deux rangées compte`() {
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(
                    KeyRow(listOf(Key.letter('a'), Key.empty(9f))),
                    KeyRow(listOf(Key.empty(0.5f), Key.letter('b'), Key.empty(8.5f))),
                ),
            )

            assertThat(LayoutGeometry.neighborPairs(layout)).containsExactly(Pair('a', 'b'))
        }

        @Test
        fun `deux rangées non adjacentes ne sont jamais voisines`() {
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(
                    KeyRow(listOf(Key.letter('a'), Key.empty(9f))),
                    KeyRow(listOf(Key(KeyKind.EMPTY, "", 10f))),
                    KeyRow(listOf(Key.letter('b'), Key.empty(9f))),
                ),
            )

            assertThat(LayoutGeometry.neighborPairs(layout)).isEmpty()
        }

        @Test
        fun `deux lettres espacées dans la même rangée ne sont pas voisines`() {
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(KeyRow(listOf(Key.letter('a'), Key.empty(1f), Key.letter('b'), Key.empty(7f)))),
            )

            assertThat(LayoutGeometry.neighborPairs(layout)).isEmpty()
        }

        @Test
        fun `une touche non lettre n'est pas placée même avec une étiquette`() {
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(KeyRow(listOf(Key.letter('a'), Key(KeyKind.EMPTY, "x", 1f), Key.empty(8f)))),
            )

            assertThat(LayoutGeometry.letterKeys(layout).map { it.letter }).containsExactly('a')
            assertThat(LayoutGeometry.neighborPairs(layout)).isEmpty()
        }

        @Test
        fun `une étiquette majuscule n'est pas une touche lettre`() {
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(
                    KeyRow(
                        listOf(
                            Key.letter('c'),
                            Key(KeyKind.LETTER, "D", 1f),
                            Key.empty(8f),
                        ),
                    ),
                ),
            )

            assertThat(LayoutGeometry.letterKeys(layout).map { it.letter }).containsExactly('c')
        }

        @Test
        fun `seules les minuscules de a à z sont des touches lettres`() {
            val layout = KeyboardLayout(
                LayoutKind.AZERTY,
                listOf(
                    KeyRow(
                        listOf(
                            Key.letter('a'),
                            Key.letter('z'),
                            Key(KeyKind.LETTER, "é", 1f),
                            Key(KeyKind.LETTER, "D", 1f),
                            Key.empty(6f),
                        ),
                    ),
                ),
            )

            assertThat(LayoutGeometry.letterKeys(layout).map { it.letter }).containsExactly('a', 'z')
        }
    }
}
