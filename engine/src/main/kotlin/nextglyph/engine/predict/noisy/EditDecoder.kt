package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.lexicon.Distribution
import nextglyph.engine.lexicon.LexiconAlphabet
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Un mot du lexique lu comme intention du texte tapé : [logLikelihood] = vraisemblance des frappes et des fautes de
 * structure, [logPrior] = `ln P(mot)` dans le lexique, [errors] = nombre de fautes (substitution, omission, ajout,
 * inversion).
 */
class NoisyHypothesis(val word: String, val logLikelihood: Double, val logPrior: Double, val errors: Int) {
    val score: Double get() = logLikelihood + logPrior

    override fun toString(): String = "NoisyHypothesis($word, ll=$logLikelihood, prior=$logPrior, errors=$errors)"
}

/**
 * Décodeur à canal bruité de la correction automatique sûre (issue #104, §10.4), porté de la mesure NC2 : recherche
 * en faisceau dans le trie d'un lexique des mots à au plus `maxErrors` fautes du texte tapé — **substitution**
 * (vraisemblance de la frappe), **omission** (le mot a une lettre non tapée), **ajout** (frappe en trop) et
 * **inversion** de deux lettres voisines, chacune au coût de [NoisyConfig] — classés par `ln P(mot) + vraisemblance`.
 * Les chemins qui mènent au même préfixe sont additionnés.
 *
 * Le travail est borné par [NoisyConfig.nodeBudget] : au-delà, [decode] renonce (`null`) et le moteur décide seul.
 *
 * **Coût** (issue #104) : la recherche avance lettre par lettre, et la couche des préfixes retenus après `k` lettres ne
 * dépend que des `k` premiers caractères et de leurs vraisemblances. Elle est gardée d'un appel à l'autre : à la frappe
 * suivante (ou après ⌫), seules les couches nouvelles sont calculées, avec le même résultat et le même décompte du
 * budget qu'un calcul complet. Les préfixes sont les nœuds d'un arbre en cache (au plus [NoisyConfig.cacheLimit]
 * distributions entre deux appels). Pas thread-safe : une instance par prédicteur.
 */
class EditDecoder(private val lexicons: LexiconSet, private val tapModel: NoisyTapModel, private val config: NoisyConfig) {

    /** Préfixe du lexique ; sa distribution est lue à la première expansion. */
    private class Node(private val parent: Node?, private val char: Char) {
        private var text: String? = if (parent == null) "" else null

        val prefix: String get() = text ?: (parent!!.prefix + char).also { text = it }

        private var children: Array<Node?>? = null

        var distribution: Distribution? = null

        /** Continuations du préfixe et `ln P(c | préfixe)` de chacune ; vides pour un préfixe inconnu. */
        var letters: CharArray = NO_LETTERS
        var logProbability: DoubleArray = NO_VALUES

        /** Dernière fusion où le nœud est entré ([EditDecoder.generation]), et sa case dans les états accumulés. */
        var generation = 0L
        var slot = 0

        fun child(c: Char): Node {
            val all = children ?: arrayOfNulls<Node>(LexiconAlphabet.SIZE).also { children = it }
            val index = LexiconAlphabet.indexOf(c)
            return all[index] ?: Node(this, c).also { all[index] = it }
        }

        /** Oublie les descendants que [keep] rejette ; renvoie le nombre de distributions conservées à partir d'ici. */
        fun prune(keep: Set<Node>): Int {
            var count = if (distribution == null) 0 else 1
            val all = children ?: return count
            for (i in all.indices) {
                val node = all[i] ?: continue
                if (node in keep) count += node.prune(keep) else all[i] = null
            }
            return count
        }

        /** Ajoute ce nœud et ses ascendants à [into]. */
        fun collect(into: MutableSet<Node>) {
            var node: Node? = this
            while (node != null && into.add(node)) node = node.parent
        }
    }

    private class State(val node: Node, val logLikelihood: Double, val logPrior: Double, val errors: Int) {
        val score: Double get() = logLikelihood + logPrior
    }

