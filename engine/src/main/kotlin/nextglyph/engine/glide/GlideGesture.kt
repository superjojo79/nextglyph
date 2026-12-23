package nextglyph.engine.glide

import nextglyph.engine.layout.KeyboardGeometry
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Suivi d'un doigt qui glisse, en pixels, sans allocation par point ni horodatage. Au-delà de [MAX_POINTS] points, un
 * point sur deux est gardé. Le tracé ne vit qu'en mémoire ; [clear] l'oublie.
 */
class GlideGesture {
    private var xs = FloatArray(INITIAL_POINTS)
    private var ys = FloatArray(INITIAL_POINTS)
    private var unit = 1f
    private var row = 1f

    /** Nombre de points suivis. */
    var count: Int = 0
        private set

    /** Vrai dès que le doigt s'est assez éloigné du départ pour un glissement ; le reste jusqu'au prochain départ. */
    var active: Boolean = false
        private set

    /**
     * Commence un tracé en ([x], [y]) ; [unitPx] : largeur d'une touche de lettre, [rowPx] : hauteur d'une rangée,
     * espacement compris.
     *
     * @throws IllegalArgumentException si une dimension n'est pas strictement positive.
     */
    fun start(x: Float, y: Float, unitPx: Float, rowPx: Float) {
        require(unitPx > 0f && rowPx > 0f) { "Les dimensions d'une touche doivent être strictement positives ($unitPx, $rowPx)." }
        clear()
        unit = unitPx
        row = rowPx
        append(x, y)
    }

    /** Ajoute un point ; sans effet avant [start]. */
    fun add(x: Float, y: Float) {
        if (count == 0) return
        append(x, y)
        if (!active) active = distance(0, count - 1) >= ACTIVE_UNITS
    }

    fun x(i: Int): Float = xs[checked(i)]

    fun y(i: Int): Float = ys[checked(i)]

    /** Oublie le tracé. */
    fun clear() {
        xs.fill(0f)
        ys.fill(0f)
        count = 0
        active = false
    }

    /**
     * Vrai si le tracé est un trait vers le haut : montée nette de plus de 0,6 rangée, au moins aussi grande que l'écart
     * horizontal, et presque droite.
     */
    val isUpStroke: Boolean
        get() {
            if (count < 2) return false
            val last = count - 1
            val rise = (ys[0] - ys[last]) / row
            if (rise <= UP_ROWS || abs(xs[last] - xs[0]) / unit > rise * GlideLayout.ROW_UNITS) return false
            var length = 0.0
            for (i in 1 until count) length += distance(i - 1, i)
            return length <= distance(0, last) * STRAIGHTNESS
        }

    /**
     * Le tracé sur [geometry], dont le bord haut est à l'ordonnée [topPx] du repère des points ; `null` s'il compte moins
     * de deux points ou s'il manque une lettre à la disposition.
     */
    fun trace(geometry: KeyboardGeometry, topPx: Float): GlideTrace? {
        if (count < 2) return null
        val layout = GlideLayout.of(geometry) ?: return null
        val toUnits = GlideLayout.converter(geometry)
        return GlideTrace(List(count) { toUnits(xs[it], ys[it] - topPx) }, layout)
    }

    private fun checked(i: Int): Int {
        if (i !in 0 until count) throw IndexOutOfBoundsException("Point $i hors du tracé ($count points).")
        return i
    }

    private fun distance(a: Int, b: Int): Double =
        hypot((xs[b] - xs[a]).toDouble() / unit, (ys[b] - ys[a]).toDouble() / row * GlideLayout.ROW_UNITS)

    private fun append(x: Float, y: Float) {
        if (count == MAX_POINTS) {
            count /= 2
            for (i in 0 until count) {
                xs[i] = xs[2 * i]
                ys[i] = ys[2 * i]
            }
        }
        if (count == xs.size) {
            xs = xs.copyOf(xs.size * 2)
            ys = ys.copyOf(ys.size * 2)
        }
        xs[count] = x
        ys[count] = y
        count++
    }

    companion object {
        const val MAX_POINTS: Int = 4096
        private const val INITIAL_POINTS = 64
        private const val ACTIVE_UNITS = 0.9
        private const val UP_ROWS = 0.6f
        private const val STRAIGHTNESS = 1.15
    }
}
