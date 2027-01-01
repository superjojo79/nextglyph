package nextglyph.engine.training.screen

/** Ce que le bilan d'un jeu dit du meilleur score. */
enum class BestLine { NEW_BEST, FIRST_BEST, BEST, NONE }

/** Ligne du bilan commune à « Mots qui tombent » et « Mots dictés ». */
object ResultRules {

    /** [newBest] : la partie a établi le meilleur score ; [bestBefore] : celui d'avant la partie. */
    fun bestLine(newBest: Boolean, bestBefore: Int?): BestLine = when {
        newBest && bestBefore != null -> BestLine.NEW_BEST
        newBest -> BestLine.FIRST_BEST
        bestBefore != null -> BestLine.BEST
        else -> BestLine.NONE
    }
}