    /** Préfixes retenus après un nombre de lettres, et les états créés pour les obtenir (budget). */
    private class Layer(val states: List<State>, val work: Int)

    private var root = Node(null, ' ')
    private var loaded = 0

    // Couches de l'appel précédent, avec ce dont elles dépendent : le texte et la vraisemblance de chaque frappe.
    private val layers = ArrayList<Layer>()
    private var previousTyped = ""
    private var previousRows = emptyArray<DoubleArray>()
    private var previousMaxErrors = -1

    /** Nombre de distributions en cache (pour les tests). */
    internal val cacheSize: Int get() = loaded

    /** Nombre de couches reprises de l'appel précédent par le dernier [decode] (pour les tests). */
    internal var reused = 0
        private set

    /** Travail d'un appel de [decode] : états créés, comparés au budget. */
    private var work = 0

    private var accumulator = Accumulator()

    /**
     * Numéro de la fusion en cours. Les préfixes en cache gardent celui de leur dernière fusion, et survivent à un
     * élagage comme au remplacement des tableaux de fusion : il n'est donc jamais remis à zéro. Un `Long` ne déborde
     * pas à l'échelle d'un clavier.
     */
    private var generation = 0L

    /** Oublie les préfixes et les couches : ils dérivent de ce qui a été tapé. */
    fun forget() {
        root = Node(null, ' ')
        loaded = 0
        layers.clear()
        previousTyped = ""
        previousRows = emptyArray()
        // Les tableaux de fusion retiennent des préfixes : ils sont abandonnés, pas seulement vidés.
        accumulator = Accumulator()
    }

    private class OverBudget : RuntimeException(null, null, false, false)

    private fun spend() {
        if (++work > config.nodeBudget) throw OverBudget()
    }

    /**
     * Mots du lexique à au plus [maxErrors] fautes de [typed] (clé normalisée), par score décroissant ; `null` si le
     * budget de travail est dépassé.
     *
     * @param taps une entrée par caractère de [typed] (`null` : position inconnue).
     * @throws IllegalArgumentException si [typed] est vide, si [taps] n'a pas la longueur de [typed] ou si
     *   [maxErrors] est négatif.
     */
    fun decode(
        typed: String,
        taps: List<TypedTap?>,
        spatial: TapSpatialModel,
        maxErrors: Int,
        model: NoisyTapModel = tapModel,
    ): List<NoisyHypothesis>? {
        require(typed.isNotEmpty()) { "Le texte tapé ne doit pas être vide." }
        require(taps.size == typed.length) { "Une frappe par caractère est attendue (${taps.size} pour ${typed.length})." }
        require(maxErrors >= 0) { "Le nombre de fautes ne peut pas être négatif ($maxErrors)." }
        // Une fois par appel et par frappe : sa vraisemblance pour chacune des 26 lettres.
        val rows = Array(typed.length) { i -> DoubleArray(LETTERS) { model.logLikelihood(taps[i], typed[i], 'a' + it, spatial) } }
        reuse(typed, rows, maxErrors)
        return try {
            search(typed, rows, maxErrors)
        } catch (_: OverBudget) {
            null
        } finally {
            trim()
        }
    }

    /** Garde les couches qui valent encore : même début de texte et mêmes vraisemblances. */
    private fun reuse(typed: String, rows: Array<DoubleArray>, maxErrors: Int) {
        var common = 0
        val limit = minOf(typed.length, previousTyped.length)
        while (common < limit && typed[common] == previousTyped[common] && rows[common].contentEquals(previousRows[common])) common++
        val valid = if (maxErrors == previousMaxErrors) common + 1 else 0
        while (layers.size > valid) layers.removeAt(layers.lastIndex)
        previousTyped = typed
        previousRows = rows
        previousMaxErrors = maxErrors
        reused = layers.size
    }

