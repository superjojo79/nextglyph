package nextglyph.engine.training.game

import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.training.TrainingDisposition
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class DictationScoresTest {

    /** Une séance finie dont les [right] premiers mots sont justes, les autres passés. */
    private fun played(right: Int, words: Int = 3): DictationSession {
        val session = DictationSession(List(words) { DictationItem(1, "Le chat.", 3, "chat", "chat") }) { 0 }
        repeat(right) {
            session.heard(session.index)
            "chat".indices.forEach { session.type("chat".substring(0, it + 1)) }
            session.submit()
        }
        while (!session.over) session.skip()
        return session
    }

    private fun DictationScores.submit(
        session: DictationSession,
        disposition: TrainingDisposition = TrainingDisposition.NORMAL,
        letters: LayoutKind = LayoutKind.AZERTY,
        language: String = "fr",
    ) = submit(disposition, letters, language, session)

    private fun DictationScores.best(
        disposition: TrainingDisposition = TrainingDisposition.NORMAL,
        letters: LayoutKind = LayoutKind.AZERTY,
        language: String = "fr",
    ) = best(disposition, letters, language)

    @Nested
    inner class HappyPath {
        @Test
        fun `le meilleur score est garde, pas le dernier`() {
            val scores = DictationScores()

            val first = scores.submit(played(2))
            val second = scores.submit(played(1))
            val third = scores.submit(played(3))

            assertThat(first.bestBefore).isNull()
            assertThat(first.newBest).isTrue()
            assertThat(second.bestBefore).isEqualTo(400)
            assertThat(second.newBest).isFalse()
            assertThat(third.newBest).isTrue()
            assertThat(scores.best()).isEqualTo(600)
        }

        @Test
        fun `un score par disposition, ordre des lettres et langue`() {
            val scores = DictationScores()
            scores.submit(played(1))
            scores.submit(played(2), letters = LayoutKind.QWERTY)
            scores.submit(played(3), language = "en")
            scores.submit(played(1), disposition = TrainingDisposition.EXTREME_ALPHABETIC)

            assertThat(scores.size).isEqualTo(4)
            assertThat(scores.best()).isEqualTo(200)
            assertThat(scores.best(letters = LayoutKind.QWERTY)).isEqualTo(400)
            assertThat(scores.best(language = "en")).isEqualTo(600)
        }

        @Test
        fun `la forme enregistree se relit a l'identique`() {
            val scores = DictationScores()
            scores.submit(played(3))
            scores.submit(played(1), language = "nl")

            val stored = scores.serialize()

            assertThat(stored).isEqualTo("d1\nnormal;AZERTY;fr;600\nnormal;AZERTY;nl;200")
            assertThat(DictationScores.parse(stored).serialize()).isEqualTo(stored)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une seance non finie est refusee`() {
            val session = DictationSession(listOf(DictationItem(1, "Le chat.", 3, "chat", "chat"))) { 0 }

            assertThatThrownBy { DictationScores().submit(session) }.hasMessageContaining("pas finie")
        }

        @Test
        fun `un score nul n'est pas garde`() {
            val scores = DictationScores()

            val result = scores.submit(played(0))

            assertThat(result.newBest).isFalse()
            assertThat(scores.size).isZero()
        }

        @Test
        fun `une forme absente, d'une autre version ou demesuree donne un etat vide`() {
            val tooLong = "d1\nnormal;AZERTY;fr;5" + "\n".repeat(DictationScores.MAX_CHARS)

            for (stored in listOf(null, "", "d2\nnormal;AZERTY;fr;5", tooLong)) {
                assertThat(DictationScores.parse(stored).size).isZero()
            }
        }

        @Test
        fun `une ligne abimee est ignoree, les autres sont gardees`() {
            val stored = listOf(
                "d1",
                "inconnue;AZERTY;fr;5",
                "normal;DVORAK;fr;5",
                "normal;AZERTY;français;5",
                "normal;AZERTY;fr;cinq",
                "normal;AZERTY;fr;0",
                "normal;AZERTY;fr;${DictationScores.MAX_SCORE + 1}",
                "normal;AZERTY;fr",
                "normal;AZERTY;fr;5;6",
                "normal;AZERTY;en;7",
            ).joinToString("\n")

            assertThat(DictationScores.parse(stored).serialize()).isEqualTo("d1\nnormal;AZERTY;en;7")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `egaler le meilleur score n'est pas un nouveau record`() {
            val scores = DictationScores()
            scores.submit(played(2))

            assertThat(scores.submit(played(2)).newBest).isFalse()
        }

        @Test
        fun `une forme de la taille maximale est lue`() {
            val line = "d1\nnormal;AZERTY;fr;5"
            val stored = line + "\n".repeat(DictationScores.MAX_CHARS - line.length)

            assertThat(DictationScores.parse(stored).size).isEqualTo(1)
        }

        @Test
        fun `les bornes d'un score sont acceptees`() {
            val stored = "d1\nnormal;AZERTY;en;1\nnormal;AZERTY;fr;${DictationScores.MAX_SCORE}"

            assertThat(DictationScores.parse(stored).serialize()).isEqualTo(stored)
        }

        @Test
        fun `un score demesure est ramene a la borne`() {
            val scores = DictationScores()

            scores.submit(played(600, words = 600))

            assertThat(scores.best()).isEqualTo(DictationScores.MAX_SCORE)
        }

        @Test
        fun `la grille alphabetique ne distingue pas l'ordre des lettres`() {
            val scores = DictationScores()
            scores.submit(played(2), disposition = TrainingDisposition.EXTREME_ALPHABETIC)

            assertThat(scores.best(TrainingDisposition.EXTREME_ALPHABETIC, LayoutKind.QWERTY)).isEqualTo(400)
            assertThat(scores.serialize()).isEqualTo("d1\nextreme_alphabetic;-;fr;400")
        }

        @Test
        fun `le nombre de scores gardes est borne`() {
            val lines = (0 until DictationScores.MAX_SCORES + 5)
                .joinToString("\n") { "normal;AZERTY;${'a' + it / 26}${'a' + it % 26};9" }

            val scores = DictationScores.parse("d1\n$lines")

            assertThat(scores.size).isEqualTo(DictationScores.MAX_SCORES)
            assertThat(scores.best(language = "aa")).isNull()
            assertThat(scores.best(language = "ay")).isEqualTo(9)
        }

        @Test
        fun `remplacer un score d'un etat plein n'en evince aucun`() {
            val lines = (0 until DictationScores.MAX_SCORES).joinToString("\n") { "normal;AZERTY;a${'a' + it};9" }
            val scores = DictationScores.parse("d1\n$lines")

            scores.submit(played(1), language = "ab")

            assertThat(scores.size).isEqualTo(DictationScores.MAX_SCORES)
            assertThat(scores.best(language = "aa")).isEqualTo(9)
            assertThat(scores.best(language = "ab")).isEqualTo(200)
        }
    }
}
