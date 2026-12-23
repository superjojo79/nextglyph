package nextglyph.tools.analysis.glide

import nextglyph.engine.ngram.NgramModel
import nextglyph.tools.analysis.noisy.ContextPrior
import kotlin.math.exp
import kotlin.math.ln

/**
 * A priori du contexte : `λ × P(mot | précédent) + (1 − λ) × P(mot)` ([ContextPrior]). Le modèle de bigrammes sépare les
 * élisions (`l'` puis `homme`) : la part bigramme d'une élision est le produit `P(l' | précédent) × P(homme | l')`.
 * Un cache par instance : pas de partage entre fils.
 */
class GlideContext(private val model: NgramModel, private val lambda: Double = ContextPrior.DEFAULT_LAMBDA) {

    private val prior = ContextPrior(model, lambda)

    fun logPrior(previous: String, candidate: GlideCandidate): Double {
        if (candidate.elision.isEmpty()) return prior.logPrior(previous, candidate.key, candidate.logUnigram)
        val bigram = model.bigramProbability(previous, candidate.elision) *
            model.bigramProbability(candidate.elision, candidate.key.removePrefix(candidate.elision))
        return ln(lambda * bigram + (1.0 - lambda) * exp(candidate.logUnigram))
    }
}