    private fun search(typed: String, rows: Array<DoubleArray>, maxErrors: Int): List<NoisyHypothesis> {
        work = 0
        for (k in 0..typed.length) {
            if (k < layers.size) {
                // Une couche n'est gardée que calculée dans le budget : les couches reprises ne peuvent pas le dépasser.
                work += layers[k].work
                continue
            }
            val before = work
            val states = layer(k, typed, rows, maxErrors)
            layers += Layer(states, work - before)
        }
        return finish(layers[typed.length].states)
    }

    /** La couche après [k] lettres : inversions depuis la couche `k − 2`, frappes depuis la couche `k − 1`, omissions. */
    private fun layer(k: Int, typed: String, rows: Array<DoubleArray>, maxErrors: Int): List<State> {
        accumulator.start()
        if (k == 0) accumulator.add(root, 0.0, 0.0, 0)
        if (k >= 2) for (s in layers[k - 2].states) transpose(s, typed, rows, k - 2, maxErrors)
        if (k >= 1) for (s in layers[k - 1].states) type(s, typed[k - 1], rows[k - 1], maxErrors)
        // Élagué avant les omissions : le faisceau borne aussi les préfixes développés.
        return withOmissions(accumulator.beam(), maxErrors)
    }

    private fun withOmissions(states: List<State>, maxErrors: Int): List<State> {
        val all = ArrayList(states)
        var frontier = states
        repeat(maxErrors) {
            accumulator.start()
            for (s in frontier) {
                if (s.errors >= maxErrors) continue
                val node = load(s.node)
                for (j in node.letters.indices) {
                    spend()
                    accumulator.add(node.child(node.letters[j]), s.logLikelihood + config.omissionCost, s.logPrior + node.logProbability[j], s.errors + 1)
                }
            }
            frontier = accumulator.beam()
            all += frontier
        }
        accumulator.start()
        for (s in all) accumulator.add(s.node, s.logLikelihood, s.logPrior, s.errors)
        return accumulator.beam()
    }

    /** La frappe [ch], de vraisemblances [row], lue sur [s] : la lettre voulue (juste ou substituée), ou une frappe en trop. */
    private fun type(s: State, ch: Char, row: DoubleArray, maxErrors: Int) {
        val node = load(s.node)
        if (node.distribution!!.isUnknownPrefix) return
        val letter = ch in 'a'..'z'
        for (j in node.letters.indices) {
            val c = node.letters[j]
            val same = c == ch
            if (!letter && !same) continue
            val errors = s.errors + if (same) 0 else 1
            if (errors > maxErrors) continue
            spend()
            // Apostrophe ou trait d'union : aucune position à comparer.
            val step = if (c in 'a'..'z') row[c - 'a'] else tapModel.otherLogLikelihood(ch, c)
            accumulator.add(node.child(c), s.logLikelihood + step, s.logPrior + node.logProbability[j], errors)
        }
        if (!letter || s.errors >= maxErrors) return
        spend()
        accumulator.add(node, s.logLikelihood + config.insertionCost, s.logPrior, s.errors + 1)
    }

    /** Frappes [i] et `i + 1` lues sur [s] comme deux lettres inversées. */
    private fun transpose(s: State, typed: String, rows: Array<DoubleArray>, i: Int, maxErrors: Int) {
        val ch = typed[i]
        val second = typed[i + 1]
        if (s.errors >= maxErrors || ch !in 'a'..'z' || second !in 'a'..'z' || second == ch) return
        val node = load(s.node)
        val d = node.distribution!!
        if (d.probability(second) <= 0.0) return
        val next = load(node.child(second))
        val d2 = next.distribution!!
        if (d2.probability(ch) <= 0.0) return
        spend()
        val ll = rows[i][ch - 'a'] + rows[i + 1][second - 'a']
        accumulator.add(next.child(ch), s.logLikelihood + ll + config.transpositionCost, s.logPrior + ln(d.probability(second)) + ln(d2.probability(ch)), s.errors + 1)
    }

    private fun load(node: Node): Node {
        if (node.distribution == null) {
            val d = lexicons.distribution(node.prefix)
            node.distribution = d
            loaded++
            node.letters = d.continuations.toCharArray()
            node.logProbability = DoubleArray(node.letters.size) { ln(d.probability(node.letters[it])) }
        }
        return node
    }

