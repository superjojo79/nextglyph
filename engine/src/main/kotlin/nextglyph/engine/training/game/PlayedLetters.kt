package nextglyph.engine.training.game

import nextglyph.engine.layout.LayoutKind

/**
 * Ordre AZERTY ou QWERTY d'une course ou d'une partie : celui que le clavier affiche à la première frappe. Il entre
 * dans la clé d'un record et ne doit plus changer (§5.18, §5.19). Non thread-safe : fil de l'interface.
 */
class PlayedLetters {

    /** L'ordre retenu, ou `null` avant la première frappe. */
    var value: LayoutKind? = null
        private set

    /** Note l'ordre [shown] à cette frappe ; faux s'il n'est plus celui de la première. */
    fun accept(shown: LayoutKind): Boolean = (value ?: shown.also { value = it }) == shown

    fun reset() {
        value = null
    }
}
