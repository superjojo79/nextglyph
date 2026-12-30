package nextglyph.engine.training.game

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

class FallingGameTest {

    /** Un mot par lettre initiale : les tirages ne se bloquent jamais. */
    private val pool = ('a'..'z').map { PoolWord("${it}ôt", "${it}ot") }

    private fun game(
        speed: FallingSpeed = FallingSpeed.NORMAL,
        falling: Boolean = true,
        words: Int = FallingGame.WORDS,
        from: List<PoolWord> = pool,
        seed: Int = 42,
    ) = FallingGame(from, speed, falling, Random(seed), words)

    private fun FallingGame.started(): FallingGame {
        resume()
        run(FallingGame.COUNTDOWN_MS.toLong())
        return this
    }

    /** Fait passer [ms] par images de 20 ms ; rend le nombre d'images où un mot a été manqué. */
    private fun FallingGame.run(ms: Long): Int {
        var lost = 0
        var left = ms
        while (left > 0) {
            if (advance(minOf(20L, left))) lost++
            left -= 20
        }
        return lost
    }

    private fun FallingGame.runUntilMiss() {
        repeat(100_000) { if (advance(20)) return }
        error("aucun mot manqué")
    }

    private fun FallingGame.typeWord(word: String): TypedOutcome {
        var outcome = TypedOutcome.NOTHING
        for (c in word) outcome = type(input + c)
        return outcome
    }

    private fun FallingGame.hit() = typeWord(words.first().word.typed)