    private fun finish(states: List<State>): List<NoisyHypothesis> {
        val result = ArrayList<NoisyHypothesis>()
        for (s in states) {
            val end = load(s.node).distribution!!.endProbability
            // Le préfixe vide n'est jamais un mot : sa probabilité de fin est nulle.
            if (end > 0.0) result += NoisyHypothesis(s.node.prefix, s.logLikelihood, s.logPrior + ln(end), s.errors)
        }
        return result.sortedByDescending { it.score }
    }

    /** Au-delà de [NoisyConfig.cacheLimit], ne garde que les préfixes des couches ; s'ils sont encore trop, rien. */
    private fun trim() {
        if (loaded <= config.cacheLimit) return
        val live = HashSet<Node>()
        for (layer in layers) for (s in layer.states) s.node.collect(live)
        loaded = root.prune(live)
        accumulator = Accumulator()
        if (loaded > config.cacheLimit) forget()
    }

    /**
     * États en cours de fusion, sans allocation par état : ceux d'un même préfixe sont additionnés (somme des
     * vraisemblances, plus petit nombre de fautes) dans l'ordre d'arrivée, puis [beam] garde le faisceau.
     */
    private inner class Accumulator {
        private var nodes = arrayOfNulls<Node>(INITIAL_STATES)
        private var likelihoods = DoubleArray(INITIAL_STATES)
        private var priors = DoubleArray(INITIAL_STATES)
        private var errors = IntArray(INITIAL_STATES)
        private var scores = DoubleArray(INITIAL_STATES)
        private var size = 0

        fun start() {
            size = 0
            generation++
        }

        fun add(node: Node, logLikelihood: Double, logPrior: Double, count: Int) {
            if (node.generation == generation) {
                val i = node.slot
                likelihoods[i] = logSum(likelihoods[i], logLikelihood)
                priors[i] = logPrior
                errors[i] = minOf(errors[i], count)
                return
            }
            if (size == nodes.size) grow()
            node.generation = generation
            node.slot = size
            nodes[size] = node
            likelihoods[size] = logLikelihood
            priors[size] = logPrior
            errors[size] = count
            size++
        }

        private fun grow() {
            val capacity = size * 2
            nodes = nodes.copyOf(capacity)
            likelihoods = likelihoods.copyOf(capacity)
            priors = priors.copyOf(capacity)
            errors = errors.copyOf(capacity)
            scores = DoubleArray(capacity)
        }

        private fun state(i: Int) = State(nodes[i]!!, likelihoods[i], priors[i], errors[i])

        /**
         * Les états dans l'ordre d'arrivée s'ils tiennent dans le faisceau, sinon les [NoisyConfig.beam] meilleurs par
         * score décroissant, à égalité dans l'ordre d'arrivée (comme un tri stable de tous les états).
         */
        fun beam(): List<State> {
            val width = config.beam
            if (size <= width) return List(size) { state(it) }
            for (i in 0 until size) scores[i] = likelihoods[i] + priors[i]
            scores.sort(0, size)
            // Le plus petit score gardé, et combien d'états de ce score le sont.
            val threshold = scores[size - width]
            var ties = width
            for (i in 0 until size) if (scores[i].compareTo(threshold) > 0) ties--
            val kept = ArrayList<State>(width)
            for (i in 0 until size) {
                val order = (likelihoods[i] + priors[i]).compareTo(threshold)
                if (order > 0 || (order == 0 && ties-- > 0)) kept += state(i)
            }
            kept.sortByDescending { it.score }
            return kept
        }
    }

    internal companion object {
        private const val LETTERS = 26
        private const val INITIAL_STATES = 1024
        private val NO_LETTERS = CharArray(0)
        private val NO_VALUES = DoubleArray(0)

        fun logSum(a: Double, b: Double): Double {
            val m = max(a, b)
            return if (m == Double.NEGATIVE_INFINITY) m else m + ln(exp(a - m) + exp(b - m))
        }
    }
}
