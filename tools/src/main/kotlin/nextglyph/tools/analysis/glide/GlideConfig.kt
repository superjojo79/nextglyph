package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideDecoding
import nextglyph.engine.predict.PredictionConfig
import nextglyph.tools.analysis.noisy.ContextPrior

/**
 * Paramètres de la mesure G1 du décodeur de glissement (`docs/analysis/G1-glissement.md`).
 *
 * Unités : une « touche » est la largeur d'une touche de lettre ; `X = x × [columns]`, `Y = y × [rows] × [rowAspect]`.
 *
 * @property points nombre de points du tracé rééchantillonné à pas constant le long du tracé.
 * @property keyWeight poids de la distance (au carré) entre le tracé et le centre de chaque lettre du mot.
 * @property keyBonus coût retiré pour chaque lettre atteinte (écart attendu même quand la lettre est voulue).
 * @property spatialScale facteur du coût spatial dans le score.
 * @property priorWeight facteur de `ln P(mot)` dans le score.
 * @property startRadius distance maximale entre le premier point et le centre de la première lettre.
 * @property endRadius distance maximale entre le dernier point et le centre de la dernière lettre.
 * @property beam nombre de préfixes gardés par profondeur du trie.
 * @property margin écart de score au meilleur mot complet au-delà duquel un préfixe est abandonné.
 * @property budget nombre maximal de prolongements de colonne par tracé.
 * @property rescored nombre d'hypothèses gardées avant le reclassement par le contexte.
 * @property plausibleDistance distance quadratique moyenne (touches²) au-delà de laquelle un tracé n'est pas « plausible ».
 * @property replicates nombre de tirages de l'intervalle de confiance (rééchantillonnage des sessions).
 */
data class GlideConfig(
    val points: Int = 64,
    val columns: Int = 10,
    val rows: Int = 3,
    val rowAspect: Double = 1.2,
    val keyWeight: Double = 3.0,
    val keyBonus: Double = 0.7,
    val spatialScale: Double = 0.4,
    val priorWeight: Double = 0.5,
    val startRadius: Double = 2.0,
    val endRadius: Double = 2.0,
    val beam: Int = 600,
    val margin: Double = 15.0,
    val budget: Int = 100_000,
    val rescored: Int = 50,
    val lambda: Double = ContextPrior.DEFAULT_LAMBDA,
    val plausibleDistance: Double = 1.0,
    val replicates: Int = 2_000,
    val seed: Long = 20261222L,
    val threads: Int = Runtime.getRuntime().availableProcessors(),
    val engine: PredictionConfig = PredictionConfig(),
) {
    init {
        require(points >= 2) { "Le tracé rééchantillonné compte au moins deux points ($points)." }
        require(columns >= 1 && rows >= 1) { "La grille compte au moins une colonne et une rangée ($columns × $rows)." }
        require(positive(rowAspect)) { "La hauteur d'une rangée doit être strictement positive ($rowAspect)." }
        require(positive(keyWeight)) { "keyWeight doit être strictement positif ($keyWeight)." }
        require(keyBonus >= 0.0 && keyBonus.isFinite()) { "keyBonus ne peut pas être négatif ($keyBonus)." }
        require(positive(spatialScale)) { "spatialScale doit être strictement positif ($spatialScale)." }
        require(priorWeight >= 0.0 && priorWeight.isFinite()) { "priorWeight ne peut pas être négatif ($priorWeight)." }
        require(startRadius > 0.0 && endRadius > 0.0) { "Les rayons doivent être strictement positifs ($startRadius, $endRadius)." }
        require(beam >= 1) { "Le faisceau doit garder au moins un préfixe ($beam)." }
        require(margin > 0.0) { "La marge doit être strictement positive ($margin)." }
        require(budget >= 1) { "Le budget compte au moins un prolongement ($budget)." }
        require(rescored >= 1) { "Au moins une hypothèse doit être gardée ($rescored)." }
        require(lambda in 0.0..1.0) { "λ doit être dans [0, 1] ($lambda)." }
        require(positive(plausibleDistance)) { "Le seuil de plausibilité doit être strictement positif ($plausibleDistance)." }
        require(replicates >= 1) { "Au moins un tirage est nécessaire ($replicates)." }
        require(threads >= 1) { "Au moins un fil est nécessaire ($threads)." }
    }

    /** Les réglages du décodage seuls, pour le décodeur du moteur. */
    fun decoding(): GlideDecoding =
        GlideDecoding(points, keyBonus, spatialScale, priorWeight, startRadius, endRadius, beam, margin, budget, rescored, lambda, engine)

    /** Réglage témoin : élagage beaucoup plus large, pour mesurer ce que coûte celui de [this]. */
    fun wide(): GlideConfig = copy(beam = beam * WIDER, margin = margin * 2, budget = budget * WIDER * 2, startRadius = startRadius * 2, endRadius = endRadius * 2)

    private fun positive(value: Double): Boolean = value > 0.0 && value.isFinite()

    companion object {
        /** Nombre de points auquel le coût du trajet est ramené, quel que soit [points]. */
        const val REFERENCE_POINTS: Int = 32
        private const val WIDER = 8

        /**
         * Réglages du décodeur avec l'encodeur appris, choisis sur le seul jeu de développement : le coût est déjà une
         * log-probabilité, d'où `spatialScale = 1`.
         */
        fun learned(): GlideConfig = GlideConfig(keyBonus = 1.0, spatialScale = 1.0, priorWeight = 0.7, startRadius = 3.0, endRadius = 3.0)
    }
}
