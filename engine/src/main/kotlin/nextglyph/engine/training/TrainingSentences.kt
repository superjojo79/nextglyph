package nextglyph.engine.training

/** Phrase à recopier ; [id] : identifiant Tatoeba de la phrase. */
data class TrainingSentence(val id: Long, val text: String)

/** Phrases d'entraînement d'une langue (`assets/training/<langue>.tsv`), aussi utilisées par les jeux. */
object TrainingSentences {

    /** Phrases d'une séance. */
    const val SESSION_SIZE: Int = 5

    /**
     * Lit un fichier de lignes `identifiant<TAB>phrase`, sans en-tête, dans l'ordre du fichier. Une ligne sans
     * tabulation, à identifiant non positif ou à phrase vide est ignorée ; la marque d'ordre des octets et les retours
     * chariot sont tolérés.
     */
    fun parse(content: String): List<TrainingSentence> = content.removePrefix("\uFEFF").lineSequence().mapNotNull { line ->
        val tab = line.indexOf('\t')
        if (tab <= 0) return@mapNotNull null
        val id = line.substring(0, tab).toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        val text = line.substring(tab + 1).trim()
        if (text.isEmpty()) null else TrainingSentence(id, text)
    }.toList()

    /**
     * Tire [count] phrases à partir de la position [start] (le nombre de phrases déjà servies), en reprenant au début
     * après la dernière. Les fichiers sont ordonnés par utilité : les premières séances servent les plus utiles. Jamais
     * deux fois la même phrase dans un tirage.
     *
     * @throws IllegalArgumentException si [start] est négatif ou [count] non positif.
     */
    fun pick(sentences: List<TrainingSentence>, start: Int, count: Int = SESSION_SIZE): List<TrainingSentence> {
        require(start >= 0) { "La position de départ doit être positive ou nulle ($start)." }
        require(count > 0) { "Le nombre de phrases doit être strictement positif ($count)." }
        if (sentences.isEmpty()) return emptyList()
        return List(minOf(count, sentences.size)) { sentences[((start.toLong() + it) % sentences.size).toInt()] }
    }
}
