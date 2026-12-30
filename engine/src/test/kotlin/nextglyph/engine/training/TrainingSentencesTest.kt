package nextglyph.engine.training

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class TrainingSentencesTest {

    private val three = listOf(TrainingSentence(1, "a"), TrainingSentence(2, "b"), TrainingSentence(3, "c"))

    private fun ids(start: Int, count: Int) = TrainingSentences.pick(three, start, count).map { it.id }

    @Nested
    inner class HappyPath {
        @Test
        fun `les lignes sont lues dans l'ordre du fichier`() {
            assertThat(TrainingSentences.parse("12\tJe suis là.\n7\tÇa va ?\n"))
                .containsExactly(TrainingSentence(12, "Je suis là."), TrainingSentence(7, "Ça va ?"))
        }

        @Test
        fun `les tirages avancent dans la liste`() {
            assertThat(ids(0, 2)).containsExactly(1L, 2L)
            assertThat(ids(2, 2)).containsExactly(3L, 1L)
        }

        @Test
        fun `une séance compte cinq phrases`() {
            val many = (1L..8L).map { TrainingSentence(it, "x") }

            assertThat(TrainingSentences.pick(many, 0).map { it.text }).containsExactly("x", "x", "x", "x", "x")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `les lignes mal formées sont ignorées`() {
            val content = "sans tabulation\n\t sans identifiant\nabc\ttexte\n0\tzéro\n-3\tnégatif\n4\t   \n5\tbonne"

            assertThat(TrainingSentences.parse(content)).containsExactly(TrainingSentence(5, "bonne"))
        }

        @Test
        fun `une position négative ou un nombre nul sont refusés`() {
            assertThatThrownBy { TrainingSentences.pick(three, -1) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { TrainingSentences.pick(three, 0, 0) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la marque d'ordre des octets et les retours chariot sont tolérés`() {
            assertThat(TrainingSentences.parse("\uFEFF1\tun\r\n2\tdeux\r\n"))
                .containsExactly(TrainingSentence(1, "un"), TrainingSentence(2, "deux"))
        }

        @Test
        fun `un fichier vide ne donne aucune phrase`() {
            assertThat(TrainingSentences.parse("")).isEmpty()
            assertThat(TrainingSentences.pick(emptyList(), 3)).isEmpty()
        }

        @Test
        fun `jamais deux fois la même phrase, même si l'on en demande plus qu'il n'y en a`() {
            assertThat(ids(1, 9)).containsExactly(2L, 3L, 1L)
        }

        @Test
        fun `un très grand compteur ne déborde pas`() {
            assertThat(ids(Int.MAX_VALUE, 3)).containsExactly(2L, 3L, 1L)
        }
    }
}
