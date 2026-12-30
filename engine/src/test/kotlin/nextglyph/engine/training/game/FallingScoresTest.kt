package nextglyph.engine.training.game

import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.training.TrainingDisposition
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

class FallingScoresTest {

    private val pool = ('a'..'z').map { PoolWord("${it}ot", "${it}ot") }

    /** Une partie jouée jusqu'au bout : [hits] mots tapés, puis les suivants manqués ou passés. */
    private fun played(hits: Int, falling: Boolean = true, words: Int = 4, speed: FallingSpeed = FallingSpeed.NORMAL): FallingGame {
        val game = FallingGame(pool, speed, falling, Random(1), words)
        game.resume()
        repeat(40) { game.advance(100) }
        repeat(hits) {
            for (c in game.words.first().word.typed) game.type(game.input + c)
        }
        var guard = 0
        while (game.state != GameState.OVER) {
            if (falling) game.advance(100) else game.skip()
            check(++guard < 100_000)
        }
        return game
    }

    private fun FallingScores.submit(
        game: FallingGame,
        disposition: TrainingDisposition = TrainingDisposition.NORMAL,
        letters: LayoutKind = LayoutKind.AZERTY,
        language: String = "fr",
    ) = submit(disposition, letters, language, game)

    private fun FallingScores.best(
        disposition: TrainingDisposition = TrainingDisposition.NORMAL,
        letters: LayoutKind = LayoutKind.AZERTY,
        language: String = "fr",
        speed: FallingSpeed = FallingSpeed.NORMAL,
    ) = best(disposition, letters, language, speed)

