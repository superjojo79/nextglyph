package nextglyph.tools.analysis.glide

import nextglyph.engine.lexicon.LexiconSet
import kotlin.math.ln
import kotlin.math.min

/**
 * Mot proposé pour un tracé : [spatial] est le coût géométrique (`D[N-1]`), [logUnigram] `ln P(mot)` d'après le lexique.
 * Pour une élision (`l'homme`), [elision] vaut `l'` et [logUnigram] est `ln(poids de l'élision × P(homme))`.
 */
class GlideCandidate(val key: String, val elision: String, val spatial: Double, val logUnigram: Double)

/** Mot classé : clé du lexique et score (plus grand = meilleur). */
data class GlideResult(val key: String, val score: Double)

/**
 * Décodeur de glissement par la position seule, mesuré par G1 : les mots du trie du lexique sont alignés sur le tracé
 * rééchantillonné par programmation dynamique. Pour chaque préfixe, `D[t]` est le coût minimal quand la dernière lettre
 * est atteinte au point `t`. Prolonger de la lettre `a` à la lettre `b` coûte la distance quadratique des points
 * parcourus au segment `a → b`, plus [GlideConfig.keyWeight] fois la distance quadratique du point d'arrivée à `b` :
 * `D'[t] = C[t] + min_{t' ≤ t}(D[t'] − C[t']) + keyWeight × kd_b[t] − keyBonus`, `C` étant les sommes cumulées du
 * segment. Sans [GlideConfig.keyBonus], chaque lettre ne peut que coûter et les mots courts sont favorisés à tort.
 * Une lettre répétée, une apostrophe et un trait d'union ne se tracent pas : la colonne est reprise telle quelle.
 *
 * Avec un [network], les colonnes viennent du modèle appris ([LearnedColumns]) ; la recherche et l'a priori sont les mêmes.
 *
 * Le décodeur garde un cache du trie et n'est pas utilisable depuis plusieurs fils.
 */
