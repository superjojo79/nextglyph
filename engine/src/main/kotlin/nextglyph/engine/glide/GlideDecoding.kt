package nextglyph.engine.glide

import nextglyph.engine.predict.PredictionConfig

/**
 * Réglages du décodage d'un glissement. Les valeurs par défaut sont celles de l'encodeur appris, choisies sur le jeu de
 * développement (`docs/analysis/G1b-glissement-appris.md`).
 *
 * @property points nombre de points du tracé rééchantillonné à pas constant le long du tracé.
 * @property keyBonus coût retiré pour chaque lettre atteinte après la première.
 * @property spatialScale facteur du coût spatial dans le score.
 * @property priorWeight facteur de `ln P(mot)` dans le score.
 * @property startRadius distance maximale entre le premier point et le centre de la première lettre.
 * @property endRadius distance maximale entre le dernier point et le centre de la dernière lettre.
 * @property beam nombre de préfixes gardés par profondeur du trie.
 * @property margin écart de score au meilleur mot complet au-delà duquel un préfixe est abandonné.
 * @property budget nombre maximal de prolongements de colonne par tracé.
 * @property rescored nombre d'hypothèses gardées avant le reclassement par le contexte.
 * @property lambda part des bigrammes dans l'a priori du contexte.
 */
data class GlideDecoding(
    val points: Int = 64,
    val keyBonus: Double = 1.0,
    val spatialScale: Double = 1.0,
    val priorWeight: Double = 0.7,
    val startRadius: Double = 3.0,
    val endRadius: Double = 3.0,
    val beam: Int = 600,
    val margin: Double = 15.0,
    val budget: Int = 100_000,
    val rescored: Int = 50,
    val lambda: Double = DEFAULT_LAMBDA,
    val engine: PredictionConfig = PredictionConfig(),
) {
    init {
        require(points >= 2) { "Le tracé rééchantillonné compte au moins deux points ($points)." }
        require(keyBonus >= 0.0 && keyBonus.isFinite()) { "keyBonus ne peut pas être négatif ($keyBonus)." }
        require(spatialScale > 0.0 && spatialScale.isFinite()) { "spatialScale doit être strictement positif ($spatialScale)." }
        require(priorWeight >= 0.0 && priorWeight.isFinite()) { "priorWeight ne peut pas être négatif ($priorWeight)." }
        require(startRadius > 0.0 && endRadius > 0.0) { "Les rayons doivent être strictement positifs ($startRadius, $endRadius)." }
        require(beam >= 1) { "Le faisceau doit garder au moins un préfixe ($beam)." }
        require(margin > 0.0) { "La marge doit être strictement positive ($margin)." }
        require(budget >= 1) { "Le budget compte au moins un prolongement ($budget)." }
        require(rescored >= 1) { "Au moins une hypothèse doit être gardée ($rescored)." }
        require(lambda in 0.0..1.0) { "λ doit être dans [0, 1] ($lambda)." }
    }

    companion object {
        const val DEFAULT_LAMBDA: Double = 0.7
    }
}