    @Nested
    inner class HappyPath {
        @Test
        fun `la partie commence en pause, avec un seul mot en haut`() {
            val game = game()

            assertThat(game.state).isEqualTo(GameState.PAUSED)
            assertThat(game.words).hasSize(1)
            assertThat(game.words.single().progress).isZero()
            assertThat(game.words.single().column).isBetween(0.0, 1.0)
            assertThat(game.lives).isEqualTo(3)
            assertThat(game.score).isZero()
            assertThat(game.spawned).isEqualTo(1)
            assertThat(game.wordTotal).isEqualTo(20)
            val columns = List(8) { game(seed = it).words.single().column }
            assertThat(columns.toSet()).hasSize(8)
            assertThat(columns).allSatisfy { assertThat(it).isBetween(0.0, 1.0) }
        }

        @Test
        fun `apres le decompte, les mots tombent a l'allure de depart`() {
            val game = game()
            game.resume()
            assertThat(game.state).isEqualTo(GameState.COUNTDOWN)
            game.run(1000)
            assertThat(game.words.single().progress).isZero()
            assertThat(game.countdownMs).isEqualTo(2000)

            game.run(2000)
            assertThat(game.state).isEqualTo(GameState.RUNNING)
            game.run(1300)

            assertThat(game.words.single().progress).isCloseTo(1300 * 0.85 / 13_000, within(1e-9))
        }

        @Test
        fun `un mot tape est detruit et marque des points selon sa longueur et l'allure`() {
            val game = game().started()
            val word = game.words.single().word

            assertThat(game.type(word.typed.take(1))).isEqualTo(TypedOutcome.PROGRESS)
            assertThat(game.target()!!.word).isEqualTo(word)
            assertThat(game.typeWord(word.typed.drop(1))).isEqualTo(TypedOutcome.HIT)

            assertThat(game.hits).isEqualTo(1)
            assertThat(game.score).isEqualTo(26)
            assertThat(game.pace).isCloseTo(0.89, within(1e-9))
            assertThat(game.input).isEmpty()
            assertThat(game.target()).isNull()
            // L'écran vide : le suivant arrive aussitôt.
            assertThat(game.words.single().word).isNotEqualTo(word)
        }

        @Test
        fun `les majuscules et les accents ne comptent pas`() {
            val game = game().started()
            val first = game.words.single().word.typed.first()

            assertThat(game.type(first.uppercase())).isEqualTo(TypedOutcome.PROGRESS)
            assertThat(game.type(first.uppercase() + "ô")).isEqualTo(TypedOutcome.PROGRESS)
            assertThat(game.type(first.uppercase() + "ôT")).isEqualTo(TypedOutcome.HIT)
        }

        @Test
        fun `apres vingt mots tapes la partie est finie et reussie`() {
            val game = game().started()

            repeat(20) { assertThat(game.hit()).isEqualTo(TypedOutcome.HIT) }

            assertThat(game.state).isEqualTo(GameState.OVER)
            assertThat(game.completed).isTrue()
            assertThat(game.hits).isEqualTo(20)
            assertThat(game.missed).isZero()
            assertThat(game.words).isEmpty()
            assertThat(game.pace).isEqualTo(1.5)
        }

        @Test
        fun `le nombre de mots a l'ecran monte avec la reussite, a distance egale`() {
            val game = game(speed = FallingSpeed.FAST).started()
            game.run(4000)
            assertThat(game.words).hasSize(1)

            repeat(3) { game.hit() }
            game.run(9000)

            assertThat(game.words).hasSize(2)
            val gap = game.words[0].progress - game.words[1].progress
            assertThat(gap).isGreaterThanOrEqualTo(0.5)
            assertThat(game.words.map { it.word.typed.first() }.toSet()).hasSize(2)
        }

        @Test
        fun `sans chute, un mot a la fois qui attend qu'on le tape`() {
            val game = game(falling = false)
            game.resume()
            assertThat(game.state).isEqualTo(GameState.RUNNING)
            val word = game.words.single()

            game.run(600_000)

            assertThat(game.words.single()).isSameAs(word)
            assertThat(word.progress).isZero()
            assertThat(game.lives).isEqualTo(3)
            assertThat(game.hit()).isEqualTo(TypedOutcome.HIT)
        }

        @Test
        fun `sans chute, on peut passer un mot, et la partie finit`() {
            val game = game(falling = false, words = 2)
            game.resume()
            val first = game.words.single().word
            game.type(first.typed.take(1))

            game.skip()
            assertThat(game.missed).isEqualTo(1)
            assertThat(game.lastMissed).isEqualTo(first.shown)
            assertThat(game.input).isEmpty()
            game.skip()

            assertThat(game.state).isEqualTo(GameState.OVER)
            assertThat(game.completed).isTrue()
            assertThat(game.lives).isEqualTo(3)
        }

        @Test
        fun `le clavier qui compose encore le mot detruit ne perd pas la lettre suivante`() {
            val game = game().started()
            val done = game.words.single().word.typed
            game.hit()
            val next = game.words.single().word.typed.take(1)

            assertThat(game.type(done + next)).isEqualTo(TypedOutcome.PROGRESS)

            assertThat(game.input).isEqualTo(next)
            assertThat(game.typedLetters).isEqualTo(1)
        }

        @Test
        fun `faute de place, la chute s'arrete et la partie continue sur le mot le plus bas`() {
            val game = game(speed = FallingSpeed.FAST).started()
            repeat(3) { game.hit() }
            game.run(9000)
            assertThat(game.words).hasSize(2)
            val oldest = game.words.first().word
            game.type(oldest.typed.take(1))
            val spawned = game.spawned

            game.stopFalling()

            assertThat(game.falling).isFalse()
            assertThat(game.cramped).isTrue()
            assertThat(game.state).isEqualTo(GameState.RUNNING)
            assertThat(game.words.map { it.word }).containsExactly(oldest)
            assertThat(game.words.single().progress).isZero()
            assertThat(game.spawned).isEqualTo(spawned - 1)
            assertThat(game.input).isEmpty()
            game.run(60_000)
            assertThat(game.words.single().progress).isZero()
            repeat(17) { game.hit() }
            assertThat(game.completed).isTrue()
            assertThat(game.hits).isEqualTo(20)
        }

        @Test
        fun `les lettres tapees se comptent comme celles a taper`() {
            val game = game(from = listOf(PoolWord("cœur", "coeur"))).started()

            game.type("c")
            game.type("cœ")

            assertThat(game.typedLetters).isEqualTo(3)
        }    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un mot qui touche le bas coute une vie et ralentit la chute`() {
            val game = game().started()
            val word = game.words.single().word
            game.type(word.typed.take(1))

            game.runUntilMiss()

            assertThat(game.lives).isEqualTo(2)
            assertThat(game.missed).isEqualTo(1)
            assertThat(game.lastMissed).isEqualTo(word.shown)
            assertThat(game.pace).isCloseTo(0.70, within(1e-9))
            // La saisie entamée pour ce mot est abandonnée.
            assertThat(game.input).isEmpty()
        }

        @Test
        fun `trois mots manques terminent la partie`() {
            val game = game().started()

            repeat(3) { game.runUntilMiss() }

            assertThat(game.state).isEqualTo(GameState.OVER)
            assertThat(game.completed).isFalse()
            assertThat(game.lives).isZero()
            assertThat(game.words).isEmpty()
            assertThat(game.pace).isEqualTo(0.7)
            assertThat(game.advance(100)).isFalse()
            assertThat(game.type("a")).isEqualTo(TypedOutcome.IGNORED)
        }

        @Test
        fun `un saut de temps ne fait pas perdre de vie`() {
            val game = game().started()

            assertThat(game.advance(3_600_000)).isFalse()

            assertThat(game.lives).isEqualTo(3)
            assertThat(game.words.single().progress).isCloseTo(100 * 0.85 / 13_000, within(1e-9))
        }

        @Test
        fun `un temps negatif ne fait rien remonter`() {
            val game = game().started()
            game.run(1000)
            val before = game.words.single().progress

            game.advance(-5000)

            assertThat(game.words.single().progress).isEqualTo(before)
        }

        @Test
        fun `en pause, rien ne tombe ni ne compte, et la reprise a un delai`() {
            val game = game().started()
            game.run(2000)
            val before = game.words.single().progress
            game.type(game.words.single().word.typed.take(1))

            game.pause()
            game.run(60_000)
            assertThat(game.words.single().progress).isEqualTo(before)
            assertThat(game.type("x")).isEqualTo(TypedOutcome.IGNORED)
            assertThat(game.input).isEmpty()

            game.resume()
            game.run(2999)
            assertThat(game.state).isEqualTo(GameState.COUNTDOWN)
            assertThat(game.words.single().progress).isEqualTo(before)
            game.run(100)
            assertThat(game.state).isEqualTo(GameState.RUNNING)
        }

        @Test
        fun `une lettre qui ne mene a aucun mot est signalee puis s'efface`() {
            val game = game(words = 5).started()
            val typed = game.words.single().word.typed
            val other = typed.first() + "x"

            game.type(typed.take(1))
            assertThat(game.type(other)).isEqualTo(TypedOutcome.UNKNOWN)
            assertThat(game.target()).isNull()
            assertThat(game.type(typed.take(1))).isEqualTo(TypedOutcome.PROGRESS)
        }

