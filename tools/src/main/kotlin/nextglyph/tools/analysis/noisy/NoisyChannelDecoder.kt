package nextglyph.tools.analysis.noisy

import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import kotlin.math.ln

/**
 * Un mot du lexique lu comme intention de la frappe : [logLikelihood] = `Σ ln P(frappe_i | lettre_i)`,
 * [logPrior] = `ln P(mot)` (fréquence du lexique), [errors] = lettres différentes de la tapée.
 */
class Hypothesis(val word: String, val logLikelihood: Double, val logPrior: Double, val errors: Int) {
    val score: Double get() = logLikelihood + logPrior

    override fun toString(): String = "Hypothesis($word, ll=$logLikelihood, prior=$logPrior, errors=$errors)"
}

/**
 * Décodeur de frappe de l'expérience NC1 (`docs/analysis/NC1-canal-bruite.md`) : recherche en faisceau dans le trie
 * du lexique des mots de **même longueur** que le texte tapé (substitutions seules, jusqu'à [maxErrors] lettres
 * différentes), classés par `ln P(mot) + Σ ln P(frappe | lettre)`. Les omissions, ajouts et inversions ne sont pas
 * explorés (le moteur les traite déjà à distance 1) ; ce décodeur mesure ce que la distance 2 et 3 apporterait
 * aux fautes de proximité.
 *
 * `P(mot)` est lu dans le trie : `Π P(lettre | préfixe) × P(fin | mot)`. Les caractères hors `a`–`z` du texte
 * tapé (`'`, `-`) sont conservés tels quels.
 *
 * @param beam nombre maximal de préfixes gardés à chaque profondeur.
 */
class NoisyChannelDecoder(private val lexicons: LexiconSet, private val likelihood: TapLikelihood, private val beam: Int = DEFAULT_BEAM, private val cacheLimit: Int = CACHE_LIMIT) {

    init {
        require(cacheLimit >= 1) { "Le cache doit garder au moins un préfixe ($cacheLimit)." }
        require(beam >= 1) { "Le faisceau doit garder au moins un préfixe ($beam)." }
    }

    /** Distributions déjà lues (les mêmes préfixes reviennent d'un mot à l'autre) ; un cache par décodeur, donc par fil. */
    private val distributions = HashMap<String, nextglyph.engine.lexicon.Distribution>()

    /** Nombre de préfixes en cache (pour les tests). */
    internal val cacheSize: Int get() = distributions.size

    private fun distribution(prefix: String): nextglyph.engine.lexicon.Distribution {
        distributions[prefix]?.let { return it }
        val d = lexicons.distribution(prefix)
        if (distributions.size >= cacheLimit) distributions.clear()
        distributions[prefix] = d
        return d
    }

    private class State(val prefix: String, val logLikelihood: Double, val logPrior: Double, val errors: Int) {
        val score: Double get() = logLikelihood + logPrior
    }

    /**
     * Mots du lexique de la longueur de [typed], à au plus [maxErrors] lettres de lui, par score décroissant.
     *
     * @param taps une entrée par caractère de [typed] ([TypedTap] `null` : position inconnue).
     * @throws IllegalArgumentException si [typed] est vide, si [taps] n'a pas la longueur de [typed] ou si [maxErrors] est négatif.
     */
    fun decode(typed: String, taps: List<TypedTap?>, maxErrors: Int): List<Hypothesis> {
        require(typed.isNotEmpty()) { "Le texte tapé ne doit pas être vide." }
        require(taps.size == typed.length) { "Une frappe par caractère est attendue (${taps.size} pour ${typed.length})." }
        require(maxErrors >= 0) { "Le nombre d'erreurs ne peut pas être négatif ($maxErrors)." }
        var states = listOf(State("", 0.0, 0.0, 0))
        for (i in typed.indices) {
            val next = ArrayList<State>()
            for (state in states) {
                val distribution = distribution(state.prefix)
                if (distribution.isUnknownPrefix) continue
                for (c in distribution.continuations) {
                    val same = c == typed[i]
                    val letter = typed[i] in 'a'..'z'
                    if (!letter && !same) continue
                    val errors = state.errors + if (same) 0 else 1
                    if (errors > maxErrors) continue
                    val step = if (letter) likelihood.logLikelihood(taps[i], typed[i], c) else 0.0
                    next += State(state.prefix + c, state.logLikelihood + step, state.logPrior + ln(distribution.probability(c)), errors)
                }
            }
            states = if (next.size > beam) next.sortedByDescending { it.score }.take(beam) else next
            if (states.isEmpty()) return emptyList()
        }
        val result = ArrayList<Hypothesis>()
        for (state in states) {
            val end = distribution(state.prefix).endProbability
            if (end > 0.0) result += Hypothesis(state.prefix, state.logLikelihood, state.logPrior + ln(end), state.errors)
        }
        return result.sortedByDescending { it.score }
    }

    companion object {
        const val DEFAULT_BEAM: Int = 200
        private const val CACHE_LIMIT = 200_000
    }
}
