package nextglyph.engine.training.game

import nextglyph.engine.training.TrainingSentence
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

class FallingWordsTest {

    private fun pool(vararg texts: String) = WordPool.of(texts.mapIndexed { i, text -> TrainingSentence(i + 1L, text) })

    private fun word(typed: String) = PoolWord(typed, typed)

    private fun falling(typed: String) = FallingWord(word(typed), 0.0)

    @Nested
    inner class HappyPath {
        @Test
        fun `les mots des phrases s'affichent en minuscules et se tapent sans accents`() {
            val words = pool("Été, le cœur bat.", "La forêt dort.")

            assertThat(words.map { it.shown }).containsExactly("été", "cœur", "bat", "forêt", "dort")
            assertThat(words.map { it.typed }).containsExactly("ete", "coeur", "bat", "foret", "dort")
        }

        @Test
        fun `la partie affichee d'un mot suit les lettres tapees, ligature comprise`() {
            val heart = PoolWord("cœur", "coeur")

            assertThat((0..5).map(heart::shownLength)).containsExactly(0, 1, 2, 2, 3, 4)
            assertThat(heart.shownLength(9)).isEqualTo(4)
        }

        @Test
        fun `une meme graine donne le meme tirage`() {
            val words = pool("Portez ce vieux whisky au juge blond qui fume.")
            fun sequence(seed: Int): List<String> {
                val draw = WordDraw(words, Random(seed))
                return List(20) { draw.next(emptyList())!!.typed }
            }

            assertThat(sequence(7)).isEqualTo(sequence(7))
            assertThat(sequence(7)).isNotEqualTo(sequence(8))
        }

        @Test
        fun `les mots aux lettres rares sortent plus souvent`() {
            // Douze mots faits des mêmes lettres courantes, un mot de lettres qu'on ne voit nulle part ailleurs.
            val common = listOf("eee", "ees", "ese", "see", "ses", "ess", "sse", "esee", "sees", "eses", "seee", "eeee").map(::word)
            val rare = word("kwz")
            val draw = WordDraw(common + rare, Random(1))

            val drawn = List(2000) { draw.next(emptyList())!! }

            // Le mot rare revient dès qu'il n'est plus parmi les huit derniers : bien plus que les autres (un sur treize).
            val share = drawn.count { it == rare }.toDouble() / drawn.size
            assertThat(share).isGreaterThan(0.09)
            val others = common.maxOf { word -> drawn.count { it == word } }
            assertThat(drawn.count { it == rare }).isGreaterThan(others)
        }

        @Test
        fun `un mot qui vient de sortir ne revient pas tant qu'il en reste d'autres`() {
            val words = ('a'..'j').map { word("$it$it$it") }
            val draw = WordDraw(words, Random(3))

            val drawn = List(100) { draw.next(emptyList())!! }

            assertThat(drawn.windowed(9).all { it.toSet().size == 9 }).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `apostrophes, traits d'union, chiffres et noms propres sont ecartes`() {
            val words = pool("L'eau d'aujourd'hui, peut-être 1492 fois, plaît à Ahmed.", "Route A86 vers Paris !")

            assertThat(words.map { it.typed }).containsExactly("fois", "plait", "route", "vers")
        }

        @Test
        fun `aucun mot quand toutes les premieres lettres sont prises`() {
            val draw = WordDraw(listOf(word("chat"), word("chien")), Random(0))

            assertThat(draw.next(listOf(falling("car")))).isNull()
        }

        @Test
        fun `un lot vide ne donne rien`() {
            assertThat(WordDraw(emptyList(), Random(0)).next(emptyList())).isNull()
            assertThat(pool()).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `de trois a huit lettres`() {
            val words = pool("de sol abcdefgh abcdefghi")

            assertThat(words.map { it.typed }).containsExactly("sol", "abcdefgh")
        }

        @Test
        fun `un mot qui ne differe que par l'accent ou la majuscule n'est pris qu'une fois`() {
            val words = pool("Cote à côté.", "côte, cote")

            assertThat(words.map { it.shown }).containsExactly("cote")
        }

        @Test
        fun `jamais deux mots de meme premiere lettre`() {
            val words = listOf("abc", "abd", "bac", "bad", "cab", "cad").map(::word)
            val draw = WordDraw(words, Random(5))

            repeat(200) {
                assertThat(draw.next(listOf(falling("azz"), falling("bzz")))!!.typed).startsWith("c")
            }
        }

        @Test
        fun `un seul mot possible sort meme s'il vient de sortir`() {
            val draw = WordDraw(listOf(word("chat")), Random(0))

            assertThat(List(3) { draw.next(emptyList()) }).containsOnly(word("chat"))
        }
    }
}