        @Test
        fun `une espace abandonne le mot entame`() {
            val game = game().started()
            game.type(game.words.single().word.typed.take(1))

            assertThat(game.type(game.input + " ")).isEqualTo(TypedOutcome.CLEARED)
            assertThat(game.input).isEmpty()
        }

        @Test
        fun `plusieurs lettres d'un coup ne detruisent rien`() {
            val game = game().started()

            assertThat(game.type(game.words.single().word.typed)).isEqualTo(TypedOutcome.BULK)

            assertThat(game.hits).isZero()
            assertThat(game.input).isEmpty()
        }

        @Test
        fun `passer un mot n'a pas de sens quand les mots tombent, ni en pause`() {
            val falling = game().started()
            falling.skip()
            assertThat(falling.missed).isZero()

            val still = game(falling = false)
            still.skip()
            assertThat(still.missed).isZero()
        }

        @Test
        fun `ni mot ni longueur, pas de partie`() {
            assertThatThrownBy { game(from = emptyList()) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { game(words = 0) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `pendant le decompte, les lettres sont ignorees et rien ne se gagne`() {
            val game = game()
            game.resume()
            val word = game.words.single().word.typed

            for (letter in word) assertThat(game.type(letter.toString())).isEqualTo(TypedOutcome.TOO_EARLY)

            assertThat(game.input).isEmpty()
            assertThat(game.hits).isZero()
            assertThat(game.type("")).isEqualTo(TypedOutcome.NOTHING)
            assertThat(game.type(" ")).isEqualTo(TypedOutcome.CLEARED)
            game.run(FallingGame.COUNTDOWN_MS.toLong())
            assertThat(game.type(word.take(1))).isEqualTo(TypedOutcome.PROGRESS)
        }

        @Test
        fun `apres la disparition du mot vise, les lettres en route ne visent pas un autre mot`() {
            val game = game().started()
            game.type(game.words.single().word.typed.take(1))
            game.runUntilMiss()

            val next = game.words.first().word.typed.take(1)

            assertThat(game.type(next)).isEqualTo(TypedOutcome.TOO_LATE)
            assertThat(game.input).isEmpty()
            assertThat(game.target()).isNull()
        }

        @Test
        fun `une saisie refusee met la partie avec chute en pause`() {
            val game = game().started()
            game.type(game.words.single().word.typed.take(1))

            game.refuseInput()

            assertThat(game.state).isEqualTo(GameState.PAUSED)
            assertThat(game.input).isEmpty()
        }

        @Test
        fun `sans chute, une saisie refusee ne met rien en pause`() {
            val game = game(falling = false)
            game.resume()
            game.type(game.words.single().word.typed.take(1))

            game.refuseInput()

            assertThat(game.state).isEqualTo(GameState.RUNNING)
            assertThat(game.input).isEmpty()
            assertThat(game.hit()).isEqualTo(TypedOutcome.HIT)
        }

        @Test
        fun `arreter la chute n'a pas de sens sans chute ni apres la fin`() {
            val still = game(falling = false)
            still.stopFalling()
            assertThat(still.cramped).isFalse()

            val over = game(words = 1).started()
            over.hit()
            over.stopFalling()
            assertThat(over.cramped).isFalse()
            assertThat(over.falling).isTrue()
        }    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le mot est manque exactement en bas`() {
            val game = game(speed = FallingSpeed.NORMAL).started()
            // 13 000 ms / 0,85 = 15 294 ms.
            assertThat(game.run(15_280)).isZero()
            assertThat(game.run(20)).isEqualTo(1)
        }

        @Test
        fun `chaque vitesse a son temps de chute et son plafond`() {
            assertThat(FallingSpeed.SLOW.fallMs).isGreaterThan(FallingSpeed.NORMAL.fallMs)
            assertThat(FallingSpeed.NORMAL.fallMs).isGreaterThan(FallingSpeed.FAST.fallMs)
            for (speed in FallingSpeed.entries) {
                val game = game(speed = speed, words = 40).started()
                repeat(30) { game.hit() }
                game.run(30_000 / 1)
                assertThat(game.pace).isLessThanOrEqualTo(1.5)
                assertThat(game.spawned).isGreaterThan(30)
            }
            val slow = game(speed = FallingSpeed.SLOW, words = 40).started()
            repeat(12) { slow.hit() }
            slow.run(12_000)
            assertThat(slow.words).hasSize(2)
        }

        @Test
        fun `une surface trop petite limite le nombre de mots`() {
            val game = game(speed = FallingSpeed.FAST, words = 40).started()
            game.capacity = 0
            assertThat(game.capacity).isEqualTo(1)
            repeat(12) { game.hit() }
            game.run(5000)

            assertThat(game.words).hasSize(1)
        }

        @Test
        fun `le decompte ne passe pas sous zero`() {
            val game = game()
            game.resume()
            repeat(31) { game.advance(100) }

            assertThat(game.countdownMs).isZero()
            assertThat(game.state).isEqualTo(GameState.RUNNING)
        }

        @Test
        fun `reprendre ou suspendre hors de propos ne change rien`() {
            val game = game(words = 1)
            game.pause()
            assertThat(game.state).isEqualTo(GameState.PAUSED)
            game.started()
            game.resume()
            assertThat(game.state).isEqualTo(GameState.RUNNING)
            game.hit()
            game.pause()
            game.resume()
            assertThat(game.state).isEqualTo(GameState.OVER)
        }

        @Test
        fun `un champ vide ou une ponctuation seule ne visent rien`() {
            val game = game().started()

            assertThat(game.type("")).isEqualTo(TypedOutcome.NOTHING)
            assertThat(game.type(",")).isEqualTo(TypedOutcome.NOTHING)
            assertThat(game.target()).isNull()
        }

        @Test
        fun `sans assez de premieres lettres differentes, la partie continue un mot apres l'autre`() {
            val game = game(speed = FallingSpeed.FAST, from = listOf(PoolWord("abc", "abc"), PoolWord("abd", "abd")), words = 6).started()

            repeat(6) {
                assertThat(game.words).hasSize(1)
                game.hit()
            }

            assertThat(game.completed).isTrue()
        }

        @Test
        fun `l'attente apres une disparition dure exactement quatre cents millisecondes`() {
            assertThat(FallingGame.MISS_GRACE_MS).isEqualTo(400)
            for ((elapsed, expected) in listOf(399L to TypedOutcome.TOO_LATE, 400L to TypedOutcome.PROGRESS)) {
                val game = game().started()
                game.type(game.words.single().word.typed.take(1))
                game.runUntilMiss()

                game.run(elapsed)

                assertThat(game.type(game.words.first().word.typed.take(1))).isEqualTo(expected)
            }
        }

        @Test
        fun `un mot manque qu'on ne visait pas n'impose aucune attente`() {
            val game = game().started()

            game.runUntilMiss()

            assertThat(game.type(game.words.first().word.typed.take(1))).isEqualTo(TypedOutcome.PROGRESS)
        }

        @Test
        fun `passer un mot entame n'impose aucune attente`() {
            val game = game(falling = false)
            game.resume()
            game.type(game.words.single().word.typed.take(1))

            game.skip()

            assertThat(game.type(game.words.single().word.typed.take(1))).isEqualTo(TypedOutcome.PROGRESS)
        }

        @Test
        fun `la reprise efface l'attente`() {
            val game = game().started()
            game.type(game.words.single().word.typed.take(1))
            game.runUntilMiss()
            game.pause()

            game.started()

            assertThat(game.type(game.words.first().word.typed.take(1))).isEqualTo(TypedOutcome.PROGRESS)
        }

        @Test
        fun `le mot detruit n'est retire que de la modification suivante, et avec une lettre de plus`() {
            val game = game().started()
            val done = game.words.single().word.typed
            game.hit()

            // Autant de lettres que le mot détruit : ce n'est pas lui suivi d'une frappe.
            assertThat(game.type(done)).isEqualTo(TypedOutcome.BULK)
            assertThat(game.type(done + "x")).isEqualTo(TypedOutcome.BULK)
        }

        @Test
        fun `un effacement parti avant la mise a jour du clavier ne laisse rien`() {
            val game = game().started()
            val done = game.words.single().word.typed
            game.hit()

            assertThat(game.type(done.dropLast(1))).isEqualTo(TypedOutcome.NOTHING)
            assertThat(game.input).isEmpty()
            assertThat(game.type(done.dropLast(1))).isEqualTo(TypedOutcome.BULK)
        }

        @Test
        fun `apres un mot de deux lettres, une lettre seule reste une frappe`() {
            val game = game(from = listOf(PoolWord("ab", "ab")), words = 3).started()
            game.hit()

            assertThat(game.type("a")).isEqualTo(TypedOutcome.PROGRESS)
        }

        @Test
        fun `la chute s'arrete aussi pendant le decompte ou la pause`() {
            val counting = game()
            counting.resume()
            counting.stopFalling()
            assertThat(counting.state).isEqualTo(GameState.RUNNING)
            assertThat(counting.countdownMs).isZero()

            val paused = game().started()
            paused.pause()
            paused.stopFalling()
            assertThat(paused.state).isEqualTo(GameState.PAUSED)
            paused.resume()
            assertThat(paused.state).isEqualTo(GameState.RUNNING)
        }    }
}
