package nextglyph.engine.training.game

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class RaceTest {

    private var now = 10_000L

    private fun race(sentence: String = "Le chat dort.") = Race(sentence) { now }

    /** Tape [added] caractère par caractère : la première frappe de la course part tout de suite, les suivantes après [ms]. */
    private fun Race.type(added: String, ms: Long = 100) {
        for (c in added) {
            if (started) now += ms
            onText(attempt.text + c)
        }
    }

    private fun Race.erase(count: Int = 1) {
        repeat(count) {
            now += 100
            onText(attempt.text.dropLast(1))
        }
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `la course finit quand la phrase est juste, avec un temps par mot`() {
            val race = race()
            race.type("le chat dor")
            assertThat(race.complete).isFalse()
            assertThat(race.result()).isNull()
            assertThat(race.wordsDone).isEqualTo(2)

            race.type("t")

            assertThat(race.complete).isTrue()
            assertThat(race.wordCount).isEqualTo(3)
            assertThat(race.wordsDone).isEqualTo(3)
            val result = race.result()!!
            assertThat(result.durationMs).isEqualTo(1_100)
            assertThat(result.errors).isZero()
            assertThat(result.errorRate).isZero()
            assertThat(result.interrupted).isFalse()
            assertThat(result.netWordMs).containsExactly(100, 500, 500)
            assertThat(result.netMs).isEqualTo(1_100)
            assertThat(result.score.wordsPerMinute).isEqualTo(11 / 5.0 / (1_100 / 60_000.0), within(1e-9))
            assertThat(result.score.errorRate).isZero()
        }

        @Test
        fun `les corrections allongent les temps comparés au record`() {
            val race = race("un ami")
            race.type("um")
            race.erase()
            race.type("n ami")

            val result = race.result()!!

            assertThat(result.errors).isEqualTo(1)
            assertThat(result.comparedChars).isEqualTo(7)
            assertThat(result.durationMs).isEqualTo(700)
            // 300 ms et 400 ms, divisés par 6 frappes justes sur 7.
            assertThat(result.netWordMs).containsExactly(350, 467)
        }

        @Test
        fun `le fantôme avance au rythme de chaque mot du record`() {
            val ghost = Ghost(listOf(100, 300))

            assertThat(ghost.totalMs).isEqualTo(400)
            assertThat(listOf(0L, 99L, 100L, 399L, 400L, 900L).map { ghost.wordsAt(it) }).containsExactly(0, 0, 1, 1, 2, 2)
            assertThat(ghost.progressAt(50)).isEqualTo(0.25, within(1e-9))
            assertThat(ghost.progressAt(100)).isEqualTo(0.5, within(1e-9))
            assertThat(ghost.progressAt(250)).isEqualTo(0.75, within(1e-9))
            assertThat(ghost.progressAt(400)).isEqualTo(1.0)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un mot faux retient la course jusqu'à sa correction`() {
            val race = race()
            race.type("le chot dort")

            assertThat(race.complete).isFalse()
            assertThat(race.mistaken).isTrue()
            assertThat(race.wordsDone).isEqualTo(1)

            race.erase(7)
            race.type("at dort")

            assertThat(race.complete).isTrue()
            assertThat(race.mistaken).isFalse()
            assertThat(race.result()!!.errors).isEqualTo(1)
        }

        @Test
        fun `un mot prolongé n'est plus compté juste`() {
            val race = race("le chat")
            race.type("le")
            assertThat(race.wordsDone).isEqualTo(1)

            race.type("s")

            assertThat(race.wordsDone).isZero()
        }

        @Test
        fun `une pause de plus de cinq secondes ou un écran quitté interrompent la course`() {
            val paused = race()
            paused.type("le ")
            now += 5_001
            paused.onText("le c")
            val left = race()
            left.type("le ")
            left.interrupt()
            left.type("chat dort")

            assertThat(paused.interrupted).isTrue()
            assertThat(left.result()!!.interrupted).isTrue()
        }

        @Test
        fun `un texte collé ne termine pas la course`() {
            val race = race()
            race.onText("le chat dort")

            assertThat(race.attempt.bulkInserted).isTrue()
            assertThat(race.complete).isFalse()
            assertThat(race.result()).isNull()
        }

        @Test
        fun `une phrase sans mot ou trop longue est refusée`() {
            assertThatThrownBy { Race("?!") { 0L } }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { Race("a ".repeat(Race.MAX_WORDS + 1)) { 0L } }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("64 mots")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une espace ou une ponctuation seule ne lance pas le chronomètre`() {
            val race = race()
            race.type(" ")
            now += 60_000
            assertThat(race.started).isFalse()
            assertThat(race.elapsedMs).isZero()
            race.erase()
            race.type("«")
            assertThat(race.started).isFalse()
            race.erase()

            race.type("le chat dort")

            val result = race.result()!!
            assertThat(result.durationMs).isEqualTo(1_100)
            assertThat(result.interrupted).isFalse()
        }

        @Test
        fun `le temps part à la première lettre et se fige à l'arrivée`() {
            val race = race("si")
            now += 60_000
            race.onText("")
            race.interrupt()
            assertThat(race.started).isFalse()
            assertThat(race.elapsedMs).isZero()

            race.type("s")
            now += 40
            assertThat(race.started).isTrue()
            assertThat(race.elapsedMs).isEqualTo(40)
            race.type("i", ms = 60)
            now += 1_000
            race.interrupt()
            race.onText("sik")

            assertThat(race.elapsedMs).isEqualTo(100)
            assertThat(race.interrupted).isFalse()
            assertThat(race.attempt.text).isEqualTo("si")
        }

        @Test
        fun `cinq secondes exactement ne sont pas une pause`() {
            val race = race()
            race.type("le")
            race.type(" ", ms = 5_000)

            assertThat(race.interrupted).isFalse()
        }

        @Test
        fun `le même texte reçu deux fois ne compte pas`() {
            val race = race()
            race.type("le")
            now += 60_000
            race.onText("le")

            assertThat(race.interrupted).isFalse()
        }

        @Test
        fun `soixante-quatre mots sont acceptés, et un temps par mot est borné`() {
            assertThat(Race("a ".repeat(Race.MAX_WORDS)) { 0L }.wordCount).isEqualTo(64)
            val race = race("ab")
            race.type("a")
            race.type("b", ms = 3_600_000)

            val result = race.result()!!

            assertThat(result.netWordMs).containsExactly(Race.MAX_WORD_MS)
            assertThat(result.interrupted).isTrue()
        }

        @Test
        fun `une lettre seule n'a ni durée ni vitesse`() {
            val race = race("a")
            race.type("a")

            val result = race.result()!!

            assertThat(result.netMs).isZero()
            assertThat(result.score.wordsPerMinute).isZero()
        }

        @Test
        fun `un fantôme sans temps dans un mot le franchit d'un coup`() {
            val ghost = Ghost(listOf(0, 200))

            assertThat(ghost.wordsAt(0)).isEqualTo(1)
            assertThat(ghost.progressAt(-10)).isEqualTo(0.5, within(1e-9))
            assertThat(ghost.progressAt(100)).isEqualTo(0.75, within(1e-9))
        }
    }
}
