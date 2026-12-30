package nextglyph.engine.training

import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.stats.KeyHeatmap
import kotlin.math.roundToLong

/**
 * Résultats d'entraînement d'une disposition (§12) : des **agrégats seulement** — nombre de séances, dernier et
 * meilleur score, disposition des lettres de la dernière séance, et par lettre `a`–`z` le nombre d'essais et de
 * ratés. Ni texte, ni séquence, ni horodatage.
 *
 * Non thread-safe : fil de l'interface.
 */
class TrainingResults {

    /** Séances terminées. */
    var sessions: Int = 0
        private set

    var last: TrainingScore? = null
        private set

    /** Séance de plus grande vitesse nette ([TrainingScore.netWordsPerMinute]). */
    var best: TrainingScore? = null
        private set

    /** Disposition des lettres du clavier pendant la dernière séance : celle que la carte par touche dessine. */
    var layout: LayoutKind? = null
        private set

    private val attempts = IntArray(LETTERS)
    private val misses = IntArray(LETTERS)

    fun attemptsOf(letter: Char): Int = if (letter in 'a'..'z') attempts[letter - 'a'] else 0

    fun missesOf(letter: Char): Int = if (letter in 'a'..'z') misses[letter - 'a'] else 0

    /**
     * Enregistre une séance terminée, tapée sur la disposition [layout] ; sans effet (faux) si aucune de ses phrases
     * n'a de durée.
     */
    fun record(outcomes: List<AttemptOutcome>, layout: LayoutKind): Boolean {
        val score = TrainingScore.of(outcomes) ?: return false
        sessions++
        this.layout = layout
        last = score
        val previous = best
        if (previous == null || score.netWordsPerMinute > previous.netWordsPerMinute) best = score
        for (outcome in outcomes) {
            for (i in 0 until LETTERS) {
                attempts[i] += outcome.letterAttempts[i]
                misses[i] += outcome.letterMisses[i]
            }
        }
        // Même borne que la carte de frappe : le stockage est borné et le récent pèse davantage.
        for (i in 0 until LETTERS) {
            while (attempts[i] >= KeyHeatmap.MAX_TAPS || misses[i] >= KeyHeatmap.MAX_TAPS) {
                attempts[i] /= 2
                misses[i] /= 2
            }
        }
        return true
    }

    /** Part de ratés par lettre, sous la forme lue par la vue de la carte de frappe. */
    fun heatmap(): KeyHeatmap = KeyHeatmap.ofLetterCounts(attempts, misses)

    fun serialize(): String = buildString {
        append(VERSION).append(';').append(sessions)
        append(';').append(encode(last)).append(';').append(encode(best))
        append(';').append(attempts.joinToString(","))
        append(';').append(misses.joinToString(","))
        append(';').append(layout?.name ?: NONE)
    }

    private fun encode(score: TrainingScore?): String =
        if (score == null) NONE else "${(score.wordsPerMinute * SCALE).roundToLong()},${(score.errorRate * SCALE).roundToLong()}"

    companion object {
        private const val VERSION = "t1"
        private const val NONE = "-"
        private const val SCALE = 10_000.0
        private const val LETTERS = 26

        /** Lit une forme enregistrée ; tolérante : absente, d'une autre version ou abîmée, donne des résultats vides. */
        fun parse(stored: String?): TrainingResults {
            val results = TrainingResults()
            val parts = stored?.split(';') ?: return results
            if (parts.size != 7 || parts[0] != VERSION) return results
            val sessions = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return results
            val last = score(parts[2]) ?: return results
            val best = score(parts[3]) ?: return results
            val attempts = counts(parts[4]) ?: return results
            val misses = counts(parts[5]) ?: return results
            val layout = LayoutKind.entries.firstOrNull { it.name == parts[6] } ?: return results
            results.sessions = sessions
            results.last = last
            results.best = best
            results.layout = layout
            attempts.copyInto(results.attempts)
            misses.copyInto(results.misses)
            return results
        }

        private fun score(stored: String): TrainingScore? {
            val fields = stored.split(',')
            if (fields.size != 2) return null
            val speed = fields[0].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val errors = fields[1].toLongOrNull()?.takeIf { it in 0..SCALE.toLong() } ?: return null
            return TrainingScore(speed / SCALE, errors / SCALE)
        }

        private fun counts(stored: String): IntArray? {
            val fields = stored.split(',')
            if (fields.size != LETTERS) return null
            return IntArray(LETTERS) { fields[it].toIntOrNull()?.takeIf { v -> v in 0 until KeyHeatmap.MAX_TAPS } ?: return null }
        }
    }
}
