package nextglyph.tools.analysis.nc2

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.tools.analysis.noisy.KeyOffsets
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

class UserTypistTest {
    private val qwerty = KeyboardLayouts.QWERTY

    /** Frappes sans bruit (σ nul) : seules les fautes de structure et les décalages changent le texte. */
    private fun exact(rates: StructureRates, offsets: KeyOffsets = KeyOffsets.NONE) = UserTypist(qwerty, 0.0, offsets, rates)

    private fun many(typist: UserTypist, word: String, n: Int = 400) = (0 until n).map { typist.type(word, Random(it.toLong())) }

    @Nested
    inner class HappyPath {
        @Test
        fun `sans faute ni bruit le texte est le mot voulu`() {
            val word = exact(StructureRates.NONE).type("monsieur", Random(1))

            assertThat(word.typed).isEqualTo("monsieur")
            assertThat(word.taps).hasSize(8)
            assertThat(word.errors).isZero()
        }

        @Test
        fun `un taux d'omission fait sauter des lettres`() {
            val results = many(exact(StructureRates(omission = 0.5, insertion = 0.0, transposition = 0.0)), "fa")

            assertThat(results.any { it.omissions > 0 && it.typed.length < 2 }).isTrue()
            assertThat(results.all { it.typed.length == 2 - it.omissions }).isTrue()
            assertThat(results.any { it.omissions == 0 }).isTrue()
        }

        @Test
        fun `un taux d'ajout tape la touche voisine en plus`() {
            val results = many(exact(StructureRates(omission = 0.0, insertion = 0.5, transposition = 0.0)), "f")

            assertThat(results.map { it.typed }.toSet()).isEqualTo(setOf("f", "fg", "fd"))
            assertThat(results.filter { it.insertions == 1 }.all { it.typed.length == 2 }).isTrue()
        }

        @Test
        fun `un taux d'inversion échange deux lettres voisines du mot`() {
            val results = many(exact(StructureRates(omission = 0.0, insertion = 0.0, transposition = 0.5)), "ab")

            assertThat(results.map { it.typed }.toSet()).isEqualTo(setOf("ab", "ba"))
            assertThat(results.all { (it.typed == "ba") == (it.transpositions == 1) }).isTrue()
        }

        @Test
        fun `un décalage de visée fait tomber la frappe sur la touche voisine`() {
            val xs = DoubleArray(26)
            xs['f' - 'a'] = 0.6
            val word = exact(StructureRates.NONE, KeyOffsets(xs, DoubleArray(26))).type("f", Random(1))

            assertThat(word.typed).isEqualTo("g")
            assertThat(word.substitutions).isEqualTo(1)
            assertThat(word.errors).isEqualTo(1)
        }

        @Test
        fun `les fautes de structure se totalisent`() {
            val word = TypedWord("x", emptyList(), 1, 2, 3, 4)

            assertThat(word.structural).isEqualTo(6)
            assertThat(word.errors).isEqualTo(10)
        }

        @Test
        fun `la même graine donne le même mot tapé`() {
            val typist = UserTypist(qwerty, 0.3, KeyOffsets.NONE, StructureRates(0.2, 0.2, 0.2))

            assertThat(typist.type("bonjour", Random(9)).typed).isEqualTo(typist.type("bonjour", Random(9)).typed)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un mot vide ou avec autre chose que a à z est refusé`() {
            assertThatThrownBy { exact(StructureRates.NONE).type("", Random(1)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { exact(StructureRates.NONE).type("é", Random(1)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { exact(StructureRates.NONE).type("a b", Random(1)) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un taux négatif ou trop grand est refusé`() {
            assertThatThrownBy { StructureRates(omission = -0.01) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { StructureRates(insertion = 0.51) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { StructureRates(transposition = 0.51) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un taux nul ne produit jamais de faute et un taux de un demi en produit`() {
            val none = many(exact(StructureRates(0.0, 0.0, 0.0)), "abc", 100)
            val max = many(exact(StructureRates(0.5, 0.5, 0.5)), "abcdef", 100)

            assertThat(none.all { it.structural == 0 }).isTrue()
            assertThat(max.any { it.omissions > 0 }).isTrue()
            assertThat(max.any { it.insertions > 0 }).isTrue()
            assertThat(max.any { it.transpositions > 0 }).isTrue()
        }

        @Test
        fun `un mot d'une lettre ne peut pas être inversé`() {
            val results = many(exact(StructureRates(0.0, 0.0, 0.5)), "f", 100)

            assertThat(results.all { it.transpositions == 0 && it.typed == "f" }).isTrue()
        }

        @Test
        fun `deux lettres identiques ne sont pas inversées`() {
            val results = many(exact(StructureRates(0.0, 0.0, 0.5)), "ee", 100)

            assertThat(results.all { it.transpositions == 0 }).isTrue()
        }

        @Test
        fun `le seul mot d'une lettre sauté donne un texte vide`() {
            val results = many(exact(StructureRates(0.5, 0.0, 0.0)), "f", 100)

            assertThat(results.any { it.typed.isEmpty() && it.omissions == 1 }).isTrue()
        }
    }
}
