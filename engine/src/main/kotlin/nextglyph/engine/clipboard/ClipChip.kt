package nextglyph.engine.clipboard

/**
 * Libellé de la puce `📋` de la barre (issue #70, spec §5.13) : le début du texte copié sur une seule ligne,
 * tronqué avec `…` pour tenir dans la largeur disponible.
 */
object ClipChip {

    /** Préfixe du libellé. */
    const val PREFIX: String = "📋 "

    /** Marque de troncature. */
    const val ELLIPSIS: String = "…"

    /** Longueur maximale du texte lu par TalkBack. */
    const val SPOKEN_MAX: Int = 80

    /** [text] sur une seule ligne : suites d'espaces et de retours à la ligne réduites à une espace, bords retirés. */
    fun singleLine(text: String): String = WHITESPACE.replace(text, " ").trim()

    /** Texte lu par TalkBack : [singleLine] limité à [SPOKEN_MAX] caractères, avec `…` s'il est coupé. */
    fun spoken(text: String): String {
        val line = singleLine(text)
        return if (line.length > SPOKEN_MAX) cut(line, SPOKEN_MAX) + ELLIPSIS else line
    }

    /**
     * Libellé de la puce pour [text] : [PREFIX] et le texte sur une ligne ; si [fits] (« ce libellé tient-il ? »,
     * qui mesure le libellé complet) refuse, le plus long début qui tient suivi de `…` (au moins `📋 …`).
     * [fits] doit être monotone : un libellé plus court tient si un plus long tient.
     */
    fun label(text: String, fits: (String) -> Boolean): String {
        val line = singleLine(text)
        val whole = PREFIX + line
        if (fits(whole)) return whole
        var low = 0
        var high = line.length
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (fits(PREFIX + cut(line, middle).trimEnd() + ELLIPSIS)) low = middle else high = middle - 1
        }
        return PREFIX + cut(line, low).trimEnd() + ELLIPSIS
    }

    /** Début de [line] de [length] caractères au plus, sans couper une paire de substitution en deux. */
    private fun cut(line: String, length: Int): String {
        if (length >= line.length) return line
        val end = if (length > 0 && Character.isHighSurrogate(line[length - 1])) length - 1 else length
        return line.substring(0, end)
    }

    private val WHITESPACE = Regex("\\s+")
}
