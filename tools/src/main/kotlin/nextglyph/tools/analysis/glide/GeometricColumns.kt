package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideColumns
import nextglyph.engine.glide.GlideGeometry
import nextglyph.engine.glide.GlideLayout
import nextglyph.engine.glide.Point
import kotlin.math.min

/**
 * Colonnes du décodeur par la position seule, mesuré par G1. Pour chaque préfixe, `D[t]` est le coût minimal quand la
 * dernière lettre est atteinte au point `t`. Prolonger de la lettre `a` à la lettre `b` coûte la distance quadratique des
 * points parcourus au segment `a → b`, plus [GlideConfig.keyWeight] fois la distance quadratique du point d'arrivée à
 * `b` : `D'[t] = C[t] + min_{t' ≤ t}(D[t'] − C[t']) + keyWeight × kd_b[t] − keyBonus`, `C` étant les sommes cumulées du
 * segment. Sans [GlideConfig.keyBonus], chaque lettre ne peut que coûter et les mots courts sont favorisés à tort.
 * Les distances aux touches et les sommes cumulées des segments sont calculées au besoin.
 */
internal class GeometricColumns(private val points: List<Point>, private val layout: GlideLayout, private val config: GlideConfig) : GlideColumns {
    private val keys = arrayOfNulls<DoubleArray>(GlideLayout.LETTERS)

    /** Le coût du trajet ne dépend pas du nombre de points : il est ramené à [GlideConfig.REFERENCE_POINTS]. */
    private val scale = GlideConfig.REFERENCE_POINTS.toDouble() / points.size
    private val segments = arrayOfNulls<DoubleArray>(GlideLayout.LETTERS * GlideLayout.LETTERS)

    fun key(b: Int): DoubleArray = keys[b] ?: layout.centre(b).let { c ->
        DoubleArray(points.size) { GlideGeometry.squaredToNeighbourhood(points, it, c) }
    }.also { keys[b] = it }

    fun segment(a: Int, b: Int): DoubleArray = segments[a * GlideLayout.LETTERS + b] ?: run {
        var sum = 0.0
        DoubleArray(points.size) {
            sum += scale * GlideGeometry.squaredToSegment(points[it], layout.centre(a), layout.centre(b))
            sum
        }.also { segments[a * GlideLayout.LETTERS + b] = it }
    }

    /** Colonne de la première lettre [a] : elle est au premier point. */
    override fun first(a: Int): DoubleArray = DoubleArray(points.size) { if (it == 0) config.keyWeight * key(a)[0] else Double.POSITIVE_INFINITY }

    override fun extend(column: DoubleArray, a: Int, b: Int): DoubleArray {
        if (a == b) return column
        val sums = segment(a, b)
        val kd = key(b)
        var best = Double.POSITIVE_INFINITY
        return DoubleArray(column.size) {
            best = min(best, column[it] - sums[it])
            sums[it] + best + config.keyWeight * kd[it] - config.keyBonus
        }
    }

    override fun cost(column: DoubleArray): Double = column.last()

    override fun floor(column: DoubleArray): Double = column.min()
}
