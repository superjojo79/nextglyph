package nextglyph.engine.training.game

import nextglyph.engine.training.FoldedText
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingSentence
import java.util.TreeMap
import java.util.zip.CRC32

/** Badges locaux, peu nombreux : aucun ne demande de date, de série ni de compte. */
enum class Badge(val storedName: String) {
    /** Une course terminée. */
    FIRST_RACE("first_race"),

    /** Une course plus rapide que le record de la phrase. */
    RECORD_BEATEN("record_beaten"),

    /** Une course terminée sans rien corriger, d'une traite. */
    FLAWLESS("flawless"),

    /** Des records en grille alphabétique dont les phrases réunissent les 26 lettres. */
    ALPHABET("alphabet"),
}

/** Sort d'une course au regard du record de sa phrase. */
enum class RaceOutcome {
    FIRST_RECORD,
    RECORD_BEATEN,
    NOT_BEATEN,

    /** Pause ou écran quitté : le record n'est pas touché. */
    INTERRUPTED,

    /** Plus de [GameRecords.MAX_ERROR_RATE] de corrections : le record n'est pas touché. */
    TOO_MANY_ERRORS,
}

/** @property recordMs record d'avant la course, `null` s'il n'y en avait pas. */
class Submission(val outcome: RaceOutcome, val recordMs: Long?, val newBadges: List<Badge>)

/**
 * Records des jeux (§12, exception acceptée pour #108) : pour chaque phrase **du projet**, par disposition et par
 * langue, le temps par mot de la meilleure course, et les badges obtenus. Ni temps par lettre, ni date, ni texte
 * tapé, ni historique des courses : les records sont rangés par clé, sans trace de l'ordre où ils ont été établis.
 *
 * Chaque record porte une empreinte (CRC-32) du texte de sa phrase : si le texte change sous le même numéro, le
 * record est ignoré, puis remplacé par la course suivante.
 *
 * Non thread-safe : fil de l'interface.
 */
class GameRecords {

    private class Record(val print: Long, val wordMs: List<Int>)

    private val records = TreeMap<String, Record>()
    private val earned = LinkedHashSet<Badge>()

    val badges: Set<Badge> get() = earned

    /** Nombre de phrases qui ont un record. */
    val size: Int get() = records.size

    /** Le record de la phrase, ou `null` : aucun, ou établi sur un autre texte ou un autre nombre de mots. */
    fun ghost(disposition: TrainingDisposition, language: String, sentence: TrainingSentence, wordCount: Int): Ghost? =
        record(disposition, language, sentence)?.wordMs?.takeIf { it.size == wordCount }?.let(::Ghost)

    private fun record(disposition: TrainingDisposition, language: String, sentence: TrainingSentence): Record? =
        records[key(disposition, language, sentence.id)]?.takeIf { it.print == printOf(sentence) }

    /**
     * Juge une course terminée : le record n'est remplacé que par une course d'une traite, assez juste et plus rapide
     * corrections comprises. [sentences] sont les phrases de la langue, pour le badge de l'alphabet.
     */
    fun submit(
        disposition: TrainingDisposition,
        language: String,
        sentence: TrainingSentence,
        result: RaceResult,
        sentences: List<TrainingSentence>,
    ): Submission {
        val record = ghost(disposition, language, sentence, result.netWordMs.size)?.totalMs
        val outcome = when {
            result.interrupted -> RaceOutcome.INTERRUPTED
            result.errorRate > MAX_ERROR_RATE -> RaceOutcome.TOO_MANY_ERRORS
            record == null -> RaceOutcome.FIRST_RECORD
            result.netMs < record -> RaceOutcome.RECORD_BEATEN
            else -> RaceOutcome.NOT_BEATEN
        }
        if ((outcome == RaceOutcome.FIRST_RECORD || outcome == RaceOutcome.RECORD_BEATEN) && result.netMs > 0) {
            put(key(disposition, language, sentence.id), Record(printOf(sentence), result.netWordMs.toList()))
        }
        val new = ArrayList<Badge>()
        fun award(badge: Badge, deserved: Boolean) {
            if (deserved && earned.add(badge)) new += badge
        }
        award(Badge.FIRST_RACE, true)
        award(Badge.RECORD_BEATEN, outcome == RaceOutcome.RECORD_BEATEN)
        award(Badge.FLAWLESS, result.errors == 0 && !result.interrupted)
        award(Badge.ALPHABET, disposition == TrainingDisposition.EXTREME_ALPHABETIC && coversAlphabet(language, sentences))
        return Submission(outcome, record, new)
    }

