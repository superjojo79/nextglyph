package nextglyph.engine.training.game

import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingScore
import nextglyph.engine.training.TrainingSentence
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.zip.CRC32

class GameRecordsTest {

    private val normal = TrainingDisposition.NORMAL
    private val alphabetic = TrainingDisposition.EXTREME_ALPHABETIC

    /** Toutes les lettres, en deux phrases. */
    private val halves = listOf(TrainingSentence(1, "Abcdéfghijklm !"), TrainingSentence(2, "nopqrstuvwxyz"))

    private fun result(vararg wordMs: Int, errors: Int = 0, compared: Int = 20, interrupted: Boolean = false) =
        RaceResult(wordMs.sum().toLong(), errors, compared, interrupted, wordMs.toList(), TrainingScore(30.0, 0.0))

    /** La phrase de numéro [id] : celles de [halves], ou un texte quelconque. */
    private fun sentence(id: Long) = halves.firstOrNull { it.id == id } ?: TrainingSentence(id, "phrase $id")

    /** Empreinte CRC-32 de « phrase 7 » et « phrase 8 », telles qu'elles sont enregistrées. */
    private val print7 = crc("phrase 7")
    private val print8 = crc("phrase 8")

    private fun crc(text: String) = CRC32().apply { update(text.toByteArray(Charsets.UTF_8)) }.value.toString(16)

    private fun GameRecords.race(
        result: RaceResult,
        sentence: Long = 7,
        disposition: TrainingDisposition = normal,
        language: String = "fr",
        letters: LayoutKind = LayoutKind.AZERTY,
    ) = submit(disposition, letters, language, sentence(sentence), result, halves)

    private fun GameRecords.times(
        sentence: Long = 7,
        words: Int = 2,
        disposition: TrainingDisposition = normal,
        language: String = "fr",
        letters: LayoutKind = LayoutKind.AZERTY,
    ) = ghost(disposition, letters, language, sentence(sentence), words)?.wordMs

