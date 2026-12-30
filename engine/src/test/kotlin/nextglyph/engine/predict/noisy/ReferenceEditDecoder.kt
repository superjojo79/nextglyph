package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.lexicon.Distribution
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import kotlin.math.ln

/**
 * Copie du décodeur d'avant l'optimisation du coût (issue #104, PR #126), conservée comme **référence** : le décodeur
 * optimisé doit rendre les mêmes mots, dans le même ordre, avec les mêmes scores ([EditDecoderEquivalenceTest]).
 * Ne pas la modifier avec lui : un changement de comportement voulu se reporte ici à part.
 */
internal class ReferenceEditDecoder(private val lexicons: LexiconSet, private val tapModel: NoisyTapModel, private val config: NoisyConfig) {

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

    private fun logSum(a: Double, b: Double) = EditDecoder.logSum(a, b)
}