    private fun coversAlphabet(language: String, sentences: List<TrainingSentence>): Boolean {
        val letters = HashSet<Char>()
        for (sentence in sentences) {
            if (record(TrainingDisposition.EXTREME_ALPHABETIC, language, sentence) == null) continue
            FoldedText.of(sentence.text).text.toCollection(letters)
        }
        letters.retainAll { it in 'a'..'z' }
        return letters.size == LETTERS
    }

    private fun put(key: String, record: Record) {
        if (key !in records && records.size >= MAX_RECORDS) records.pollFirstEntry()
        records[key] = record
    }

    private fun printOf(sentence: TrainingSentence): Long =
        CRC32().apply { update(sentence.text.toByteArray(Charsets.UTF_8)) }.value

    fun serialize(): String = buildString {
        append(VERSION).append(';').append(earned.sorted().joinToString(",") { it.storedName })
        for ((key, record) in records) {
            append('\n').append(key).append(';').append(record.print.toString(HEX))
            append(';').append(record.wordMs.joinToString(","))
        }
    }

    private fun key(disposition: TrainingDisposition, language: String, sentence: Long): String =
        "${disposition.storedName};$language;$sentence"

    companion object {
        /** Part de corrections au-delà de laquelle une course ne vaut pas un record. */
        const val MAX_ERROR_RATE = 0.10

        /** Quatre langues, trois dispositions, 200 phrases. */
        const val MAX_RECORDS = 2400

        /** Au-delà, le stockage est tenu pour abîmé. */
        const val MAX_CHARS = 1_500_000

        private const val VERSION = "g1"
        private const val LETTERS = 26
        private const val HEX = 16
        private const val MAX_PRINT = 0xFFFF_FFFFL
        private val LANGUAGE = Regex("[a-z]{2,3}")

        /**
         * Lit une forme enregistrée. Tolérante : absente, d'une autre version ou démesurée, elle donne un état vide ;
         * une ligne abîmée est ignorée, les autres sont gardées.
         */
        fun parse(stored: String?): GameRecords {
            val state = GameRecords()
            if (stored == null || stored.length > MAX_CHARS) return state
            val lines = stored.split('\n')
            val header = lines.first().split(';')
            if (header.size != 2 || header[0] != VERSION) return state
            val names = header[1].split(',')
            Badge.entries.filterTo(state.earned) { it.storedName in names }
            for (line in lines.drop(1)) state.read(line)
            return state
        }

        private fun GameRecords.read(line: String) {
            val parts = line.split(';')
            if (parts.size != 5) return
            val disposition = TrainingDisposition.of(parts[0]) ?: return
            val language = parts[1].takeIf { LANGUAGE.matches(it) } ?: return
            val sentence = parts[2].toLongOrNull()?.takeIf { it > 0 } ?: return
            val print = parts[3].toLongOrNull(HEX)?.takeIf { it in 0..MAX_PRINT } ?: return
            val fields = parts[4].split(',')
            if (fields.size > Race.MAX_WORDS) return
            val wordMs = fields.map { field -> field.toIntOrNull()?.takeIf { it in 0..Race.MAX_WORD_MS } ?: return }
            if (wordMs.all { it == 0 }) return
            put(key(disposition, language, sentence), Record(print, wordMs))
        }
    }
}