    @Nested
    inner class HappyPath {
        @Test
        fun `la première course fait le record, sans fantôme avant elle`() {
            val records = GameRecords()
            assertThat(records.times()).isNull()

            val submission = records.race(result(400, 600))

            assertThat(submission.outcome).isEqualTo(RaceOutcome.FIRST_RECORD)
            assertThat(submission.recordMs).isNull()
            assertThat(submission.newBadges).containsExactly(Badge.FIRST_RACE, Badge.FLAWLESS)
            assertThat(records.times()).containsExactly(400, 600)
            assertThat(records.size).isEqualTo(1)
        }

        @Test
        fun `seule une course plus rapide remplace le record, en entier`() {
            val records = GameRecords()
            records.race(result(400, 600))

            val slower = records.race(result(100, 901))
            assertThat(slower.outcome).isEqualTo(RaceOutcome.NOT_BEATEN)
            assertThat(slower.recordMs).isEqualTo(1_000)
            assertThat(slower.newBadges).isEmpty()
            assertThat(records.times()).containsExactly(400, 600)

            val faster = records.race(result(500, 499))
            assertThat(faster.outcome).isEqualTo(RaceOutcome.RECORD_BEATEN)
            assertThat(faster.recordMs).isEqualTo(1_000)
            assertThat(faster.newBadges).containsExactly(Badge.RECORD_BEATEN)
            assertThat(records.times()).containsExactly(500, 499)
        }

        @Test
        fun `un record par phrase, disposition et langue`() {
            val records = GameRecords()
            records.race(result(1, 2))
            records.race(result(3, 4), sentence = 8)
            records.race(result(5, 6), disposition = alphabetic)
            records.race(result(7, 8), language = "en")

            assertThat(records.times()).containsExactly(1, 2)
            assertThat(records.times(sentence = 8)).containsExactly(3, 4)
            assertThat(records.times(disposition = alphabetic)).containsExactly(5, 6)
            assertThat(records.times(language = "en")).containsExactly(7, 8)
        }

        @Test
        fun `AZERTY et QWERTY ont chacun leur record, sauf en grille alphabétique`() {
            val records = GameRecords()
            val classic = TrainingDisposition.EXTREME_CLASSIC
            records.race(result(1, 2))
            records.race(result(3, 4), letters = LayoutKind.QWERTY)
            records.race(result(5, 6), disposition = classic, letters = LayoutKind.QWERTY)
            records.race(result(7, 8), disposition = alphabetic)

            val read = GameRecords.parse(records.serialize())

            assertThat(read.times()).containsExactly(1, 2)
            assertThat(read.times(letters = LayoutKind.QWERTY)).containsExactly(3, 4)
            assertThat(read.times(disposition = classic)).isNull()
            assertThat(read.times(disposition = classic, letters = LayoutKind.QWERTY)).containsExactly(5, 6)
            assertThat(read.times(disposition = alphabetic, letters = LayoutKind.QWERTY)).containsExactly(7, 8)
            assertThat(read.serialize()).contains("\nextreme_alphabetic;-;fr;7;")
        }

        @Test
        fun `les records des phrases disparues ou changées sont purgés, les autres gardés`() {
            val records = GameRecords()
            records.race(result(1, 2), sentence = 7)
            records.race(result(3, 4), sentence = 8)
            records.race(result(5, 6), sentence = 9)
            records.race(result(7, 8), sentence = 7, language = "en")
            records.race(result(9, 9), sentence = 7, language = "nl")

            val shipped = mapOf("fr" to listOf(sentence(7), TrainingSentence(8, "autre texte")), "en" to emptyList())

            assertThat(records.purge(shipped)).isTrue()
            assertThat(records.times(sentence = 7)).containsExactly(1, 2)
            assertThat(records.times(sentence = 8)).isNull()
            assertThat(records.times(sentence = 9)).isNull()
            // Fichier illisible ou langue non fournie : rien n'est jeté.
            assertThat(records.times(sentence = 7, language = "en")).containsExactly(7, 8)
            assertThat(records.times(sentence = 7, language = "nl")).containsExactly(9, 9)
            assertThat(records.size).isEqualTo(3)
            assertThat(records.purge(shipped)).isFalse()
        }

        @Test
        fun `l'état se relit à l'identique, sans trace de l'ordre des courses`() {
            val records = GameRecords()
            records.race(result(3, 4), sentence = 9)
            records.race(result(1, 2), sentence = 8)
            val other = GameRecords()
            other.race(result(1, 2), sentence = 8)
            other.race(result(3, 4), sentence = 9)

            val stored = records.serialize()

            assertThat(stored).isEqualTo("g1;first_race,flawless\nnormal;AZERTY;fr;8;$print8;1,2\nnormal;AZERTY;fr;9;${crc("phrase 9")};3,4")
                .isEqualTo(other.serialize())
            val read = GameRecords.parse(stored)
            assertThat(read.serialize()).isEqualTo(stored)
            assertThat(read.badges).containsExactlyInAnyOrder(Badge.FIRST_RACE, Badge.FLAWLESS)
        }

        @Test
        fun `le badge de l'alphabet demande les 26 lettres en records alphabétiques`() {
            val records = GameRecords()

            assertThat(records.race(result(10), sentence = 1, disposition = alphabetic).newBadges).doesNotContain(Badge.ALPHABET)
            records.race(result(10), sentence = 2, disposition = normal)
            records.race(result(10), sentence = 2, disposition = alphabetic, language = "en")
            assertThat(records.badges).doesNotContain(Badge.ALPHABET)

            assertThat(records.race(result(10), sentence = 2, disposition = alphabetic).newBadges).containsExactly(Badge.ALPHABET)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une course interrompue ne crée ni ne bat un record, et n'est pas sans faute`() {
            val records = GameRecords()

            val first = records.race(result(400, 600, interrupted = true))
            assertThat(first.outcome).isEqualTo(RaceOutcome.INTERRUPTED)
            assertThat(first.newBadges).containsExactly(Badge.FIRST_RACE)
            assertThat(records.times()).isNull()

            records.race(result(400, 600))
            assertThat(records.race(result(1, 1, interrupted = true)).outcome).isEqualTo(RaceOutcome.INTERRUPTED)
            assertThat(records.times()).containsExactly(400, 600)
        }

        @Test
        fun `trop de corrections ne font pas un record`() {
            val records = GameRecords()

            val submission = records.race(result(400, 600, errors = 3, compared = 20))

            assertThat(submission.outcome).isEqualTo(RaceOutcome.TOO_MANY_ERRORS)
            assertThat(submission.newBadges).containsExactly(Badge.FIRST_RACE)
            assertThat(records.size).isZero()
        }

        @Test
        fun `un stockage absent, étranger ou démesuré donne un état vide`() {
            for (stored in listOf(null, "", "g2;\nnormal;AZERTY;fr;7;0;1", "g1\nnormal;AZERTY;fr;7;0;1", "g1;;x\nnormal;AZERTY;fr;7;0;1")) {
                assertThat(GameRecords.parse(stored).serialize()).describedAs("$stored").isEqualTo("g1;")
            }
            val huge = "g1;flawless\nnormal;AZERTY;fr;7;0;1\n" + "x".repeat(GameRecords.MAX_CHARS)
            assertThat(GameRecords.parse(huge).serialize()).isEqualTo("g1;")
        }

        @Test
        fun `une ligne abîmée est ignorée, les autres sont gardées`() {
            val stored = listOf(
                "g1;flawless,inconnu",
                "normal;AZERTY;fr;7;0",
                "normal;fr;7;0;1",
                "inconnue;AZERTY;fr;7;0;1",
                "normal;DVORAK;fr;7;0;1",
                "normal;-;fr;7;0;1",
                "extreme_alphabetic;AZERTY;fr;7;0;1",
                "normal;AZERTY;français;7;0;1",
                "normal;AZERTY;fr;0;0;1",
                "normal;AZERTY;fr;x;0;1",
                "normal;AZERTY;fr;7;z;1",
                "normal;AZERTY;fr;7;-1;1",
                "normal;AZERTY;fr;7;100000000;1",
                "normal;AZERTY;fr;7;0;",
                "normal;AZERTY;fr;7;0;-1",
                "normal;AZERTY;fr;7;0;0,0",
                "normal;AZERTY;fr;7;0;${Race.MAX_WORD_MS + 1}",
                "normal;AZERTY;fr;7;0;${List(Race.MAX_WORDS + 1) { 1 }.joinToString(",")}",
                "normal;AZERTY;fr;8;ffffffff;0,${Race.MAX_WORD_MS}",
            ).joinToString("\n")

            assertThat(GameRecords.parse(stored).serialize())
                .isEqualTo("g1;flawless\nnormal;AZERTY;fr;8;ffffffff;0,${Race.MAX_WORD_MS}")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `dix pour cent de corrections sont encore admis`() {
            assertThat(GameRecords().race(result(10, errors = 2, compared = 20)).outcome).isEqualTo(RaceOutcome.FIRST_RECORD)
        }

        @Test
        fun `égaler son record ne le bat pas`() {
            val records = GameRecords()
            records.race(result(400, 600))

            assertThat(records.race(result(600, 400)).outcome).isEqualTo(RaceOutcome.NOT_BEATEN)
        }

        @Test
        fun `un record d'une phrase qui a changé de nombre de mots est oublié`() {
            val records = GameRecords()
            records.race(result(400, 600))

            assertThat(records.times(words = 3)).isNull()
            assertThat(records.race(result(900, 900, 900)).outcome).isEqualTo(RaceOutcome.FIRST_RECORD)
        }

        @Test
        fun `un record d'une phrase dont le texte a changé sous le même numéro est ignoré puis remplacé`() {
            val records = GameRecords()
            records.race(result(400, 600))
            val changed = TrainingSentence(7, "Phrase 7")

            assertThat(GameRecords.parse(records.serialize()).ghost(normal, LayoutKind.AZERTY, "fr", changed, 2)).isNull()
            val submission = records.submit(normal, LayoutKind.AZERTY, "fr", changed, result(900, 900), halves)

            assertThat(submission.outcome).isEqualTo(RaceOutcome.FIRST_RECORD)
            assertThat(records.ghost(normal, LayoutKind.AZERTY, "fr", changed, 2)?.wordMs).containsExactly(900, 900)
            assertThat(records.times()).isNull()
            assertThat(records.size).isEqualTo(1)
        }

        @Test
        fun `le badge de l'alphabet ne compte pas un record dont le texte a changé`() {
            val records = GameRecords()
            records.race(result(10), sentence = 1, disposition = alphabetic)
            val changed = listOf(TrainingSentence(1, "autre texte"), halves[1])

            val submission = records.submit(alphabetic, LayoutKind.AZERTY, "fr", halves[1], result(10), changed)

            assertThat(submission.newBadges).doesNotContain(Badge.ALPHABET)
        }

        @Test
        fun `une course sans durée ne laisse pas de record`() {
            val records = GameRecords()

            records.race(result(0))

            assertThat(records.size).isZero()
        }

        @Test
        fun `le stockage est borné`() {
            val records = GameRecords()
            for (sentence in 1..GameRecords.MAX_RECORDS) records.race(result(1), sentence = sentence.toLong())
            records.race(result(2), sentence = 1, language = "nl")
            // Un record déjà présent se remplace sans rien évincer.
            records.race(result(2), sentence = 2, language = "nl")
            records.race(result(1), sentence = 2, language = "nl")

            assertThat(records.size).isEqualTo(GameRecords.MAX_RECORDS)
            assertThat(records.times(sentence = 2, words = 1, language = "nl")).containsExactly(1)
            assertThat(records.serialize().length).isLessThan(GameRecords.MAX_CHARS)
        }
    }
}
