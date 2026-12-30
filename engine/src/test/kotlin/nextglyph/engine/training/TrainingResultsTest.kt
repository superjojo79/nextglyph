package nextglyph.engine.training

import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.stats.KeyHeatmap
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class TrainingResultsTest {

    private val results = TrainingResults()

    private fun record(outcomes: List<AttemptOutcome>, layout: LayoutKind = LayoutKind.AZERTY) = results.record(outcomes, layout)

    /** Une phrase de [chars] caractères en une minute, avec [errors] erreurs sur 100 et des compteurs pour `e`. */
    private fun outcome(chars: Int, errors: Int = 0, attempts: Int = 0, misses: Int = 0, durationMs: Long = 60_000): AttemptOutcome {
        val a = IntArray(26).also { it['e' - 'a'] = attempts }
        val m = IntArray(26).also { it['e' - 'a'] = misses }
        return AttemptOutcome(chars, durationMs, errors, 100, a, m, emptyList())
    }

    private fun assertEmpty(parsed: TrainingResults) {
        assertThat(parsed.sessions).isZero()
        assertThat(parsed.last).isNull()
        assertThat(parsed.best).isNull()
        assertThat(parsed.attemptsOf('e')).isZero()
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `la dernière et la meilleure séance sont gardées, avec les compteurs par lettre`() {
            assertThat(record(listOf(outcome(101, attempts = 10, misses = 2)))).isTrue()
            record(listOf(outcome(51, errors = 10, attempts = 5, misses = 1)))

            assertThat(results.sessions).isEqualTo(2)
            assertThat(results.best).isEqualTo(TrainingScore(20.0, 0.0))
            assertThat(results.last).isEqualTo(TrainingScore(10.0, 0.1))
            assertThat(results.attemptsOf('e')).isEqualTo(15)
            assertThat(results.missesOf('e')).isEqualTo(3)
        }

        @Test
        fun `la forme enregistrée est relue à l'identique et ne contient que des agrégats`() {
            record(listOf(outcome(101, errors = 3, attempts = 10, misses = 2)))

            val stored = results.serialize()
            val parsed = TrainingResults.parse(stored)

            assertThat(parsed.serialize()).isEqualTo(stored)
            assertThat(parsed.last).isEqualTo(results.last)
            assertThat(parsed.missesOf('e')).isEqualTo(2)
            assertThat(stored).matches("t1;1;200000,300;200000,300;[0-9,]+;[0-9,]+;AZERTY")
        }

        @Test
        fun `la disposition de la dernière séance est gardée pour dessiner la carte`() {
            record(listOf(outcome(101)), LayoutKind.AZERTY)
            record(listOf(outcome(101)), LayoutKind.QWERTY)

            assertThat(results.layout).isEqualTo(LayoutKind.QWERTY)
            assertThat(TrainingResults.parse(results.serialize()).layout).isEqualTo(LayoutKind.QWERTY)
        }

        @Test
        fun `les compteurs se dessinent comme une carte de frappe`() {
            record(listOf(outcome(101, attempts = 30, misses = 3)))

            val e = results.heatmap().keys().first { it.letter == 'e' }

            assertThat(e.taps).isEqualTo(30)
            assertThat(e.errors).isEqualTo(3)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une forme absente ou abîmée donne des résultats vides`() {
            record(listOf(outcome(101, attempts = 10)))
            val stored = results.serialize()
            val parts = stored.split(';')
            fun with(index: Int, value: String) = parts.toMutableList().also { it[index] = value }.joinToString(";")

            for (bad in listOf(
                null,
                "",
                "n'importe quoi",
                with(0, "t2"),
                with(6, "BEPO"),
                parts.dropLast(1).joinToString(";"),
                with(1, "0"),
                with(1, "x"),
                with(2, "-"),
                with(2, "1"),
                with(2, "-1,0"),
                with(2, "a,0"),
                with(3, "1,a"),
                with(3, "1,10001"),
                with(4, "1,2"),
                with(4, parts[4].replace("10", "-1")),
                with(4, parts[4].replace("10", "x")),
                with(5, parts[5].replaceFirst("0", KeyHeatmap.MAX_TAPS.toString())),
            )) {
                assertEmpty(TrainingResults.parse(bad))
            }
        }

        @Test
        fun `une séance sans durée n'est pas enregistrée`() {
            assertThat(record(listOf(outcome(10, attempts = 4, durationMs = 0)))).isFalse()

            assertEmpty(results)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une séance plus rapide mais bâclée ne devient pas la meilleure`() {
            record(listOf(outcome(101)))
            record(listOf(outcome(106, errors = 50)))

            assertThat(results.best).isEqualTo(TrainingScore(20.0, 0.0))
        }

        @Test
        fun `à vitesse nette égale, la première meilleure reste`() {
            record(listOf(outcome(101)))
            record(listOf(outcome(201, errors = 50)))

            assertThat(results.best!!.wordsPerMinute).isEqualTo(20.0)
        }

        @Test
        fun `des résultats vides se relisent vides`() {
            assertEmpty(TrainingResults.parse(TrainingResults().serialize()))
        }

        @Test
        fun `les compteurs sont bornés par moitiés`() {
            record(listOf(outcome(101, attempts = KeyHeatmap.MAX_TAPS, misses = 10)))

            assertThat(results.attemptsOf('e')).isEqualTo(KeyHeatmap.MAX_TAPS / 2)
            assertThat(results.missesOf('e')).isEqualTo(5)
        }

        @Test
        fun `un caractère hors de a à z n'a pas de compteur`() {
            assertThat(results.attemptsOf('é')).isZero()
            assertThat(results.missesOf('1')).isZero()
        }
    }
}
