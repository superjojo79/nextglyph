package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.predict.TypedTap
import kotlin.math.ln

/**
 * Vraisemblance d'une frappe sachant la lettre voulue, pour le décodeur à canal bruité (issue #104, §10.4) :
 * gaussienne 2D centrée sur la touche au repos décalée par le modèle spatial appris, `σx = σ · largeur · échelle`,
 * `σy = σ · échelle`, dans le repère en unités de touche de `SpatialSubstitution` (`x` en largeurs de lettre,
 * `y` en rangées). C'est le modèle des mesures NC1 et NC2 (`docs/analysis/NC2-fautes-structure-modele-extreme.md`).
 *
 * Construit une fois par prédicteur : les centres au repos sont précalculés.
 */
class NoisyTapModel(layout: KeyboardLayout, private val sigma: Double) {

    private val present = BooleanArray(LETTERS)
    private val centerX = DoubleArray(LETTERS)
    private val centerY = DoubleArray(LETTERS)
    private val width = DoubleArray(LETTERS)

    init {
        require(sigma > 0.0 && sigma.isFinite()) { "L'écart-type doit être strictement positif ($sigma)." }
        for ((r, row) in layout.rows.withIndex()) {
            var edge = row.leadingInset.toDouble()
            for (key in row.keys) {
                val c = key.label.singleOrNull()
                if (key.kind == KeyKind.LETTER && c != null && c in 'a'..'z' && !present[c - 'a']) {
                    val i = c - 'a'
                    present[i] = true
                    centerX[i] = edge + key.restWidth / 2.0
                    centerY[i] = r.toDouble()
                    width[i] = key.restWidth.toDouble()
                }
                edge += key.restWidth
            }
        }
    }

    /**
     * Logarithme de la densité de [tap] si la lettre voulue est [intended] ([typed] : le caractère tapé). Sans
     * position connue ([tap] `null`) ou hors de la disposition : 0 si [intended] est le caractère tapé,
     * [NO_TAP_MISMATCH] sinon.
     */
    fun logLikelihood(tap: TypedTap?, typed: Char, intended: Char, spatial: TapSpatialModel): Double {
        if (tap == null || tap.letter !in 'a'..'z' || intended !in 'a'..'z') return otherLogLikelihood(typed, intended)
        val t = tap.letter - 'a'
        val c = intended - 'a'
        if (!present[t] || !present[c]) return otherLogLikelihood(typed, intended)
        val px = centerX[t] + tap.dx * width[t]
        val py = centerY[t] + tap.dy
        val sx = sigma * width[c] * spatial.sigmaScaleX(intended)
        val sy = sigma * spatial.sigmaScaleY(intended)
        val dx = (px - centerX[c] - spatial.offsetX(intended) * width[c]) / sx
        val dy = (py - centerY[c] - spatial.offsetY(intended)) / sy
        return -(dx * dx + dy * dy) / 2 - ln(sx * sy)
    }

    /** Sans position exploitable : 0 si [intended] est le caractère tapé, [NO_TAP_MISMATCH] sinon. */
    fun otherLogLikelihood(typed: Char, intended: Char): Double = if (typed == intended) 0.0 else NO_TAP_MISMATCH

    companion object {
        private const val LETTERS = 26

        /** Pénalité d'un caractère différent du tapé quand la position de la frappe est inconnue. */
        const val NO_TAP_MISMATCH: Double = -12.0
    }
}
