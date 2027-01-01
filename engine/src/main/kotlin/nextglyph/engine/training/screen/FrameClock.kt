package nextglyph.engine.training.screen

/** Temps de jeu écoulé d'une image à la suivante, en millisecondes entières sans en perdre. */
class FrameClock {

    private var last: Long? = null

    /** Repart : l'image suivante ne compte aucun temps. */
    fun reset() {
        last = null
    }

    /** Millisecondes entières depuis l'image précédente ; le reste compte à l'image suivante. */
    fun elapsedMs(frameNanos: Long): Long {
        val previous = last
        if (previous == null) {
            last = frameNanos
            return 0
        }
        val elapsed = (frameNanos - previous) / NANOS_PER_MS
        last = previous + elapsed * NANOS_PER_MS
        return elapsed
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
    }
}
