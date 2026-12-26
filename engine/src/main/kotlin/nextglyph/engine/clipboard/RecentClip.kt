package nextglyph.engine.clipboard

/**
 * Fraîcheur du dernier texte copié (issue #70, spec §5.13) : la puce `📋` de la barre ne propose le texte le
 * plus récent de l'[ClipboardHistory] que s'il a été copié il y a moins de [maxAgeMs]. L'horodatage reste **en
 * mémoire seulement**, comme l'historique : jamais écrit sur disque ni journalisé.
 *
 * @param clock horloge monotone en millisecondes (injectée pour les tests ; `SystemClock.elapsedRealtime` sur Android).
 */
class RecentClip(private val clock: () -> Long, private val maxAgeMs: Long = DEFAULT_MAX_AGE_MS) {

    private var text: String? = null
    private var copiedAt = 0L

    init {
        require(maxAgeMs > 0) { "Durée de fraîcheur invalide : $maxAgeMs." }
    }

    /** Note que [text] vient d'être copié (à l'instant de l'horloge) ; une copie répétée du même texte rajeunit l'entrée. */
    fun onCopied(text: String) {
        this.text = text
        copiedAt = clock()
    }

    /**
     * Texte à proposer : celui qui a été noté, s'il est encore frais **et** toujours en tête de l'historique
     * ([latest], `null` si l'historique est vide ou effacé) ; `null` sinon. Frais : âge strictement inférieur à [maxAgeMs].
     */
    fun current(latest: String?): String? {
        val noted = text ?: return null
        return if (noted == latest && clock() - copiedAt < maxAgeMs) noted else null
    }

    /**
     * Millisecondes avant que [current] ne devienne `null` pour [latest] (au moins 1), ou 0 s'il n'y a rien
     * à proposer : délai de la prochaine invalidation à planifier.
     */
    fun remainingMs(latest: String?): Long =
        if (current(latest) == null) 0L else maxOf(1L, maxAgeMs - (clock() - copiedAt))

    /** Oublie le texte noté s'il est [text] (effacé par l'utilisateur) : il n'est plus gardé en mémoire ici. */
    fun forget(text: String) {
        if (this.text == text) this.text = null
    }

    fun clear() {
        text = null
    }

    companion object {
        /** Deux minutes. */
        const val DEFAULT_MAX_AGE_MS: Long = 120_000L
    }
}
