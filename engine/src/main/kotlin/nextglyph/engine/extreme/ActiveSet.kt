package nextglyph.engine.extreme

import nextglyph.engine.lexicon.Distribution

/**
 * Ensemble actif `V(p)` (§5.15, cadrage §3.12) : le plus petit ensemble de lettres dont la masse cumulée atteint `1 − ε`
 * de la masse des lettres de la grille (la fin de mot et le trait d'union sont exclus). Une lettre de probabilité
 * nulle n'est jamais active. Masse nulle : toutes les cases sont actives.
 *
 * Le résultat est un masque de bits sur [AlphabeticGrid.CHARS] ; les règles qui ne dépendent pas de la masse (position 1
 * jamais filtrée, lettres protégées, préfixe inconnu) sont appliquées par [ExtremeKeyboard].
 */
object ActiveSet {

    /** Tolérance relative sur la masse cumulée (arrondis des probabilités flottantes). */
    private const val TOLERANCE = 1e-9

    /**
     * Probabilités `P(c | p)` des 27 cases de la grille, extraites de [distribution] dans [out] (une valeur par case).
     * @throws IllegalArgumentException si [out] n'a pas 27 cases.
     */
    fun probabilities(distribution: Distribution, out: DoubleArray) {
        requireSize(out)
        for (i in 0 until AlphabeticGrid.SIZE) out[i] = distribution.probability(AlphabeticGrid.CHARS[i])
    }

    /**
     * Un masque par valeur de [epsilons], dans le même ordre.
     *
     * @param probabilities `P(c | p)` pour chacune des [AlphabeticGrid.SIZE] cases.
     * @throws IllegalArgumentException si la taille est mauvaise, une probabilité n'est pas positive ou nulle et finie,
     *   ou un ε n'est pas dans `[0 ; 1[`.
     */
    fun masks(probabilities: DoubleArray, epsilons: DoubleArray): IntArray {
        requireProbabilities(probabilities)
        require(epsilons.all { it >= 0.0 && it < 1.0 }) { "ε doit être dans [0 ; 1[ : ${epsilons.toList()}." }
        val order = IntArray(AlphabeticGrid.SIZE)
        val count = rank(probabilities, order)
        val total = probabilities.sum()
        return IntArray(epsilons.size) { maskOf(probabilities, order, count, total, epsilons[it]) }
    }

    /**
     * Masque pour un seul [epsilon] ; [scratch] est un tampon de 27 entiers que l'appelant peut réutiliser pour éviter
     * toute allocation à chaque frappe.
     * @throws IllegalArgumentException comme [masks], ou si [scratch] n'a pas 27 cases.
     */
    fun mask(probabilities: DoubleArray, epsilon: Double, scratch: IntArray = IntArray(AlphabeticGrid.SIZE)): Int {
        requireProbabilities(probabilities)
        require(epsilon >= 0.0 && epsilon < 1.0) { "ε doit être dans [0 ; 1[ : $epsilon." }
        require(scratch.size == AlphabeticGrid.SIZE) { "Le tampon doit avoir ${AlphabeticGrid.SIZE} cases (reçu ${scratch.size})." }
        val count = rank(probabilities, scratch)
        return maskOf(probabilities, scratch, count, probabilities.sum(), epsilon)
    }

    /** Poids relatifs `r(c) = P(c) / max P` ; tous à 1 si aucune lettre n'a de probabilité. */
    fun relativeWeights(probabilities: DoubleArray): DoubleArray {
        requireSize(probabilities)
        val max = probabilities.max()
        return DoubleArray(probabilities.size) { if (max > 0.0) probabilities[it] / max else 1.0 }
    }

    /** Écrit dans [order] les index des probabilités non nulles, de la plus grande à la plus petite (index croissant à égalité) ; renvoie leur nombre. */
    private fun rank(probabilities: DoubleArray, order: IntArray): Int {
        var count = 0
        for (index in probabilities.indices) {
            val p = probabilities[index]
            if (p <= 0.0) continue
            // Insertion : les index arrivent par ordre croissant, donc une égalité garde le plus petit en premier.
            var at = count
            while (at > 0 && probabilities[order[at - 1]] < p) {
                order[at] = order[at - 1]
                at--
            }
            order[at] = index
            count++
        }
        return count
    }

    private fun maskOf(probabilities: DoubleArray, order: IntArray, count: Int, total: Double, epsilon: Double): Int {
        if (total <= 0.0) return AlphabeticGrid.FULL_MASK
        val target = (1.0 - epsilon) * total * (1.0 - TOLERANCE)
        var mask = 0
        var cumulative = 0.0
        for (rank in 0 until count) {
            if (cumulative >= target) break
            val index = order[rank]
            mask = mask or (1 shl index)
            cumulative += probabilities[index]
        }
        return mask
    }

    private fun requireSize(values: DoubleArray) =
        require(values.size == AlphabeticGrid.SIZE) { "Il faut ${AlphabeticGrid.SIZE} probabilités, une par case (reçu ${values.size})." }

    private fun requireProbabilities(probabilities: DoubleArray) {
        requireSize(probabilities)
        require(probabilities.all { it.isFinite() && it >= 0.0 }) { "Les probabilités doivent être positives ou nulles." }
    }
}
