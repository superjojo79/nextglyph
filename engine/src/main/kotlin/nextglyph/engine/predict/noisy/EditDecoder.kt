package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.lexicon.Distribution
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
 * Pas thread-safe (cache des distributions) : une instance par prédicteur.
 */
class EditDecoder(private val lexicons: LexiconSet, private val tapModel: NoisyTapModel, private val config: NoisyConfig) {

    private val distributions = HashMap<String, Distribution>()

    /** Nombre de préfixes en cache (pour les tests). */
    internal val cacheSize: Int get() = distributions.size

    private fun distribution(prefix: String): Distribution {
        distributions[prefix]?.let { return it }
        val d = lexicons.distribution(prefix)
        if (distributions.size >= config.cacheLimit) distributions.clear()
        distributions[prefix] = d
        return d
    }

    private class State(val prefix: String, val logLikelihood: Double, val logPrior: Double, val errors: Int) {
        val score: Double get() = logLikelihood + logPrior
    }

    /** Travail d'un appel de [decode] : états créés, comparés au budget. */
    private var work = 0

    /** Oublie les distributions lues : leurs préfixes dérivent de ce qui a été tapé. */
    fun forget() = distributions.clear()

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
    fun decode(typed: String, taps: List<TypedTap?>, spatial: TapSpatialModel, maxErrors: Int): List<NoisyHypothesis>? {
        require(typed.isNotEmpty()) { "Le texte tapé ne doit pas être vide." }
        require(taps.size == typed.length) { "Une frappe par caractère est attendue (${taps.size} pour ${typed.length})." }
        require(maxErrors >= 0) { "Le nombre de fautes ne peut pas être négatif ($maxErrors)." }
        work = 0
        return try {
            search(typed, taps, spatial, maxErrors)
        } catch (_: OverBudget) {
            null
        }
    }

    private fun search(typed: String, taps: List<TypedTap?>, spatial: TapSpatialModel, maxErrors: Int): List<NoisyHypothesis> {
        val n = typed.length
        val layers = List(n + 1) { ArrayList<State>() }
        layers[0] += State("", 0.0, 0.0, 0)
        for (i in 0..n) {
            // Élagué avant les omissions : le faisceau borne aussi les préfixes développés.
            val layer = merged(withOmissions(merged(layers[i]), maxErrors))
            if (i == n) return finish(layer)
            for (s in layer) expand(s, typed, taps, spatial, i, maxErrors, layers)
        }
        return emptyList()
    }

    /** Fusionne les états de même préfixe (somme des vraisemblances, plus petit nombre de fautes) puis garde le faisceau. */
    private fun merged(states: List<State>): List<State> {
        val byPrefix = LinkedHashMap<String, State>()
        for (s in states) {
            val old = byPrefix[s.prefix]
            byPrefix[s.prefix] = if (old == null) s else State(s.prefix, logSum(old.logLikelihood, s.logLikelihood), s.logPrior, minOf(old.errors, s.errors))
        }
        val all = byPrefix.values.toList()
        return if (all.size > config.beam) all.sortedByDescending { it.score }.take(config.beam) else all
    }

    private fun withOmissions(states: List<State>, maxErrors: Int): List<State> {
        val all = ArrayList(states)
        var frontier = states
        repeat(maxErrors) {
            val next = ArrayList<State>()
            for (s in frontier) {
                if (s.errors >= maxErrors) continue
                val d = distribution(s.prefix)
                if (d.isUnknownPrefix) continue
                for (c in d.continuations) {
                    spend()
                    next += State(s.prefix + c, s.logLikelihood + config.omissionCost, s.logPrior + ln(d.probability(c)), s.errors + 1)
                }
            }
            frontier = merged(next)
            all += frontier
        }
        return all
    }

    private fun expand(s: State, typed: String, taps: List<TypedTap?>, spatial: TapSpatialModel, i: Int, maxErrors: Int, layers: List<MutableList<State>>) {
        val d = distribution(s.prefix)
        if (d.isUnknownPrefix) return
        val ch = typed[i]
        val letter = ch in 'a'..'z'
        for (c in d.continuations) {
            val same = c == ch
            if (!letter && !same) continue
            val errors = s.errors + if (same) 0 else 1
            if (errors > maxErrors) continue
            spend()
            val step = if (letter) tapModel.logLikelihood(taps[i], ch, c, spatial) else 0.0
            layers[i + 1] += State(s.prefix + c, s.logLikelihood + step, s.logPrior + ln(d.probability(c)), errors)
        }
        if (!letter || s.errors >= maxErrors) return
        spend()
        layers[i + 1] += State(s.prefix, s.logLikelihood + config.insertionCost, s.logPrior, s.errors + 1)
        val second = typed.getOrNull(i + 1) ?: return
        if (second !in 'a'..'z' || second == ch || d.probability(second) <= 0.0) return
        val prefix = s.prefix + second
        val d2 = distribution(prefix)
        if (d2.isUnknownPrefix || d2.probability(ch) <= 0.0) return
        spend()
        val ll = tapModel.logLikelihood(taps[i], ch, ch, spatial) + tapModel.logLikelihood(taps[i + 1], second, second, spatial)
        layers[i + 2] += State(prefix + ch, s.logLikelihood + ll + config.transpositionCost, s.logPrior + ln(d.probability(second)) + ln(d2.probability(ch)), s.errors + 1)
    }

    private fun finish(states: List<State>): List<NoisyHypothesis> {
        val result = ArrayList<NoisyHypothesis>()
        for (s in merged(states)) {
            val end = distribution(s.prefix).endProbability
            if (end > 0.0 && s.prefix.isNotEmpty()) result += NoisyHypothesis(s.prefix, s.logLikelihood, s.logPrior + ln(end), s.errors)
        }
        return result.sortedByDescending { it.score }
    }

    internal companion object {
        fun logSum(a: Double, b: Double): Double {
            val m = max(a, b)
            return if (m == Double.NEGATIVE_INFINITY) m else m + ln(exp(a - m) + exp(b - m))
        }
    }
}
