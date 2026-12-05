package nextglyph.engine.predict

import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.text.TextNormalizer
import java.util.Locale

/**
 * Reconnaît une phrase qui commence comme une question, pour que la touche dynamique du mode extrême propose `?`
 * (§5.15). Simple indice : rien n'est inséré sans un appui.
 */
internal object Questions {

    private val FRENCH_STARTS = setOf("pourquoi", "comment", "combien", "où", "qui", "quel", "quelle", "quels", "quelles", "est-ce", "qu'est-ce")
    private val FRENCH_LINKS = setOf("et", "mais", "alors", "donc")
    private val ENGLISH_STARTS = setOf(
        "what", "why", "how", "who", "where", "which", "do", "does", "did", "is", "are", "was", "were", "can", "could", "would", "should", "have", "has",
    )
    private const val ENDS = ".?!…\n"

    /**
     * [text] : le texte avant le curseur ; [language] : la langue de la phrase ; [truncated] : le texte est une fenêtre,
     * son début n'est alors pas forcément un début de phrase.
     */
    fun isQuestion(text: CharSequence, language: String, truncated: Boolean): Boolean {
        val trimmed = text.toString().replace('’', '\'').replace('‑', '-').trimEnd(' ', '\u00A0', '\u202F')
        if (trimmed.isEmpty() || trimmed.last() in ENDS) return false
        val start = trimmed.indexOfLast { it in ENDS }
        val words = trimmed.substring(start + 1).lowercase(Locale.ROOT).split(' ', '\u00A0', '\u202F', ',').filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        val knownStart = start >= 0 || !truncated
        return when (language) {
            LexiconLanguage.FRENCH -> (knownStart && startsFrench(words)) || words.any(::isInversion)
            LexiconLanguage.ENGLISH -> knownStart && words[0] in ENGLISH_STARTS
            else -> false
        }
    }

    private fun startsFrench(words: List<String>): Boolean {
        val first = if (words.size > 1 && words[0] in FRENCH_LINKS) words[1] else words[0]
        return first in FRENCH_STARTS
    }

    /** Inversion de la liste, seule ou après une élision (`qu'a-t-il`). */
    private fun isInversion(word: String): Boolean {
        val part = word.substringAfterLast('\'')
        val key = try {
            TextNormalizer.normalize(part)
        } catch (_: IllegalArgumentException) {
            return false
        }
        return Inversions.isInversion(key)
    }
}
