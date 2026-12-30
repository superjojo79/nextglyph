package nextglyph.engine.training

import nextglyph.engine.session.InputSession

/**
 * Langue imposée à la session le temps d'un champ d'entraînement, puis rendue : le verrou que l'utilisateur avait
 * choisi (menu de l'espace) est rétabli au champ suivant.
 */
class LanguageOverride {

    private var active = false
    private var previous: String? = null
    private var inTrainingField = false

    /** Verrou choisi par l'utilisateur (menu de l'espace) : ignoré dans un champ d'entraînement, qui impose sa langue. */
    fun userLock(session: InputSession, code: String?) {
        if (!inTrainingField) session.lockLanguage(code)
    }

    /**
     * À appeler à chaque champ et après chaque installation des prédicteurs de [session], dont les langues sont
     * [available]. [wanted] : la langue du champ d'entraînement, ou `null` pour un champ ordinaire. Sans effet tant que
     * les prédicteurs ne sont pas prêts ([available] vide).
     */
    fun apply(session: InputSession, wanted: String?, available: List<String>) {
        inTrainingField = wanted != null
        if (available.isEmpty()) return
        if (wanted != null && wanted in available) {
            if (!active) {
                previous = session.lockedLanguage
                active = true
            }
            session.lockLanguage(wanted)
        } else if (active) {
            active = false
            session.lockLanguage(previous?.takeIf { it in available })
        }
    }
}