    @Nested
    inner class HappyPath {
        @Test
        fun `le meilleur score est garde, pas le dernier`() {
            val scores = FallingScores()
            val good = played(hits = 4)
            val poor = played(hits = 1)

            val first = scores.submit(good)
            val second = scores.submit(poor)

            assertThat(first.bestBefore).isNull()
            assertThat(first.newBest).isTrue()
            assertThat(second.bestBefore).isEqualTo(good.score)
            assertThat(second.newBest).isFalse()
            assertThat(scores.best()).isEqualTo(good.score)
        }

        @Test
        fun `chaque disposition, ordre des lettres, langue et vitesse a son score`() {
            val scores = FallingScores()
            scores.submit(played(hits = 1))

            assertThat(scores.best(disposition = TrainingDisposition.EXTREME_CLASSIC)).isNull()
            assertThat(scores.best(letters = LayoutKind.QWERTY)).isNull()
            assertThat(scores.best(language = "en")).isNull()
            assertThat(scores.best(speed = FallingSpeed.SLOW)).isNull()
            assertThat(scores.size).isEqualTo(1)
        }

        @Test
        fun `la grille alphabetique ne depend pas de l'ordre des lettres`() {
            val scores = FallingScores()
            val game = played(hits = 4)
            scores.submit(game, disposition = TrainingDisposition.EXTREME_ALPHABETIC)

            assertThat(scores.best(TrainingDisposition.EXTREME_ALPHABETIC, LayoutKind.QWERTY)).isEqualTo(game.score)
        }

        @Test
        fun `les badges arrivent une seule fois`() {
            val scores = FallingScores()

            val first = scores.submit(played(hits = 4), disposition = TrainingDisposition.EXTREME_ALPHABETIC)
            val again = scores.submit(played(hits = 4), disposition = TrainingDisposition.EXTREME_ALPHABETIC)

            assertThat(first.newBadges).containsExactly(FallingBadge.FIRST_GAME, FallingBadge.FLAWLESS, FallingBadge.GRID)
            assertThat(again.newBadges).isEmpty()
            assertThat(scores.badges).hasSize(3)
        }

        @Test
        fun `l'etat se relit a l'identique`() {
            val scores = FallingScores()
            scores.submit(played(hits = 4), disposition = TrainingDisposition.EXTREME_ALPHABETIC)
            scores.submit(played(hits = 2, speed = FallingSpeed.SLOW), language = "en", letters = LayoutKind.QWERTY)

            val read = FallingScores.parse(scores.serialize())

            assertThat(read.serialize()).isEqualTo(scores.serialize())
            assertThat(read.size).isEqualTo(2)
            assertThat(read.badges).isEqualTo(scores.badges)
        }

        @Test
        fun `la forme enregistree ne porte que des cles, des scores et des badges`() {
            val scores = FallingScores()
            val game = played(hits = 1)
            scores.submit(game)

            assertThat(scores.serialize()).isEqualTo("f1;first_game\nnormal;AZERTY;fr;normal;${game.score}")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une partie sans chute donne des badges mais aucun score`() {
            val scores = FallingScores()

            val submission = scores.submit(played(hits = 4, falling = false), disposition = TrainingDisposition.EXTREME_ALPHABETIC)

            assertThat(submission.newBest).isFalse()
            assertThat(scores.size).isZero()
            assertThat(submission.newBadges).containsExactly(FallingBadge.FIRST_GAME, FallingBadge.FLAWLESS, FallingBadge.GRID)
        }

        @Test
        fun `des mots passes sans chute ne donnent ni sans-faute ni grille`() {
            val submission = FallingScores().submit(played(hits = 3, falling = false), disposition = TrainingDisposition.EXTREME_ALPHABETIC)

            assertThat(submission.newBadges).containsExactly(FallingBadge.FIRST_GAME)
        }

        @Test
        fun `une partie perdue sans un mot ne laisse pas de score`() {
            val scores = FallingScores()

            val submission = scores.submit(played(hits = 0), disposition = TrainingDisposition.EXTREME_ALPHABETIC)

            assertThat(submission.newBest).isFalse()
            assertThat(scores.size).isZero()
            assertThat(submission.newBadges).containsExactly(FallingBadge.FIRST_GAME)
        }

        @Test
        fun `une partie avec un mot manque mais finie donne la grille sans le sans-faute`() {
            val submission = FallingScores().submit(played(hits = 3), disposition = TrainingDisposition.EXTREME_ALPHABETIC)

            assertThat(submission.newBadges).containsExactly(FallingBadge.FIRST_GAME, FallingBadge.GRID)
        }

        @Test
        fun `une partie en cours n'est pas jugee`() {
            val game = FallingGame(pool, FallingSpeed.NORMAL, true, Random(1))

            assertThatThrownBy { FallingScores().submit(game) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une forme absente, d'une autre version ou demesuree donne un etat vide`() {
            val huge = "f1;first_game\nnormal;AZERTY;fr;normal;5\n" + "x".repeat(FallingScores.MAX_CHARS)
            for (stored in listOf(null, "", "f2;first_game\nnormal;AZERTY;fr;normal;5", "f1", "f1;;\nnormal;AZERTY;fr;normal;5", huge)) {
                val state = FallingScores.parse(stored)

                assertThat(state.size).isZero()
                assertThat(state.badges).isEmpty()
            }
        }

        @Test
        fun `une ligne abimee est ignoree, les autres gardees`() {
            val bad = listOf(
                "autre;AZERTY;fr;normal;5", "normal;DVORAK;fr;normal;5", "normal;-;fr;normal;5", "extreme_alphabetic;AZERTY;fr;normal;5",
                "normal;AZERTY;FR;normal;5", "normal;AZERTY;fr;turbo;5", "normal;AZERTY;fr;normal;x", "normal;AZERTY;fr;normal;0",
                "normal;AZERTY;fr;normal;-1", "normal;AZERTY;fr;normal", "normal;AZERTY;fr;normal;5;6", "",
            )

            val state = FallingScores.parse("f1;inconnu\n" + bad.joinToString("\n") + "\nnormal;QWERTY;en;fast;12")

            assertThat(state.serialize()).isEqualTo("f1;\nnormal;QWERTY;en;fast;12")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le score enregistre est borne`() {
            val max = FallingScores.parse("f1;\nnormal;AZERTY;fr;normal;${FallingScores.MAX_SCORE}")
            val over = FallingScores.parse("f1;\nnormal;AZERTY;fr;normal;${FallingScores.MAX_SCORE + 1}")

            assertThat(max.best()).isEqualTo(FallingScores.MAX_SCORE)
            assertThat(over.best()).isNull()
        }

        @Test
        fun `le nombre de scores est borne`() {
            val languages = ('a'..'z').flatMap { a -> ('a'..'c').map { b -> "$a$b" } }
            val stored = "f1;\n" + languages.joinToString("\n") { "normal;AZERTY;$it;normal;5" }

            assertThat(FallingScores.parse(stored).size).isEqualTo(FallingScores.MAX_SCORES)
        }

        @Test
        fun `egaler son meilleur score n'est pas le battre`() {
            val scores = FallingScores()
            val game = played(hits = 2)
            scores.submit(game)

            assertThat(scores.submit(game).newBest).isFalse()
        }
    }
}
