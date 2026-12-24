package nextglyph.engine.predict

/**
 * Second avis sur l'ordre des candidats d'un mot (le modèle neuronal, rapport LM1). Il ne peut que réordonner
 * et repondérer ce que le moteur propose.
 */
fun interface CandidateRanker {
    /**
     * [candidates] (ordre et probabilités du moteur) reclassés, ou `null` si l'avis n'est pas disponible : le moteur
     * décide alors seul. Ne doit pas bloquer le fil de saisie.
     */
    fun rank(candidates: List<Candidate>): List<Candidate>?

    /**
     * Juge de la correction automatique (issue #105) : `P(texte | phrase)` de chacun des [texts], dans l'ordre, ou
     * `null` s'il n'est pas disponible : le décodeur à canal bruité décide alors seul. Ne doit pas bloquer le fil de
     * saisie.
     */
    fun contextProbabilities(texts: List<String>): List<Double>? = null
}
