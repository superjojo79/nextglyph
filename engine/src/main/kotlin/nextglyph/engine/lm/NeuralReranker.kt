package nextglyph.engine.lm

import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.predict.Candidate
import nextglyph.engine.predict.CandidateRanker
import kotlin.math.exp
import kotlin.math.ln

/**
 * Reclasse les candidats du moteur avec le modèle neuronal (rapport LM1) : `ln p + λ · ln P(mot | contexte)`,
 * renormalisé à la masse que le moteur attribuait aux mêmes candidats. Le modèle ne propose jamais de mot.
 *
 * Une instance par position de mot (le contexte est fixé à la construction) et par fil d'exécution. [rank] calcule
 * sur le fil appelant : le clavier devra l'appeler en arrière-plan. Seuls les derniers mots du contexte sont lus.
 *
 * @param context texte de la phrase avant le mot en cours.
 * @param weight λ, réglé à 1,3 sur le corpus d'évaluation.
 * @param spelling graphies de l'utilisateur quand le modèle en a appris d'autres (issue #81) : contexte et mots
 *   sont traduits avant d'être notés ; les candidats rendus gardent leur graphie.
 */
class NeuralReranker(
    private val model: NeuralLm,
    context: CharSequence = "",
    private val weight: Double = DEFAULT_WEIGHT,
    private val spelling: SpellingVariants? = null,
) : CandidateRanker {
    private val scorer = SentenceScorer(model, words(context.takeLast(MAX_CONTEXT_CHARS)).takeLast(MAX_CONTEXT_WORDS))
    private val scores = HashMap<String, Double>()

    init {
        require(weight >= 0.0 && weight.isFinite()) { "Le poids du modèle doit être positif ou nul ($weight)." }
    }

    /**
     * Les [top] premiers de [candidates] (ordre du moteur) reclassés, suivis des autres inchangés.
     * Seuls l'ordre et les probabilités changent ; la somme des probabilités est conservée, bornée à 1.
     */
    fun rerank(candidates: List<Candidate>, top: Int = Int.MAX_VALUE): List<Candidate> {
        require(top >= 1) { "Il faut reclasser au moins un candidat ($top)." }
        if (candidates.size < 2 || top < 2) return candidates
        val head = candidates.take(top)
        val combined = head.map { ln(maxOf(it.probability, FLOOR)) + weight * score(it.text) }
        val max = combined.max()
        val exps = combined.map { exp(it - max) }
        // Le moteur peut compter deux lectures d'un même mot : sa masse dépasse alors 1 et le mot favori du modèle
        // recevrait une probabilité supérieure à 1, que le prédicteur refuse.
        val scale = minOf(head.sumOf { it.probability }, 1.0) / exps.sum()
        return head.indices.map { head[it].copy(probability = exps[it] * scale) }
            .sortedByDescending { it.probability } + candidates.drop(top)
    }

    override fun rank(candidates: List<Candidate>): List<Candidate> = rerank(candidates)

    override fun contextProbabilities(texts: List<String>): List<Double> = texts.map { exp(score(it)) }

    private fun score(text: String): Double = scores.getOrPut(text) {
        val words = words(text)
        if (words.isEmpty()) ln(FLOOR) else scorer.logProb(*words.toTypedArray())
    }

    private fun words(text: CharSequence): List<String> {
        val words = LmWords.split(text, model.language)
        return if (spelling == null) words else words.map(spelling::toAmerican)
    }

    companion object {
        const val DEFAULT_WEIGHT = 1.3
        private const val FLOOR = 1e-7
        private const val MAX_CONTEXT_CHARS = 1000
        private const val MAX_CONTEXT_WORDS = 60
    }
}
