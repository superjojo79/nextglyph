package nextglyph.engine.glide

import kotlin.math.hypot

/** Géométrie des tracés : rééchantillonnage et distances à une ligne brisée. */
object GlideGeometry {

    /** Carré de la distance de [p] au segment [[a], [b]] (un point si `a == b`). */
    fun squaredToSegment(p: Point, a: Point, b: Point): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val length = dx * dx + dy * dy
        val t = if (length == 0.0) 0.0 else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0.0, 1.0)
        val ex = p.x - a.x - t * dx
        val ey = p.y - a.y - t * dy
        return ex * ex + ey * ey
    }

    fun distance(a: Point, b: Point): Double = hypot(a.x - b.x, a.y - b.y)

    /**
     * [count] points à pas constant le long de la ligne brisée [path], extrémités comprises ; un tracé sans longueur
     * (un seul point, ou des points confondus) donne [count] fois ce point.
     *
     * @throws IllegalArgumentException si [path] est vide ou [count] inférieur à 2.
     */
    fun resample(path: List<Point>, count: Int): List<Point> {
        require(path.isNotEmpty()) { "Le tracé ne doit pas être vide." }
        require(count >= 2) { "Au moins deux points sont attendus ($count)." }
        val lengths = DoubleArray(path.size)
        for (i in 1 until path.size) lengths[i] = lengths[i - 1] + distance(path[i - 1], path[i])
        val total = lengths.last()
        if (total == 0.0) return List(count) { path[0] }
        var segment = 1
        return List(count) { k ->
            val wanted = total * k / (count - 1)
            while (segment < path.size - 1 && lengths[segment] < wanted) segment++
            val from = path[segment - 1]
            val to = path[segment]
            val span = lengths[segment] - lengths[segment - 1]
            val t = if (span == 0.0) 1.0 else ((wanted - lengths[segment - 1]) / span).coerceIn(0.0, 1.0)
            Point(from.x + t * (to.x - from.x), from.y + t * (to.y - from.y))
        }
    }
}
