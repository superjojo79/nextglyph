package nextglyph.engine.lm

/**
 * Limite de mémoire du second avis (§5.5) : au plus [capacity] modèles chargés à la fois. Un modèle n'est chargé qu'à
 * la première phrase dans sa langue ; au-delà de la limite, le moins récemment utilisé est libéré.
 *
 * @param available langues activées qui ont un modèle.
 */
class NeuralSlots(available: Set<String>, private val capacity: Int = DEFAULT_CAPACITY) {
    /** Ce que demande une phrase en [load] : charger ce modèle, après avoir libéré [evict] s'il y en a un. */
    data class Change(val load: String, val evict: String?)

    private val available = HashSet(available)

    /** Langues chargées ou en cours de chargement, la plus récemment utilisée en dernier. */
    private val loaded = LinkedHashSet<String>()

    init {
        require(capacity >= 1) { "Il faut pouvoir charger au moins un modèle ($capacity)." }
    }

    /** La phrase en cours est en [language] : `null` si rien ne change (déjà chargé, ou langue sans modèle). */
    fun use(language: String): Change? {
        if (language !in available) return null
        val known = loaded.remove(language)
        loaded.add(language)
        if (known) return null
        val evict = if (loaded.size > capacity) loaded.first() else null
        evict?.let(loaded::remove)
        return Change(language, evict)
    }

    /** [language] est-elle toujours chargée ou en cours de chargement ? */
    fun holds(language: String): Boolean = language in loaded

    /** Le modèle de [language] n'a pas pu être chargé : sa place est rendue et il n'est plus demandé. */
    fun fail(language: String) {
        loaded.remove(language)
        available.remove(language)
    }

    companion object {
        /** Chaque modèle coûte environ 25 Mo (LM1) : deux suffisent à une saisie bilingue. */
        const val DEFAULT_CAPACITY = 2
    }
}
