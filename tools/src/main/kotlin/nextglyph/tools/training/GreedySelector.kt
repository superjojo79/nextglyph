package nextglyph.tools.training

/**
 * Phrase candidate avec ses caractéristiques précalculées : masque des lettres et, pour chaque
 * grille, masque des paires de lettres voisines tapées l'une après l'autre.
 */
class CandidatePhrase(val id: Long, val text: String, grids: List<PairIndex>) {

    private val runs: List<String> = SentenceLetters.runs(text)

    /** Bit `i` = lettre `'a' + i` présente. */
    val letters: Int = SentenceLetters.letters(text)

    /** Un masque de paires par grille, dans l'ordre de [grids]. */
    val pairs: List<LongArray> = grids.map { it.mask(runs) }
}

/**
 * Poids de rareté des lettres (en centièmes), d'après le bassin de candidats : la lettre présente
 * dans le plus de phrases vaut 100, une lettre absente 1000, les autres 100 à 1000 au prorata.
 */
object LetterWeights {

    const val MIN_WEIGHT: Int = 100
    const val MAX_WEIGHT: Int = 1000

    fun of(pool: List<CandidatePhrase>): IntArray {
        val counts = IntArray(26)
        for (phrase in pool) {
            var mask = phrase.letters
            while (mask != 0) {
                counts[Integer.numberOfTrailingZeros(mask)]++
                mask = mask and (mask - 1)
            }
        }
        val max = counts.max()
        if (max == 0) return IntArray(26) { MIN_WEIGHT }
        return IntArray(26) { MIN_WEIGHT + (MAX_WEIGHT - MIN_WEIGHT) * (max - counts[it]) / max }
    }
}

/**
 * Sélection gloutonne : à chaque pas, la phrase qui apporte le plus de lettres non couvertes
 * (pondérées par leur rareté dans le bassin) et de paires voisines non couvertes sur les grilles.
 * L'ordre compte : les premières phrases servent le démarrage à froid d'une séance courte.
 *
 * Le score d'une phrase vaut [LETTER_GAIN] × (somme des poids des nouvelles lettres) +
 * [PAIR_GAIN] × (nombre de nouvelles paires, toutes grilles). À score égal, la plus petite
 * identifiant Tatoeba gagne : la sélection est déterministe.
 */
class GreedySelector(private val grids: List<PairIndex>, pool: List<CandidatePhrase>) {

    companion object {
        const val LETTER_GAIN: Long = 10
        const val PAIR_GAIN: Long = 100
    }

    private val pool: List<CandidatePhrase> = pool.sortedBy { it.id }

    /**
     * Les [count] phrases choisies, dans l'ordre de sélection.
     * @throws TrainingPhrasesException si [count] dépasse la taille du bassin.
     */
    fun select(count: Int): List<CandidatePhrase> {
        require(count >= 0) { "Le nombre de phrases à choisir doit être positif ou nul : $count." }
        if (count > pool.size) {
            throw TrainingPhrasesException("Bassin trop petit : $count phrases demandées, ${pool.size} disponibles.")
        }
        val weights = LetterWeights.of(pool)
        val remaining = pool.toMutableList()
        val coveredPairs = grids.map { it.emptyMask() }
        var coveredLetters = 0
        val selected = ArrayList<CandidatePhrase>(count)
        repeat(count) {
            var bestIndex = -1
            var bestGain = Long.MIN_VALUE
            for (index in remaining.indices) {
                val gain = gainOf(remaining[index], weights, coveredLetters, coveredPairs)
                if (gain > bestGain) {
                    bestGain = gain
                    bestIndex = index
                }
            }
            val chosen = remaining.removeAt(bestIndex)
            selected += chosen
            coveredLetters = coveredLetters or chosen.letters
            for (g in grids.indices) PairMasks.orInto(coveredPairs[g], chosen.pairs[g])
        }
        return selected
    }

    private fun gainOf(phrase: CandidatePhrase, weights: IntArray, coveredLetters: Int, coveredPairs: List<LongArray>): Long {
        var letterGain = 0L
        var mask = phrase.letters and coveredLetters.inv()
        while (mask != 0) {
            letterGain += weights[Integer.numberOfTrailingZeros(mask)]
            mask = mask and (mask - 1)
        }
        var pairGain = 0
        for (g in grids.indices) pairGain += PairMasks.countNewBits(phrase.pairs[g], coveredPairs[g])
        return LETTER_GAIN * letterGain + PAIR_GAIN * pairGain
    }
}

/** Couverture d'une sélection : lettres et paires couvertes après les `n` premières phrases. */
object SelectionCoverage {

    fun letters(selection: List<CandidatePhrase>, count: Int): Int {
        var mask = 0
        for (phrase in selection.take(count)) mask = mask or phrase.letters
        return Integer.bitCount(mask)
    }

    fun pairs(selection: List<CandidatePhrase>, grid: Int, count: Int): Int {
        val mask = LongArray(if (selection.isEmpty()) 0 else selection.first().pairs[grid].size)
        for (phrase in selection.take(count)) PairMasks.orInto(mask, phrase.pairs[grid])
        return PairMasks.countBits(mask)
    }
}
