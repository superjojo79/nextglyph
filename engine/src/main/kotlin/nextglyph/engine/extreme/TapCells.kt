package nextglyph.engine.extreme

import nextglyph.engine.session.TapOffset

/** Cases des lettres d'une géométrie : où une frappe est tombée par rapport à la touche d'une lettre quelconque. */
fun interface TapCells {
    /** Décalage de la frappe ([x], [y]) par rapport à la case de [letter] ; `null` si la géométrie ne la porte pas. */
    fun offsetOf(letter: Char, x: Float, y: Float): TapOffset?
}
