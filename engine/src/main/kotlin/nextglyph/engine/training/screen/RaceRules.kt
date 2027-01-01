package nextglyph.engine.training.screen

import nextglyph.engine.training.game.Ghost
import nextglyph.engine.training.game.RaceOutcome

/** Avancement du fantôme à afficher : mots finis et part de la barre, de 0 à 1. */
data class GhostProgress(val wordsDone: Int, val fraction: Double)

/** Décisions d'affichage de « Bats ton record » (spec §5.18). */
object RaceRules {

    /**
     * Avancement du [record] après [elapsedMs] : nul tant que la course n'est pas partie ([started]). Sans les
     * animations du système ([animated] faux), la barre saute d'un mot à l'autre.
     */
    fun ghostProgress(record: Ghost, started: Boolean, elapsedMs: Long, animated: Boolean): GhostProgress {
        if (!started) return GhostProgress(0, 0.0)
        val done = record.wordsAt(elapsedMs)
        val fraction = if (animated) record.progressAt(elapsedMs) else done.toDouble() / record.wordMs.size
        return GhostProgress(done, fraction)
    }

    /**
     * Vrai si le joueur est arrivé avant le fantôme sans battre le record : le fantôme avance au temps net, le
     * joueur au temps du chronomètre ([durationMs]). [recordMs] : le record d'avant la course.
     */
    fun arrivedBeforeGhost(outcome: RaceOutcome, durationMs: Long, recordMs: Long?): Boolean =
        outcome == RaceOutcome.NOT_BEATEN && recordMs != null && durationMs < recordMs
}
