package nextglyph.tools.analysis.noisy

import nextglyph.engine.ngram.NgramModel
import nextglyph.tools.analysis.CorpusWords
import kotlin.math.exp
import kotlin.math.ln

/**
 * A priori contextuel de l'expérience NC1 : `P(mot | précédent) = λ · P_bigramme + (1 − λ) · P_unigramme` quand le mot
 * précédent est connu et qu'un modèle de bigrammes existe, `P_unigramme` sinon. Les suivants d'un mot sont lus une fois
 * et mis en cache (le modèle ne sait pas répondre « P(w | p) » sans relire tous les suivants de `p`).
 *
 * Pas thread-safe : une instance par fil.
 */
class ContextPrior(private val model: NgramModel?, private val lambda: Double = DEFAULT_LAMBDA, private val followers: Int = FOLLOWERS, private val cacheLimit: Int = CACHE_SIZE) {

    init {
        require(cacheLimit >= 1) { "Le cache doit garder au moins un mot ($cacheLimit)." }
        require(lambda in 0.0..1.0) { "λ doit être dans [0, 1] ($lambda)." }
    }

    private val cache = HashMap<String, Map<String, Double>>()

    /** Nombre de mots précédents en cache (pour les tests). */
    internal val cacheSize: Int get() = cache.size

    /** `ln P(word | previous)`, [logUnigram] étant `ln P(word)` d'après le lexique. */
    fun logPrior(previous: String?, word: String, logUnigram: Double): Double {
        if (model == null || previous == null) return logUnigram
        val bigram = followersOf(previous)[word] ?: 0.0
        return ln(lambda * bigram + (1.0 - lambda) * exp(logUnigram))
    }

    private fun followersOf(previous: String): Map<String, Double> = cache.getOrPut(previous) {
        if (cache.size >= cacheLimit) cache.clear()
        val map = HashMap<String, Double>()
        for (next in model!!.next(listOf(previous), followers)) {
            val key = CorpusWords.keyOf(next.text) ?: continue
            map.merge(key, next.probability, Double::plus)
        }
        map
    }

    companion object {
        const val DEFAULT_LAMBDA: Double = 0.7
        private const val FOLLOWERS = 3000
        private const val CACHE_SIZE = 2000
    }
}
