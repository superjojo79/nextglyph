package nextglyph.tools.training

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class SentenceLettersTest {

    @Nested
    inner class HappyPath {

        @Test
        fun `les diacritiques sont retirés et la casse ignorée`() {
            assertThat(SentenceLetters.runs("Élève À Çôté")).containsExactly("eleve", "a", "cote")
            assertThat(SentenceLetters.letters("Élève")).isEqualTo(bit('e') or bit('l') or bit('v'))
        }

        @Test
        fun `les ligatures sont développées`() {
            assertThat(SentenceLetters.runs("œuf cœur æon")).containsExactly("oeuf", "coeur", "aeon")
        }

        @Test
        fun `la ponctuation, l'apostrophe et les espaces séparent les suites`() {
            assertThat(SentenceLetters.runs("l'école, vas-y !")).containsExactly("l", "ecole", "vas", "y")
        }

        @Test
        fun `le masque de paires d'une grille compte les voisins tapés`() {
            val grid = PairIndex(listOf(Pair('a', 'b'), Pair('b', 'c'), Pair('x', 'z')))

            val mask = grid.mask(SentenceLetters.runs("abc cab xz"))

            assertThat(PairMasks.countBits(mask)).isEqualTo(3)
        }

        @Test
        fun `les paires hors grille sont ignorées`() {
            val grid = PairIndex(listOf(Pair('a', 'b')))

            val mask = grid.mask(SentenceLetters.runs("xyz"))

            assertThat(PairMasks.countBits(mask)).isZero()
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `une phrase sans lettre donne une liste vide et un masque nul`() {
            assertThat(SentenceLetters.runs("12 ?!—")).isEmpty()
            assertThat(SentenceLetters.letters("?!")).isZero()

            val grid = PairIndex(listOf(Pair('a', 'b')))
            assertThat(grid.mask(SentenceLetters.runs("..."))).isEqualTo(grid.emptyMask())
        }

        @Test
        fun `une grille sans paire donne des masques vides`() {
            val grid = PairIndex(emptyList())

            assertThat(grid.size).isZero()
            assertThat(grid.words).isZero()
            assertThat(grid.mask(SentenceLetters.runs("abc"))).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `une suite d'une seule lettre ne crée pas de paire`() {
            val grid = PairIndex(listOf(Pair('a', 'b')))

            assertThat(PairMasks.countBits(grid.mask(SentenceLetters.runs("a")))).isZero()
        }

        @Test
        fun `les lettres a et z bornent l'alphabet reconnu`() {
            assertThat(SentenceLetters.runs("az za")).containsExactly("az", "za")
            assertThat(SentenceLetters.letters("az")).isEqualTo(bit('a') or bit('z'))
        }

        @Test
        fun `une paire répétée ne compte qu'une fois`() {
            val grid = PairIndex(listOf(Pair('a', 'b')))

            assertThat(PairMasks.countBits(grid.mask(SentenceLetters.runs("ab ba ab")))).isEqualTo(1)
        }

        @Test
        fun `les masques de plus de 64 paires s'étendent sur plusieurs mots`() {
            val pairs = (0 until 70).map { Pair('a', 'b') } // doublons : distinct() les réduit
            val grid = PairIndex(pairs)

            assertThat(grid.size).isEqualTo(1)
            assertThat(grid.words).isEqualTo(1)
            val big = PairIndex((0 until 26).flatMap { c -> ('a'..'z').filter { it != 'a' + c }.map { Pair('a' + c, it) } }.distinct())
            assertThat(big.size).isEqualTo(26 * 25 / 2)
            assertThat(big.words).isEqualTo((big.size + 63) / 64)
        }

        @Test
        fun `countNewBits ne compte que les bits absents de la couverture`() {
            val grid = PairIndex(listOf(Pair('a', 'b'), Pair('b', 'c'), Pair('x', 'z')))
            val ab = grid.mask(SentenceLetters.runs("ab"))
            val abc = grid.mask(SentenceLetters.runs("abc"))
            val xyz = grid.mask(SentenceLetters.runs("xz"))

            assertThat(PairMasks.countNewBits(abc, ab)).isEqualTo(1)
            assertThat(PairMasks.countNewBits(abc, xyz)).isEqualTo(2)
            assertThat(PairMasks.countNewBits(ab, ab)).isZero()
            PairMasks.orInto(ab, xyz)
            assertThat(PairMasks.countBits(ab)).isEqualTo(2)
        }

        @Test
        fun `les lettres a et z isolées forment des suites`() {
            assertThat(SentenceLetters.runs("a z")).containsExactly("a", "z")
            assertThat(SentenceLetters.letters("az")).isNotZero()
        }

        @Test
        fun `les paires d'une grille sont normalisées, triées et dédupliquées`() {
            val index = PairIndex(listOf(Pair('b', 'a'), Pair('a', 'b'), Pair('d', 'c')))

            assertThat(index.pairs).containsExactly(Pair('a', 'b'), Pair('c', 'd'))
            assertThat(index.size).isEqualTo(2)
            assertThat(index.words).isEqualTo(1)
            assertThat(index.emptyMask()).isEqualTo(LongArray(1))
        }

        @Test
        fun `deux paires distinctes d'une grille ont des bits distincts`() {
            val index = PairIndex(listOf(Pair('a', 'b'), Pair('c', 'd')))

            val first = index.mask(SentenceLetters.runs("ab"))
            val second = index.mask(SentenceLetters.runs("cd"))

            assertThat(first[0]).isNotEqualTo(second[0])
            assertThat(PairMasks.countBits(first)).isEqualTo(1)
            assertThat(PairMasks.countBits(second)).isEqualTo(1)
        }
    }

    private fun bit(c: Char): Int = 1 shl (c - 'a')
}
