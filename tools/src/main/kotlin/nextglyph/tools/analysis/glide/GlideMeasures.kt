package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideGeometry
import nextglyph.engine.glide.Point
import kotlin.math.min

// Distances propres aux mesures hors ligne ; la géométrie commune est dans le moteur.

/**
 * Carré de la distance de [key] à la portion du tracé [points] autour du point [t] : les deux demi-segments qui le
 * touchent. Une touche franchie entre deux points n'est ainsi pas jugée manquée.
 */
internal fun GlideGeometry.squaredToNeighbourhood(points: List<Point>, t: Int, key: Point): Double {
    val p = points[t]
    var best = squaredToSegment(key, p, p)
    if (t > 0) best = min(best, squaredToSegment(key, middle(points[t - 1], p), p))
    if (t < points.size - 1) best = min(best, squaredToSegment(key, p, middle(p, points[t + 1])))
    return best
}

private fun middle(a: Point, b: Point) = Point((a.x + b.x) / 2, (a.y + b.y) / 2)

/** Moyenne, sur les [points], du carré de la distance à la ligne brisée [path] (non vide). */
private fun GlideGeometry.meanSquared(points: List<Point>, path: List<Point>): Double = points.sumOf { p ->
    if (path.size == 1) squaredToSegment(p, path[0], path[0]) else (1 until path.size).minOf { squaredToSegment(p, path[it - 1], path[it]) }
} / points.size

/**
 * Écart entre le [trace] rééchantillonné et le chemin idéal (les centres des lettres reliés) : la plus grande des
 * deux distances quadratiques moyennes, du tracé vers le chemin et du chemin (rééchantillonné) vers le tracé, pour
 * qu'un tracé qui ne parcourt qu'une partie du mot ne passe pas pour fidèle. Indépendant du décodeur.
 */
internal fun GlideGeometry.deviation(trace: List<Point>, ideal: List<Point>): Double =
    maxOf(meanSquared(trace, ideal), meanSquared(resample(ideal, trace.size.coerceAtLeast(2)), trace))
