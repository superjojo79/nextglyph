package nextglyph.engine.extreme

import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.session.TapOffset
import kotlin.math.hypot

/**
 * Cases de la zone des lettres du mode extrême dans une géométrie donnée (issue #106, §5.15) : position du centre et
 * taille de chacune des 27 cases de la grille, pour exprimer une frappe **relativement à la case d'une lettre
 * quelconque** (l'étiquette d'un mot validé n'est pas forcément la lettre décodée) et savoir si une lettre active
 * en est voisine.
 *
 * Construit une fois par géométrie (à la création de la vue ou au changement de taille), jamais à la frappe.
 */
class ExtremeCells(val geometry: KeyboardGeometry) : TapCells {

    private val centerX = DoubleArray(AlphabeticGrid.SIZE)
    private val centerY = DoubleArray(AlphabeticGrid.SIZE)
    private val width = DoubleArray(AlphabeticGrid.SIZE)
    private val height = DoubleArray(AlphabeticGrid.SIZE)

    /** Disposition de la géométrie, qui doit être une disposition du mode extrême. */
    val layout = geometry.layout

    init {
        val zone = ExtremeZone(layout)
        for (g in 0 until AlphabeticGrid.SIZE) {
            val flat = zone.flatOfGrid[g]
            val rect = geometry.rows[zone.row[flat]][zone.keyIndex[flat]]
            centerX[g] = rect.centerX.toDouble()
            centerY[g] = rect.centerY.toDouble()
            width[g] = rect.width.toDouble()
            height[g] = rect.height.toDouble()
        }
    }

    /**
     * Position de la frappe ([x], [y]) (pixels, repère de la géométrie) par rapport au centre de la case de [letter],
     * en fraction de sa largeur et de sa hauteur, comme `TapOffset.of` ; `null` si [letter] n'est pas une case de la
     * grille.
     */
    override fun offsetOf(letter: Char, x: Float, y: Float): TapOffset? {
        val g = AlphabeticGrid.indexOf(letter)
        if (g < 0) return null
        return TapOffset((x - centerX[g]) / width[g], (y - centerY[g]) / height[g])
    }

    /**
     * Vrai si une autre lettre de [mask] a sa case à moins de [radius] cases de celle de [letter] (distance entre
     * centres, mesurée en largeurs et hauteurs de case) : une frappe sur [letter] discrimine alors vraiment entre
     * deux lettres possibles. Faux si [letter] n'est pas une case de la grille.
     */
    fun hasActiveNeighbour(letter: Char, mask: Int, radius: Double = NEIGHBOUR_RADIUS): Boolean {
        val g = AlphabeticGrid.indexOf(letter)
        if (g < 0) return false
        for (other in 0 until AlphabeticGrid.SIZE) {
            if (other == g || !AlphabeticGrid.isActive(mask, other)) continue
            val dx = (centerX[other] - centerX[g]) / width[g]
            val dy = (centerY[other] - centerY[g]) / height[g]
            if (hypot(dx, dy) <= radius) return true
        }
        return false
    }

    companion object {
        /** Rayon de voisinage, en cases : les huit cases qui entourent une lettre (diagonales à 1,41) sont voisines, la deuxième couronne ne l'est pas. */
        const val NEIGHBOUR_RADIUS: Double = 1.5
    }
}
