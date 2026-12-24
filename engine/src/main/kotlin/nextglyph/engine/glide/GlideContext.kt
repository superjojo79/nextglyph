package nextglyph.engine.glide

import nextglyph.engine.ngram.NgramModel
import kotlin.math.exp
import kotlin.math.ln

/**
 * A priori du contexte : `λ × P(mot | précédent) + (1 − λ) × P(mot)`, les probabilités étant celles des bigrammes. Le
 * modèle sépare les élisions (`l'` puis `homme`) : la part bigramme d'une élision est le produit
 * `P(l' | précédent) × P(homme | l')`.
 */
class GlideContext(private val model: NgramModel, private val lambda: Double = GlideDecoding.DEFAULT_LAMBDA) {

    init {
        require(lambda in 0.0..1.0) { "λ doit être dans [0, 1] ($lambda)." }
    }

    fun logPrior(previous: String, candidate: GlideCandidate): Double {
        val bigram = if (candidate.elision.isEmpty()) {
            model.bigramProbability(previous, candidate.key)
        } else {
            model.bigramProbability(previous, candidate.elision) *
                model.bigramProbability(candidate.elision, candidate.key.removePrefix(candidate.elision))
        }
        return ln(lambda * bigram + (1.0 - lambda) * exp(candidate.logUnigram))
    }
}
