package nextglyph.engine.training.game

import nextglyph.engine.layout.LayoutKind

/**
 * Fantôme d'une course et ordre des lettres auquel il appartient (§5.18). Il est lu au départ sous l'ordre affiché ;
 * l'ordre n'est figé qu'à la première frappe, où le fantôme est relu s'il a changé entre les deux. [read] donne le
 * record rangé sous un ordre. Non thread-safe : fil de l'interface.
 */
class RaceGhost(private val read: (LayoutKind) -> Ghost?) {

    private val played = PlayedLetters()
    private var readUnder: LayoutKind? = null

    var ghost: Ghost? = null
        private set

    /** L'ordre figé, ou `null` avant la première frappe. */
    val letters: LayoutKind?
        get() = played.value

    /** Départ, ou reprise à zéro : l'ordre redevient libre. */
    fun start(shown: LayoutKind) {
        played.reset()
        readUnder = shown
        ghost = read(shown)
    }

    /** Une frappe sous l'ordre [shown] ; faux s'il n'est plus celui de la première. */
    fun accept(shown: LayoutKind): Boolean {
        if (!played.accept(shown)) return false
        if (shown != readUnder) {
            readUnder = shown
            ghost = read(shown)
        }
        return true
    }
}
