package nextglyph.engine.learn

import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.lexicon.LexiconLanguage

/**
 * Tout ce que le clavier apprend, au même endroit (spec §10.5, §5.5, §5.3, §12) : dictionnaire
 * personnel, mémoire des refus et modèle spatial. Un seul fichier ([LearnedDataFile]), un seul
 * geste pour tout effacer ([clear]).
 *
 * Aucune API Android : l'IME fournit les flux de lecture et d'écriture. Pas thread-safe.
 */
class LearnedData(
    val config: LearningConfig = LearningConfig(),
    val personal: PersonalDictionary = PersonalDictionary(config),
    val rejections: PersistentRejectionStore = PersistentRejectionStore(config),
    val spatial: SpatialModel = SpatialModel(config.spatial),
    val signs: SignCounts = SignCounts(),
    /** Modèle spatial du mode extrême, disposition classique (issue #106, §5.15) : lettres `a`–`z` seulement. */
    val extremeClassic: SpatialModel = SpatialModel(config.spatial),
    /** Modèle spatial du mode extrême, disposition alphabétique (issue #106, §5.15) : lettres `a`–`z` seulement. */
    val extremeAlphabetic: SpatialModel = SpatialModel(config.spatial),
) {

    /** Modèle spatial du mode extrême propre à [kind] : il n'est jamais partagé avec l'autre disposition ni avec le mode normal. */
    fun extremeSpatial(kind: ExtremeLayoutKind): SpatialModel = when (kind) {
        ExtremeLayoutKind.CLASSIC -> extremeClassic
        ExtremeLayoutKind.ALPHABETIC -> extremeAlphabetic
    }

    /** Somme des révisions de toutes les parties : change dès que quelque chose est à enregistrer. */
    val revision: Long get() = personal.revision + rejections.revision + spatial.revision + signs.revision + extremeClassic.revision + extremeAlphabetic.revision

    /** Vrai si rien n'a été appris : ni mot (promu ou en attente), ni refus, ni frappe. */
    val isEmpty: Boolean get() = personal.size == 0 && personal.pendingSize == 0 && rejections.size == 0 && spatial.isEmpty && signs.isEmpty && extremeClassic.isEmpty && extremeAlphabetic.isEmpty

    /**
     * Retire un refus appris (§10.5, réglages) : oublie la paire ([typed], [inserted]) **et** le mot [typed] du
     * dictionnaire personnel (toutes langues), pour que la correction puisse de nouveau s'appliquer.
     * Vrai si quelque chose a changé.
     */
    fun forgetRefusal(typed: String, inserted: String): Boolean {
        var changed = rejections.forget(typed, inserted)
        for (language in LexiconLanguage.SUPPORTED) changed = personal.remove(typed, language) || changed
        return changed
    }

    /**
     * Efface tout l'état appris (§12, « Effacer les données apprises ») : mots promus et en attente,
     * refus, modèles spatiaux (normal et mode extrême) et frappes en attente. Le fichier enregistré est à réécrire ensuite
     * ([LearnedDataFile.write]) ou à supprimer par l'IME.
     */
    fun clear() {
        personal.clear()
        rejections.clear()
        spatial.reset()
        extremeClassic.reset()
        extremeAlphabetic.reset()
        signs.clear()
    }
}
