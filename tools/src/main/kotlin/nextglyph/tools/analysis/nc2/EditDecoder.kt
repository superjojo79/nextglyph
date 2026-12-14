package nextglyph.tools.analysis.nc2

import nextglyph.engine.lexicon.Distribution
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import nextglyph.tools.analysis.noisy.Hypothesis
import nextglyph.tools.analysis.noisy.TapLikelihood
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/** Coût (logarithme de probabilité) de chaque faute de structure, en plus de la vraisemblance des frappes. */
class EditCosts(val omission: Double = ln(0.008), val insertion: Double = ln(0.008), val transposition: Double = ln(0.004)) {
    init {
        require(omission <= 0.0 && insertion <= 0.0 && transposition <= 0.0) { "Les coûts sont des logarithmes de probabilités (≤ 0)." }
    }

    companion object {
        /** Aucune faute de structure : substitutions seules (le décodeur de NC1). */
        val NONE = EditCosts(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)
    }
}

/**
 * Décodeur de l'expérience NC2 : comme `NoisyChannelDecoder` (trie du lexique, faisceau, vraisemblance gaussienne des
 * frappes, prior de fréquence) mais avec les trois fautes de structure : **omission** (le mot a une lettre que l'utilisateur
 * n'a pas tapée), **ajout** (une frappe en trop) et **inversion** de deux lettres voisines. Chaque faute coûte une
 * pénalité de [EditCosts] et une unité d'erreur ; les chemins qui mènent au même mot sont additionnés.
 *
 * Avec [EditCosts.NONE], le résultat est celui du décodeur de substitutions de NC1 (test croisé).
 */
class EditDecoder(
    private val lexicons: LexiconSet,
    private val likelihood: TapLikelihood,
    private val costs: EditCosts = EditCosts(),
    private val beam: Int = DEFAULT_BEAM,
) {
    init {
        require(beam >= 1) { "Le faisceau doit garder au moins un préfixe ($beam)." }
    }

    private val distributions = HashMap<String, Distribution>()

    private fun distribution(prefix: String): Distribution = distributions.getOrPut(prefix) {
        if (distributions.size >= CACHE_LIMIT) distributions.clear()
        lexicons.distribution(prefix)
    }

    private class State(val prefix: String, val logLikelihood: Double, val logPrior: Double, val errors: Int) {
        val score: Double get() = logLikelihood + logPrior
    }

    /** Fusionne les états de même préfixe (somme des vraisemblances, plus petit nombre d'erreurs) puis garde le faisceau. */
    private fun merged(states: List<State>): List<State> {
        val byPrefix = LinkedHashMap<String, State>()
        for (s in states) {
            val old = byPrefix[s.prefix]
            byPrefix[s.prefix] = if (old == null) s else State(s.prefix, logSum(old.logLikelihood, s.logLikelihood), s.logPrior, minOf(old.errors, s.errors))
        }
        val all = byPrefix.values.toList()
        return if (all.size > beam) all.sortedByDescending { it.score }.take(beam) else all
    }

    private fun logSum(a: Double, b: Double): Double {
        val m = max(a, b)
        return if (m == Double.NEGATIVE_INFINITY) m else m + ln(exp(a - m) + exp(b - m))
    }

    /**
     * Mots du lexique à au plus [maxErrors] fautes (substitution, omission, ajout, inversion) du texte [typed],
     * par score décroissant.
     *
     * @throws IllegalArgumentException si [typed] est vide, si [taps] n'a pas la longueur de [typed] ou si [maxErrors] est négatif.
     */
    fun decode(typed: String, taps: List<TypedTap?>, maxErrors: Int): List<Hypothesis> {
        require(typed.isNotEmpty()) { "Le texte tapé ne doit pas être vide." }
        require(taps.size == typed.length) { "Une frappe par caractère est attendue (${taps.size} pour ${typed.length})." }
        require(maxErrors >= 0) { "Le nombre d'erreurs ne peut pas être négatif ($maxErrors)." }
        val n = typed.length
        val layers = List(n + 1) { ArrayList<State>() }
        layers[0] += State("", 0.0, 0.0, 0)
        for (i in 0..n) {
            var layer = withOmissions(layers[i], maxErrors)
            if (i == n) return finish(layer)
            layer = merged(layer)
            for (s in layer) expand(s, typed, taps, i, maxErrors, layers)
        }
        return emptyList()
    }

    private fun withOmissions(states: List<State>, maxErrors: Int): List<State> {
        if (costs.omission == Double.NEGATIVE_INFINITY) return states
        val all = ArrayList(states)
        var frontier = states
        repeat(maxErrors) {
            val next = ArrayList<State>()
            for (s in frontier) {
                if (s.errors >= maxErrors) continue
                val d = distribution(s.prefix)
                if (d.isUnknownPrefix) continue
                for (c in d.continuations) next += State(s.prefix + c, s.logLikelihood + costs.omission, s.logPrior + ln(d.probability(c)), s.errors + 1)
            }
            frontier = merged(next)
            all += frontier
        }
        return all
    }

    private fun expand(s: State, typed: String, taps: List<TypedTap?>, i: Int, maxErrors: Int, layers: List<MutableList<State>>) {
        val d = distribution(s.prefix)
        if (d.isUnknownPrefix) return
        val ch = typed[i]
        val letter = ch in 'a'..'z'
        for (c in d.continuations) {
            val same = c == ch
            if (!letter && !same) continue
            val errors = s.errors + if (same) 0 else 1
            if (errors > maxErrors) continue
            val step = if (letter) likelihood.logLikelihood(taps[i], ch, c) else 0.0
            layers[i + 1] += State(s.prefix + c, s.logLikelihood + step, s.logPrior + ln(d.probability(c)), errors)
        }
        if (!letter || s.errors >= maxErrors) return
        if (costs.insertion != Double.NEGATIVE_INFINITY) layers[i + 1] += State(s.prefix, s.logLikelihood + costs.insertion, s.logPrior, s.errors + 1)
        val second = typed.getOrNull(i + 1)
        if (costs.transposition != Double.NEGATIVE_INFINITY && second != null && second in 'a'..'z' && second != ch && d.probability(second) > 0.0) {
            val prefix = s.prefix + second
            val d2 = distribution(prefix)
            if (!d2.isUnknownPrefix && d2.probability(ch) > 0.0) {
                val ll = likelihood.logLikelihood(taps[i], ch, ch) + likelihood.logLikelihood(taps[i + 1], second, second)
                layers[i + 2] += State(prefix + ch, s.logLikelihood + ll + costs.transposition, s.logPrior + ln(d.probability(second)) + ln(d2.probability(ch)), s.errors + 1)
            }
        }
    }

    private fun finish(states: List<State>): List<Hypothesis> {
        val result = ArrayList<Hypothesis>()
        for (s in merged(states)) {
            val end = distribution(s.prefix).endProbability
            if (end > 0.0 && s.prefix.isNotEmpty()) result += Hypothesis(s.prefix, s.logLikelihood, s.logPrior + ln(end), s.errors)
        }
        return result.sortedByDescending { it.score }
    }

    companion object {
        const val DEFAULT_BEAM: Int = 200
        private const val CACHE_LIMIT = 200_000
    }
}
