package nextglyph.engine.extreme

/** État de la touche `✦` du mode extrême (§5.15). */
enum class FreeMode {
    /** Mode magique (défaut) : seules les lettres possibles sont tapables. */
    MAGIC,

    /** Toutes les lettres sont libres pour le mot en cours (comme `⇧`) ; le mot est inséré tel quel. */
    WORD,

    /** Toutes les lettres sont libres en permanence (comme `⇪`) ; levé à chaque nouveau champ. */
    LOCKED,
}

/**
 * Machine à états de `✦` (§5.15), calquée sur `⇧` : un appui rend toutes les lettres pour un mot, un double appui
 * (dans le délai de double appui du système) ou un appui long les verrouille, un appui sur un état verrouillé revient
 * au mode magique. La fin du mot ([endWord]) ne retombe que depuis [FreeMode.WORD] ; un nouveau champ ([reset])
 * retombe de tout état.
 *
 * Aucun historique : l'état est la seule donnée, plus l'instant du dernier appui sur `✦` pour détecter le double appui.
 */
class FreeModeState {

    /** État courant. */
    var mode: FreeMode = FreeMode.MAGIC
        private set

    private var lastPressMs = NO_TIME

    /**
     * Appui sur `✦` à [nowMs] (horloge monotone, en millisecondes) ; [doubleTapMs] : délai de double appui.
     * @return le nouvel état.
     * @throws IllegalArgumentException si [doubleTapMs] est négatif.
     */
    fun press(nowMs: Long, doubleTapMs: Long): FreeMode {
        require(doubleTapMs >= 0L) { "Le délai de double appui doit être positif ou nul : $doubleTapMs." }
        when (mode) {
            FreeMode.MAGIC -> {
                mode = FreeMode.WORD
                lastPressMs = nowMs
            }
            FreeMode.WORD -> {
                mode = if (nowMs - lastPressMs <= doubleTapMs) FreeMode.LOCKED else FreeMode.MAGIC
                lastPressMs = NO_TIME
            }
            FreeMode.LOCKED -> {
                mode = FreeMode.MAGIC
                lastPressMs = NO_TIME
            }
        }
        return mode
    }

    /** Appui long : verrouille directement, quel que soit l'état. */
    fun lock() {
        mode = FreeMode.LOCKED
        lastPressMs = NO_TIME
    }

    /** Fin du mot (espace, ponctuation, suggestion, `↵`, curseur déplacé) : seul [FreeMode.WORD] retombe en [FreeMode.MAGIC]. */
    fun endWord() {
        if (mode == FreeMode.WORD) {
            mode = FreeMode.MAGIC
            lastPressMs = NO_TIME
        }
    }

    /** Nouveau champ : retour au mode magique, verrou compris. */
    fun reset() {
        mode = FreeMode.MAGIC
        lastPressMs = NO_TIME
    }

    private companion object {
        const val NO_TIME = Long.MIN_VALUE
    }
}
