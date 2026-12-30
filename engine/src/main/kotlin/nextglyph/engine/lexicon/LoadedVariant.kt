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
    fun isOutdated(wanted: EnglishVariant): Boolean = loaded != wanted
}
