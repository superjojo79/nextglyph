package nextglyph.ime.view

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import nextglyph.engine.extreme.ExtremeKeyboard
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardLayout

/**
 * Aides au dessin de la zone des lettres du mode extrême (§5.15), hors de [KeyboardView] : positions des cases en unités
 * de rangée, voisines de chaque case (pour le débordement des lettres agrandies dans les cases inactives voisines) et
 * contour pointillé des lettres inactives (l'état ne repose pas sur la seule couleur, §13).
 *
 * Les touches ne bougent pas : toutes les positions viennent des largeurs au repos de [keyboard]. L'état « inactif »
 * est celui de l'image **affichée** (opacité du fond nulle), qui peut retarder sur l'ensemble logique pendant le gel.
 */
internal class ExtremeKeyboardRenderer(private val keyboard: ExtremeKeyboard, density: Float) {

    private val layout: KeyboardLayout = keyboard.layout
    private val size = keyboard.zoneSize

    /** Bord gauche et droit de chaque case de la zone, en unités de rangée. */
    private val leftUnits = FloatArray(size)
    private val rightUnits = FloatArray(size)

    /** Case au-dessus et au-dessous de chaque case (index à plat), ou −1 hors de la zone. */
    private val above = IntArray(size) { NONE }
    private val below = IntArray(size) { NONE }

    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = OUTLINE_DP * density
        pathEffect = DashPathEffect(floatArrayOf(DASH_DP * density, DASH_DP * density), 0f)
    }

    init {
        var flat = 0
        val starts = IntArray(ExtremeLayouts.LETTER_ROWS)
        for (r in 0 until ExtremeLayouts.LETTER_ROWS) {
            starts[r] = flat
            var edge = layout.rows[r].leadingInset
            for (key in layout.rows[r].keys) {
                leftUnits[flat] = edge
                edge += key.restWidth
                rightUnits[flat] = edge
                flat++
            }
        }
        for (i in 0 until size) {
            val r = keyboard.zoneRow(i)
            val centre = (leftUnits[i] + rightUnits[i]) / 2f
            if (r > 0) above[i] = at(r - 1, centre, starts)
            if (r < ExtremeLayouts.LETTER_ROWS - 1) below[i] = at(r + 1, centre, starts)
        }
    }

    /** Case de la rangée [row] qui contient l'abscisse [unit], ou −1. */
    private fun at(row: Int, unit: Float, starts: IntArray): Int {
        val end = if (row + 1 < starts.size) starts[row + 1] else size
        for (i in starts[row] until end) if (unit >= leftUnits[i] && unit < rightUnits[i]) return i
        return NONE
    }

    /** Bord gauche de la case [flat], en unités de rangée. */
    fun leftUnit(flat: Int): Float = leftUnits[flat]

    /** Bord droit de la case [flat], en unités de rangée. */
    fun rightUnit(flat: Int): Float = rightUnits[flat]

    /** Vrai si la case [flat] est inactive à l'écran : emplacement vide, ou lettre dont le fond a disparu. */
    fun isInactive(flat: Int): Boolean {
        if (keyboard.zoneKey(flat).kind == KeyKind.EMPTY) return true
        return keyboard.frame.opacity(keyboard.zoneRow(flat), keyboard.zoneKeyIndex(flat)) < INACTIVE_OPACITY
    }

    /** Vrai si la voisine à gauche de [flat] est une case inactive (ou s'il n'y en a pas : bord de la zone). */
    fun leftInactive(flat: Int): Boolean = flat > 0 && keyboard.zoneRow(flat - 1) == keyboard.zoneRow(flat) && isInactive(flat - 1)

    fun rightInactive(flat: Int): Boolean =
        flat + 1 < size && keyboard.zoneRow(flat + 1) == keyboard.zoneRow(flat) && isInactive(flat + 1)

    fun aboveInactive(flat: Int): Boolean = above[flat] != NONE && isInactive(above[flat])

    fun belowInactive(flat: Int): Boolean = below[flat] != NONE && isInactive(below[flat])

    /** Contour pointillé de [rect] (couleur [color], opacité [alpha] sur 255), pour une lettre inactive. */
    fun drawInactiveOutline(canvas: Canvas, rect: RectF, corner: Float, color: Int, alpha: Int) {
        outlinePaint.color = color
        outlinePaint.alpha = alpha
        canvas.drawRoundRect(rect, corner, corner, outlinePaint)
    }

    private companion object {
        const val NONE = -1

        /** Sous cette opacité de fond affichée, la lettre est considérée comme inactive. */
        const val INACTIVE_OPACITY = 0.2f
        const val OUTLINE_DP = 1f
        const val DASH_DP = 3f
    }
}
