package nextglyph.engine.lm

import java.util.Locale

/**
 * Découpage d'un texte en mots tels que le modèle les a appris (`tools/lm/text.py`) : minuscules, élisions
 * françaises séparées (`j'ai` donne `j'`, `ai`), tout nombre remplacé par [BpeEncoder.NUMBER_TOKEN], ponctuation ignorée.
 */
object LmWords {
    private val elisions = setOf("c", "d", "j", "l", "m", "n", "s", "t", "qu", "jusqu", "lorsqu", "puisqu", "quoiqu")
    private val word = Regex("""\p{L}+(?:['-]\p{L}+)*|\p{Nd}+""")

    fun split(text: CharSequence): List<String> {
        val result = ArrayList<String>()
        for (match in word.findAll(text.toString().lowercase(Locale.ROOT).replace('’', '\''))) {
            var rest = match.value
            if (rest.first().isDigit()) {
                result += BpeEncoder.NUMBER_TOKEN
                continue
            }
            while ('\'' in rest && rest.substringBefore('\'') in elisions) {
                result += rest.substringBefore('\'') + "'"
                rest = rest.substringAfter('\'')
            }
            result += rest
        }
        return result
    }
}
