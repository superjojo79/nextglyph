package nextglyph.engine.training.game

import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.training.TrainingDisposition
import java.util.TreeMap

/** @property bestBefore meilleur score d'avant la séance, `null` s'il n'y en avait pas. */
class DictationSubmission(val bestBefore: Int?, val newBest: Boolean)

/**
 * Meilleurs scores des « mots dictés » (§12) : un nombre par disposition, ordre AZERTY ou QWERTY (sauf en grille
 * alphabétique) et langue. Ni temps, ni date, ni mot, ni historique.
 *
 * Non thread-safe : fil de l'interface.
 */
class DictationScores {

    private val scores = TreeMap<String, Int>()

    val size: Int get() = scores.size

    fun best(disposition: TrainingDisposition, letters: LayoutKind, language: String): Int? =
        scores[key(disposition, letters, language)]

    /** Prend en compte une séance **finie** : une séance quittée n'est pas présentée. Un score nul n'est pas gardé. */
    fun submit(disposition: TrainingDisposition, letters: LayoutKind, language: String, session: DictationSession): DictationSubmission {
        require(session.over) { "La séance n'est pas finie." }
        val key = key(disposition, letters, language)
        val before = scores[key]
        val newBest = session.score > 0 && (before == null || session.score > before)
        if (newBest) put(key, session.score.coerceAtMost(MAX_SCORE))
        return DictationSubmission(before, newBest)
    }

    private fun put(key: String, score: Int) {
        if (key !in scores && scores.size >= MAX_SCORES) scores.pollFirstEntry()
        scores[key] = score
    }

    fun serialize(): String = buildString {
        append(VERSION)
        for ((key, score) in scores) append('\n').append(key).append(';').append(score)
    }

    private fun key(disposition: TrainingDisposition, letters: LayoutKind, language: String): String =
        "${disposition.storedName};${storedLetters(disposition, letters)};$language"

    companion object {
        const val MAX_SCORE: Int = 100_000

        /** Quatre langues et cinq claviers. */
        const val MAX_SCORES: Int = 20

        /** Au-delà, le stockage est tenu pour abîmé. */
        const val MAX_CHARS: Int = 2000

        private const val VERSION = "d1"
        private val LANGUAGE = Regex("[a-z]{2,3}")

        /**
         * Lit une forme enregistrée. Tolérante : absente, d'une autre version ou démesurée, elle donne un état vide ;
         * une ligne abîmée est ignorée, les autres sont gardées.
         */
        fun parse(stored: String?): DictationScores {
            val state = DictationScores()
            if (stored == null || stored.length > MAX_CHARS) return state
            val lines = stored.split('\n')
            if (lines.first() != VERSION) return state
            for (line in lines.drop(1)) state.read(line)
            return state
        }

        private fun DictationScores.read(line: String) {
            val parts = line.split(';')
            if (parts.size != 4) return
            val disposition = TrainingDisposition.of(parts[0]) ?: return
            val letters = LayoutKind.entries.firstOrNull { storedLetters(disposition, it) == parts[1] } ?: return
            val language = parts[2].takeIf { LANGUAGE.matches(it) } ?: return
            val score = parts[3].toIntOrNull()?.takeIf { it in 1..MAX_SCORE } ?: return
            put(key(disposition, letters, language), score)
        }
    }
}
