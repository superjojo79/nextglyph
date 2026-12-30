package nextglyph.engine.training

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class TrainingRunTest {

    private var now = 0L
    private val two = listOf(TrainingSentence(1, "un"), TrainingSentence(2, "deux"))
    private fun run() = TrainingRun(two) { now }

    /** Tape [text] en [durationMs] : une frappe au début, le reste, caractère par caractère, à la fin. */
    private fun TrainingRun.type(text: String, durationMs: Long = 1_000) {
        attempt.onText(text.take(1))
        now += durationMs
        for (end in 2..text.length) attempt.onText(text.take(end))
    }

    private fun outcome(chars: Int, durationMs: Long, errors: Int = 0, compared: Int = chars) =
        AttemptOutcome(chars, durationMs, errors, compared, IntArray(26), IntArray(26), emptyList())

    @Nested
    inner class HappyPath {
        @Test
        fun `les phrases se suivent jusqu'à la fin de la séance`() {
            val run = run()
            assertThat(run.sentences).isEqualTo(two)
            assertThat(run.sentence.id).isEqualTo(1)

            run.type("un")
            assertThat(run.validate()).isNotNull()
            assertThat(run.position).isEqualTo(1)
            assertThat(run.sentence.id).isEqualTo(2)
            assertThat(run.finished).isFalse()
            run.type("deux")
            run.validate()

            assertThat(run.finished).isTrue()
            assertThat(run.outcomes).hasSize(2)
            assertThat(run.score()).isNotNull()
        }

        @Test
        fun `la vitesse compte des mots de cinq caractères, sans la première frappe`() {
            val score = TrainingScore.of(listOf(outcome(11, 12_000, errors = 1, compared = 10)))!!

            assertThat(score.wordsPerMinute).isEqualTo(10.0, within(1e-9))
            assertThat(score.errorRate).isEqualTo(0.1, within(1e-9))
            assertThat(score.netWordsPerMinute).isEqualTo(9.0, within(1e-9))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une séance sans phrase est refusée`() {
            assertThatThrownBy { TrainingRun(emptyList()) { 0L } }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une phrase collée ne se valide pas et ne compte pas`() {
            val run = run()
            run.attempt.onText("un")

            assertThat(run.validate()).isNull()
            assertThat(run.position).isZero()
            assertThat(run.outcomes).isEmpty()
            run.restart()
            run.type("un")
            assertThat(run.validate()).isNotNull()
        }

        @Test
        fun `rien de tapé ne se valide pas`() {
            val run = run()

            assertThat(run.validate()).isNull()
            assertThat(run.position).isZero()
        }

        @Test
        fun `une phrase à peine commencée ne se valide pas, et ses erreurs ne disparaissent pas de la séance`() {
            val sentences = List(5) { TrainingSentence(it.toLong(), "le chat dort") }
            val run = TrainingRun(sentences) { now }

            // « x » validé quatre fois donnait ensuite 60 mots/min et 0 % d'erreur.
            repeat(4) {
                run.type("x")
                assertThat(run.validate()).isNull()
            }

            assertThat(run.position).isZero()
            assertThat(run.outcomes).isEmpty()
        }

        @Test
        fun `une séance abandonnée n'a pas de score`() {
            val run = run()
            run.type("un")
            run.validate()

            assertThat(run.score()).isNull()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la moitié de la phrase suffit à la valider, avec les caractères manquants comptés faux`() {
            val run = TrainingRun(listOf(TrainingSentence(1, "le chat dort"))) { now }
            run.type("le ch")
            assertThat(run.attempt.incomplete).isTrue()
            assertThat(run.validate()).isNull()

            run.attempt.onText("le cha")

            assertThat(run.attempt.incomplete).isFalse()
            assertThat(run.validate()!!.errors).isEqualTo(6)
        }

        @Test
        fun `recommencer oublie la phrase en cours`() {
            val run = run()
            run.type("un")

            run.restart()

            assertThat(run.attempt.text).isEmpty()
            assertThat(run.attempt.started).isFalse()
            assertThat(run.validate()).isNull()
        }

        @Test
        fun `après la dernière phrase rien ne se valide plus`() {
            val run = run()
            repeat(2) {
                run.type("un")
                run.validate()
            }
            run.type("encore")

            assertThat(run.validate()).isNull()
            assertThat(run.outcomes).hasSize(2)
            assertThat(run.sentence.id).isEqualTo(2)
        }

        @Test
        fun `sans durée mesurable il n'y a pas de score`() {
            assertThat(TrainingScore.of(emptyList())).isNull()
            assertThat(TrainingScore.of(listOf(outcome(5, 0)))).isNull()
            assertThat(TrainingScore.of(listOf(outcome(1, 500)))).isNull()
        }

        @Test
        fun `la part d'erreurs reste entre zéro et un`() {
            assertThat(TrainingScore.of(listOf(outcome(3, 1_000, errors = 9, compared = 2)))!!.errorRate).isEqualTo(1.0)
            assertThat(TrainingScore.of(listOf(outcome(3, 1_000, errors = 0, compared = 0)))!!.errorRate).isZero()
        }
    }
}
