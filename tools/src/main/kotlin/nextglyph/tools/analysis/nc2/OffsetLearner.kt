package nextglyph.tools.analysis.nc2

import nextglyph.tools.analysis.noisy.KeyOffsets

/**
 * Apprend le décalage moyen de la frappe de chaque lettre (modèle spatial, §5.3) : moyenne des positions observées par
 * rapport au centre de la touche, tirée vers [prior] avec le poids [priorWeight] (en frappes). Sans observation, le
 * résultat est [prior]. Seuls des cumuls par lettre sont gardés (aucune suite de frappes, règle de confidentialité de #46).
 */
class OffsetLearner(private val prior: KeyOffsets = KeyOffsets.NONE, private val priorWeight: Double = 10.0) {
    private val weight = DoubleArray(LETTERS)
    private val sumX = DoubleArray(LETTERS)
    private val sumY = DoubleArray(LETTERS)

    init {
        require(priorWeight > 0.0 && priorWeight.isFinite()) { "Le poids du point de départ doit être strictement positif ($priorWeight)." }
    }

    /** Une frappe de la lettre [letter] tombée en ([dx], [dy]) par rapport au centre de sa touche, comptée pour [observationWeight]. */
    fun add(letter: Char, dx: Double, dy: Double, observationWeight: Double = 1.0) {
        require(letter in 'a'..'z') { "La lettre doit être entre a et z ($letter)." }
        require(observationWeight > 0.0 && observationWeight.isFinite()) { "Le poids d'une frappe doit être strictement positif ($observationWeight)." }
        val i = letter - 'a'
        weight[i] += observationWeight
        sumX[i] += observationWeight * dx
        sumY[i] += observationWeight * dy
    }

    /** Poids total des frappes de [letter]. */
    fun observations(letter: Char): Double = if (letter in 'a'..'z') weight[letter - 'a'] else 0.0

    /** Décalages estimés. */
    fun offsets(): KeyOffsets = KeyOffsets(
        DoubleArray(LETTERS) { (priorWeight * prior.dx('a' + it) + sumX[it]) / (priorWeight + weight[it]) },
        DoubleArray(LETTERS) { (priorWeight * prior.dy('a' + it) + sumY[it]) / (priorWeight + weight[it]) },
    )

    private companion object {
        const val LETTERS = 26
    }
}
