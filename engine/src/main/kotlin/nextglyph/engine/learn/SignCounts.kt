package nextglyph.engine.learn

/**
 * Compteurs par signe de ponctuation (§5.15, §12) : combien de fois chacun a été tapé, pour classer le menu d'appui
 * long de la touche dynamique. Rien d'autre : ni ordre de frappe, ni date, ni texte. Seuls les signes de [TRACKED]
 * sont comptés.
 */
class SignCounts {

    private val counts = IntArray(TRACKED.size)

    /** Change à chaque modification : quelque chose est à enregistrer. */
    var revision: Long = 0L
        private set

    val isEmpty: Boolean get() = counts.all { it == 0 }

    /** Compte un appui sur [sign] ; sans effet s'il n'est pas suivi. */
    fun record(sign: String) {
        val i = TRACKED.indexOf(sign)
        if (i < 0) return
        // Au plafond, tout est divisé par deux : le classement suit les habitudes récentes et reste borné.
        if (counts[i] >= MAX_COUNT) for (j in counts.indices) counts[j] /= 2
        counts[i]++
        revision++
    }

    fun count(sign: String): Int = TRACKED.indexOf(sign).let { if (it < 0) 0 else counts[it] }

    /** [signs] du plus au moins utilisé ; à égalité, l'ordre fourni est gardé. */
    fun order(signs: List<String>): List<String> = signs.sortedByDescending(::count)

    fun clear() {
        if (isEmpty) return
        counts.fill(0)
        revision++
    }

    /** Les compteurs non nuls, dans l'ordre de [TRACKED]. */
    internal fun snapshot(): List<Pair<String, Int>> = TRACKED.indices.filter { counts[it] > 0 }.map { TRACKED[it] to counts[it] }

    /** Remplace les compteurs ; un signe inconnu est ignoré. */
    internal fun restore(entries: List<Pair<String, Int>>) {
        counts.fill(0)
        for ((sign, count) in entries) {
            val i = TRACKED.indexOf(sign)
            if (i >= 0) counts[i] = count.coerceIn(0, MAX_COUNT)
        }
        revision++
    }

    companion object {
        /** Signes suivis : ceux du menu de la touche dynamique. */
        val TRACKED: List<String> = listOf("'", ",", ".", "-", "?", "!", ":", "…")
        const val MAX_COUNT: Int = 10_000
    }
}
