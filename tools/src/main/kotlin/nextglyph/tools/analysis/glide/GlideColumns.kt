package nextglyph.tools.analysis.glide

import kotlin.math.exp
import kotlin.math.ln

/** Coût d'un préfixe du lexique le long d'un tracé : une colonne (une valeur par point) par préfixe. */
internal interface GlideColumns {

    /** Colonne de la première touche [a]. */
    fun first(a: Int): DoubleArray

    /** Colonne après le passage de la touche [a] à la touche [b] ; la même si la touche est répétée. */
    fun extend(column: DoubleArray, a: Int, b: Int): DoubleArray

    /** Coût du mot qui s'arrête à cette colonne, tout le tracé étant consommé. */
    fun cost(column: DoubleArray): Double

    /** Coût atteint au meilleur point de la colonne : il sert à élaguer les préfixes. */
    fun floor(column: DoubleArray): Double
}

/**
 * Colonnes tirées des probabilités de [GlideNetwork] : `colonne[t]` est la probabilité (somme de tous les alignements,
 * algorithme avant de CTC) que les points `0..t` tracent le préfixe. Deux touches voisines d'un mot diffèrent toujours
 * (les lettres répétées sont fusionnées), donc aucun blanc n'est exigé entre elles. [keyBonus] est retiré du coût à
 * chaque touche après la première, comme dans le décodeur géométrique.
 */
internal class LearnedColumns(logProbabilities: List<DoubleArray>, keyBonus: Double) : GlideColumns {

    private val probabilities = logProbabilities.map { row -> DoubleArray(row.size) { exp(row[it]) } }
    private val bonus = exp(keyBonus)

    override fun first(a: Int): DoubleArray = forward(null, a, 1.0)

    override fun extend(column: DoubleArray, a: Int, b: Int): DoubleArray = if (a == b) column else forward(column, b, bonus)

    private fun forward(previous: DoubleArray?, key: Int, gain: Double): DoubleArray {
        var onKey = 0.0
        var onBlank = 0.0
        // Avant le premier point, seul le préfixe vide existe ; il peut ensuite durer tant que le blanc domine.
        var before = if (previous == null) 1.0 else 0.0
        return DoubleArray(probabilities.size) { t ->
            val row = probabilities[t]
            onBlank = row[0] * (onBlank + onKey)
            onKey = row[key + 1] * (onKey + gain * before)
            before = if (previous == null) before * row[0] else previous[t]
            onKey + onBlank
        }
    }

    override fun cost(column: DoubleArray): Double = -ln(column.last())

    override fun floor(column: DoubleArray): Double = -ln(column.max())
}