class GlideDecoder(
    private val lexicons: LexiconSet,
    private val layout: GlideLayout,
    private val config: GlideConfig = GlideConfig(),
    private val nodeLimit: Int = NODE_LIMIT,
    private val network: GlideNetwork? = null,
) {
    init {
        require(nodeLimit >= 1) { "Le cache du trie garde au moins un nœud ($nodeLimit)." }
    }

    private inner class Node(val prefix: String) {
        private val distribution by lazy { lexicons.distribution(prefix) }
        val logEnd: Double by lazy { ln(distribution.endProbability) }
        val letters: CharArray by lazy { distribution.continuations.toCharArray() }
        val logs: DoubleArray by lazy { DoubleArray(letters.size) { ln(distribution.probability(letters[it])) } }
        private val children by lazy { arrayOfNulls<Node>(letters.size) }

        fun child(i: Int): Node = children[i] ?: Node(prefix + letters[i]).also {
            children[i] = it
            nodes++
        }
    }

    private var nodes = 1
    private var root = Node("")

    /** Nombre de nœuds du trie en cache (pour les tests). */
    internal val cachedNodes: Int get() = nodes

    /** Vrai si le dernier [decode] a épuisé [GlideConfig.budget]. */
    var exhausted: Boolean = false
        private set

    /**
     * Élisions de la langue et `ln` de leur poids, `f(e') / initiales`. Le facteur `separator` de la validation au clavier
     * n'y est pas : ne pas tracer l'apostrophe est la règle ici, pas une faute.
     */
    internal val elisions: List<Pair<String, Double>> = elisionWeights()

    private fun elisionWeights(): List<Pair<String, Double>> {
        val list = config.engine.elisions[lexicons.language] ?: return emptyList()
        val initials = lexicons.distribution("")
        val mass = config.engine.elisionInitials.sumOf { initials.probability(it) } * initials.totalMass
        if (mass <= 0.0) return emptyList()
        return list.mapNotNull { elision ->
            val frequency = lexicons.displayForms("$elision'").sumOf { it.frequency.toDouble() }
            if (frequency > 0.0) elision to ln(min(1.0, frequency / mass)) else null
        }
    }

    private class Token(val node: Node, val column: DoubleArray, val logPrior: Double, val last: Int, val keys: Int, val elision: String, val bound: Double)

    /** Données d'un tracé : distances aux touches et sommes cumulées des segments, calculées au besoin. */
    internal inner class Trace(val points: List<Point>) : GlideColumns {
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

    private val centres = List(GlideLayout.LETTERS) { layout.centre(it) }

    private fun columns(points: List<Point>): GlideColumns =
        if (network == null) Trace(points) else LearnedColumns(network.logProbabilities(points, centres), config.keyBonus)

    private inner class Search(points: List<Point>) {
        val trace = columns(points)
        val found = HashMap<String, GlideCandidate>()
        var best = Double.NEGATIVE_INFINITY
        var extensions = 0

        private val start = points.first()
        private val end = points.last()

        fun score(spatial: Double, logPrior: Double): Double = -config.spatialScale * spatial + config.priorWeight * logPrior

        fun near(point: Point, key: Int, radius: Double): Boolean = GlideGeometry.distance(point, layout.centre(key)) <= radius

        /** Colonne de la lettre [b] après [last] (`-1` : première lettre, qui doit être près du départ). */
        fun step(column: DoubleArray?, last: Int, b: Int): DoubleArray? {
            if (last >= 0) return trace.extend(column!!, last, b)
            return if (near(start, b, config.startRadius)) trace.first(b) else null
        }

        fun complete(token: Token) {
            val node = token.node
            if (token.keys < 2 || node.prefix.isEmpty() || node.logEnd == Double.NEGATIVE_INFINITY) return
            if (!near(end, token.last, config.endRadius)) return
            val spatial = trace.cost(token.column)
            if (spatial == Double.POSITIVE_INFINITY) return
            val logUnigram = token.logPrior + node.logEnd
            val value = score(spatial, logUnigram)
            val key = token.elision + node.prefix
            val old = found[key]
            if (old == null || value > score(old.spatial, old.logUnigram)) found[key] = GlideCandidate(key, token.elision, spatial, logUnigram)
            if (value > best) best = value
        }

        fun expand(token: Token, next: MutableList<Token>) {
            val node = token.node
            for (i in node.letters.indices) {
                val c = node.letters[i]
                if (token.node === root && token.elision.isNotEmpty() && c !in config.engine.elisionInitials) continue
                var column = token.column
                var last = token.last
                var keys = token.keys
                if (c in 'a'..'z') {
                    if (extensions >= config.budget) {
                        exhausted = true
                        return
                    }
                    val b = c - 'a'
                    if (b != last) {
                        column = step(if (last < 0) null else column, last, b) ?: continue
                        extensions++
                        last = b
                        keys++
                    }
                }
                val logPrior = token.logPrior + node.logs[i]
                val bound = if (last < 0) config.priorWeight * logPrior else score(trace.floor(column), logPrior)
                if (bound == Double.NEGATIVE_INFINITY || bound < best - config.margin) continue
                next += Token(node.child(i), column, logPrior, last, keys, token.elision, bound)
            }
        }

        /** Points de départ : la racine, puis la racine après chaque élision tracée. */
        fun roots(): List<Token> {
            val none = DoubleArray(0)
            val result = arrayListOf(Token(root, none, 0.0, -1, 0, "", 0.0))
            for ((elision, logWeight) in elisions) {
                var column: DoubleArray? = null
                var last = -1
                var keys = 0
                for (b in GlideLayout.keysOf(elision)) {
                    column = step(column, last, b) ?: break
                    last = b
                    keys++
                }
                if (keys == GlideLayout.keysOf(elision).size) result += Token(root, column!!, logWeight, last, keys, "$elision'", 0.0)
            }
            return result
        }
    }

    /**
     * Les [GlideConfig.rescored] meilleurs mots pour [trace] (déjà rééchantillonné), sans contexte, par score
     * décroissant puis clé. Les mots de moins de deux touches distinctes sont des appuis, jamais proposés.
     *
     * @throws IllegalArgumentException si [trace] a moins de deux points.
     */
    fun decode(trace: List<Point>): List<GlideCandidate> {
        require(trace.size >= 2) { "Le tracé compte au moins deux points (${trace.size})." }
        if (nodes > nodeLimit) {
            root = Node("")
            nodes = 1
        }
        exhausted = false
        val search = Search(trace)
        var layer = search.roots()
        while (layer.isNotEmpty()) {
            val next = ArrayList<Token>()
            for (token in layer) {
                search.complete(token)
                search.expand(token, next)
            }
            next.sortByDescending { it.bound }
            layer = if (next.size > config.beam) next.subList(0, config.beam) else next
        }
        return search.found.values
            .sortedWith(compareByDescending<GlideCandidate> { search.score(it.spatial, it.logUnigram) }.thenBy { it.key })
            .take(config.rescored)
    }

    /** Classe [candidates] avec `ln P(mot | [previous])` de [context] ; sans lui ou sans [previous], par le seul lexique. */
    fun rank(candidates: List<GlideCandidate>, previous: String? = null, context: GlideContext? = null): List<GlideResult> = candidates.map { c ->
        val logPrior = if (context == null || previous == null) c.logUnigram else context.logPrior(previous, c)
        GlideResult(c.key, -config.spatialScale * c.spatial + config.priorWeight * logPrior)
    }.sortedWith(compareByDescending<GlideResult> { it.score }.thenBy { it.key })

    private companion object {
        const val NODE_LIMIT = 600_000
    }
}
