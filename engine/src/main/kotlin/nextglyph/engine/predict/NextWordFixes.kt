package nextglyph.engine.predict

import nextglyph.engine.text.TextNormalizer
import java.util.Locale

/**
 * Apostrophes que seul le mot suivant révèle (§5.5) : `dun`, `sil`, `nest`, `cet` peuvent être des mots tels quels,
 * si bien que la validation ne les corrige qu'une fois le mot d'après connu. Règles volontairement étroites.
 */
internal object NextWordFixes {

    private class Rule(val fixed: String, val followers: Set<String>?)

    private val RULES: Map<String, Rule> = mapOf(
        // « dun » n'est pas un mot courant : tout mot qui suit en fait « d'un ».
        "dun" to Rule("d'un", null),
        "sil" to Rule("s'il", setOf("vous", "te", "il", "ils", "y", "en", "faut", "le", "la", "les", "ne", "me", "nous")),
        "nest" to Rule("n'est", setOf("pas", "plus", "jamais", "rien", "que", "ce")),
        // « cet » ne précède qu'un nom ou un adjectif à initiale vocalique : jamais ces mots-ci.
        "cet" to Rule(
            "c'est",
            setOf(
                "un", "une", "le", "la", "les", "pas", "très", "trop", "bien", "mon", "ton", "son", "ça", "pour", "plus",
                "moi", "toi", "lui", "quoi", "de", "des", "du", "à", "comme", "tout", "vraiment",
            ),
        ),
    )

    /** La forme de [previous] devant [next], dans la casse de [previous] ; `null` si aucune règle ne s'applique. */
    fun fix(previous: String, next: String): String? {
        val rule = RULES[previous.lowercase(Locale.ROOT)] ?: return null
        // Un sigle ou un nom en cours de phrase reste tel quel.
        if (previous.length > 1 && previous.drop(1).any { it.isUpperCase() }) return null
        val follower = next.lowercase(Locale.ROOT)
        if (rule.followers != null && follower !in rule.followers) return null
        if (rule.followers == null && !isWordLike(follower)) return null
        return if (previous[0].isUpperCase()) rule.fixed.replaceFirstChar { it.uppercase(Locale.ROOT) } else rule.fixed
    }

    private fun isWordLike(word: String): Boolean = word.isNotEmpty() && word[0].isLetter() &&
        runCatching { TextNormalizer.normalize(word) }.isSuccess
}
