package nextglyph.engine.lexicon

/**
 * Variante anglaise des dictionnaires chargés (issue #81). Sans choix enregistré, la variante suit la langue du
 * téléphone, qui peut changer sans qu'aucun réglage ne bouge : on compare donc à ce qui est chargé, pas au réglage
 * précédent.
 */
class LoadedVariant {
    private var loaded: EnglishVariant? = null

    /** Note que les dictionnaires de [variant] sont demandés. */
    fun load(variant: EnglishVariant) {
        loaded = variant
    }

    /** Vrai si les dictionnaires demandés ne sont pas ceux de [wanted]. */
    fun isOutdated(wanted: EnglishVariant): Boolean = isOutdated(wanted, englishUsed = true)

    /**
     * Vrai si les dictionnaires demandés ne sont pas ceux de [wanted] **et** que l'anglais sert à la frappe
     * ([englishUsed]). Si l'anglais n'est ni actif ni utilisé en repli par les prédicteurs, sa variante ne justifie
     * pas de recharger les lexiques (issue #143) : elle sera revérifiée quand l'anglais servira.
     */
    fun isOutdated(wanted: EnglishVariant, englishUsed: Boolean): Boolean = englishUsed && loaded != wanted

    companion object {
        /**
         * Vrai si les prédicteurs construits pour les langues [active] à partir des lexiques [loaded] (leurs codes)
         * utilisent l'anglais : l'anglais est actif et chargé, ou bien aucune langue active n'a de lexique chargé et
         * le repli de `rebuildPredictors` sur les langues embarquées (`fr`, `en`) inclut l'anglais (issue #143).
         */
        fun usesEnglish(active: List<String>, loaded: Collection<String>): Boolean {
            val available = active.filter { it in loaded }
            return if (available.isEmpty()) {
                LexiconLanguage.ENGLISH in loaded
            } else {
                LexiconLanguage.ENGLISH in available
            }
        }
    }
}
