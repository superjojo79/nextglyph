package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.predict.TypedTap
import kotlin.math.ln

/**
 * Vraisemblance d'une frappe sachant la lettre voulue (modèle du canal bruité de l'expérience NC1) : gaussienne 2D
 * centrée sur la touche au repos, `σx = σ · largeur`, `σy = σ`, dans le repère en unités de touche de
 * `SpatialSubstitution` (`x` en largeurs de lettre, `y` en rangées). Sans modèle spatial appris : c'est le décodeur
 * du moteur à son réglage par défaut, tel que la simulation `GaussianTapModel` le suppose.
 */
class TapLikelihood(layout: KeyboardLayout, private val sigma: Double, private val offsets: KeyOffsets = KeyOffsets.NONE) {

    private val present = BooleanArray(LETTERS)
    private val centerX = DoubleArray(LETTERS)
    private val centerY = DoubleArray(LETTERS)
    private val width = DoubleArray(LETTERS)

    init {
        require(sigma > 0.0 && sigma.isFinite()) { "L'écart-type doit être strictement positif ($sigma)." }
        layout.rows.forEachIndexed { r, row ->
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
     * Logarithme de la densité de [tap] si la lettre voulue est [intended]. Sans position ([tap] `null`, mot venu
     * d'ailleurs que du clavier) : 0 si la lettre tapée est la voulue, [NO_TAP_MISMATCH] sinon. Lettre hors de la
     * disposition : [NO_TAP_MISMATCH].
     */
    fun logLikelihood(tap: TypedTap?, typed: Char, intended: Char): Double {
        if (tap == null || tap.letter !in 'a'..'z' || intended !in 'a'..'z') return if (typed == intended) 0.0 else NO_TAP_MISMATCH
        val t = tap.letter - 'a'
        val c = intended - 'a'
        if (!present[t] || !present[c]) return if (typed == intended) 0.0 else NO_TAP_MISMATCH
        val px = centerX[t] + tap.dx * width[t]
        val py = centerY[t] + tap.dy
        val sx = sigma * width[c]
        val sy = sigma
        val dx = (px - centerX[c] - offsets.dx(intended) * width[c]) / sx
        val dy = (py - centerY[c] - offsets.dy(intended)) / sy
        return -(dx * dx + dy * dy) / 2 - ln(sx * sy)
    }

    /**
     * Position de [tap] relative au centre de [intended] : `(dx en largeurs de [intended], dy en rangées)`, ou `null`
     * si la frappe est sans position ou hors de la disposition. Sert à apprendre le décalage de l'utilisateur.
     */
    fun relativeTo(tap: TypedTap?, intended: Char): Pair<Double, Double>? {
        if (tap == null || tap.letter !in 'a'..'z' || intended !in 'a'..'z') return null
        val t = tap.letter - 'a'
        val c = intended - 'a'
        if (!present[t] || !present[c]) return null
        return ((centerX[t] + tap.dx * width[t] - centerX[c]) / width[c]) to (centerY[t] + tap.dy - centerY[c])
    }

    /** Distance entre les centres des touches [a] et [b], en largeurs de touche et rangées (`null` si l'une est hors disposition). */
    fun distance(a: Char, b: Char): Double? {
        if (a !in 'a'..'z' || b !in 'a'..'z') return null
        val i = a - 'a'
        val j = b - 'a'
        if (!present[i] || !present[j]) return null
        val dx = (centerX[i] - centerX[j]) / width[i]
        val dy = centerY[i] - centerY[j]
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    companion object {
        private const val LETTERS = 26

        /** Pénalité d'une lettre différente de la tapée quand on ne sait pas où le doigt s'est posé. */
        const val NO_TAP_MISMATCH: Double = -12.0
    }
}
