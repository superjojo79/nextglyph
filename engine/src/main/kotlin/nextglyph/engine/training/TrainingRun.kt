package nextglyph.engine.training

/**
 * Résultat d'une séance ou d'une phrase.
 *
 * @property wordsPerMinute mots de cinq caractères par minute.
 * @property errorRate part d'erreurs, de 0 à 1.
 */
data class TrainingScore(val wordsPerMinute: Double, val errorRate: Double) {

    /** Vitesse diminuée de la part d'erreurs : sert à choisir la meilleure séance, qu'une frappe bâclée ne gagne pas. */
    val netWordsPerMinute: Double get() = wordsPerMinute * (1.0 - errorRate)

    companion object {
        private const val CHARS_PER_WORD = 5.0
        private const val MS_PER_MINUTE = 60_000.0

        /**
         * Score des phrases mesurées, ou `null` si aucune n'a de durée. La première frappe de chaque phrase lance le
         * chronomètre : elle n'est pas comptée dans la vitesse.
         */
        fun of(outcomes: List<AttemptOutcome>): TrainingScore? {
            val timed = outcomes.filter { it.durationMs > 0 && it.typedChars > 1 }
            if (timed.isEmpty()) return null
            val words = timed.sumOf { it.typedChars - 1 } / CHARS_PER_WORD
            val minutes = timed.sumOf { it.durationMs } / MS_PER_MINUTE
            val compared = timed.sumOf { it.comparedChars }
            val errorRate = if (compared == 0) 0.0 else (timed.sumOf { it.errors }.toDouble() / compared).coerceAtMost(1.0)
            return TrainingScore(words / minutes, errorRate)
        }
    }
}

/**
 * Séance : des phrases recopiées l'une après l'autre.
 *
 * @param clock horloge monotone, en millisecondes.
 */
class TrainingRun(val sentences: List<TrainingSentence>, private val clock: () -> Long) {

    init {
        require(sentences.isNotEmpty()) { "Une séance a au moins une phrase." }
    }

    private val done = ArrayList<AttemptOutcome>()

    /** Recopie en cours. */
    var attempt: SentenceAttempt = SentenceAttempt(sentences.first().text, clock)
        private set

    /** Position (à partir de 0) de la phrase en cours ; `sentences.size` une fois la séance terminée. */
    val position: Int get() = done.size

    val finished: Boolean get() = done.size == sentences.size

    /** Phrase en cours. */
    val sentence: TrainingSentence get() = sentences[minOf(done.size, sentences.lastIndex)]

    /** Phrases terminées. */
    val outcomes: List<AttemptOutcome> get() = done

    /**
     * Termine la phrase en cours et passe à la suivante ; `null` (rien ne change) si elle est à peine commencée
     * ([SentenceAttempt.incomplete]) ou si du texte a été inséré en bloc.
     */
    fun validate(): AttemptOutcome? {
        if (finished || attempt.incomplete) return null
        val outcome = attempt.finish() ?: return null
        done += outcome
        attempt = SentenceAttempt(sentence.text, clock)
        return outcome
    }

    /** Recommence la phrase en cours (le clavier a changé en route). */
    fun restart() {
        attempt = SentenceAttempt(sentence.text, clock)
    }

    /** Score de la séance ; `null` tant qu'elle n'est pas terminée : une séance abandonnée ne laisse aucun résultat. */
    fun score(): TrainingScore? = if (finished) TrainingScore.of(done) else null
}
