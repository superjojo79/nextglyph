package nextglyph.engine.lm

import nextglyph.engine.lexicon.LexiconLanguage
import java.text.Normalizer
import java.util.Locale

/**
 * Découpage d'un texte en mots tels que le modèle les a appris (`tools/lm/text.py`) : minuscules, élisions
 * françaises séparées (`j'ai` donne `j'`, `ai` ; dans les autres langues, le mot reste entier), tout nombre remplacé par [BpeEncoder.NUMBER_TOKEN], ponctuation ignorée.
 */
object LmWords {
    private val elisions = setOf("c", "d", "j", "l", "m", "n", "s", "t", "qu", "jusqu", "lorsqu", "puisqu", "quoiqu")
    private val word = Regex("""\p{L}+(?:['-]\p{L}+)*'?|\p{Nd}+""")

    fun split(text: CharSequence, language: String = LexiconLanguage.FRENCH): List<String> {
        val prefixes = if (language == LexiconLanguage.FRENCH) elisions else emptySet()
        val result = ArrayList<String>()
        // Mêmes variantes que le clavier accepte : accents décomposés, apostrophes et trait d'union insécable.
        val normal = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(Locale.ROOT)
            .replace('’', '\'').replace('ʼ', '\'').replace('‑', '-')
        for (match in word.findAll(normal)) {
            var rest = match.value
            if (rest.first().isDigit()) {
                result += BpeEncoder.NUMBER_TOKEN
                continue
            }
            while ('\'' in rest && rest.substringBefore('\'') in prefixes) {
                result += rest.substringBefore('\'') + "'"
                rest = rest.substringAfter('\'')
            }
            // L'apostrophe finale ne reste qu'après une élision (`l'`), le mot suivant étant en cours de saisie.
            if (rest.endsWith('\'') && rest.dropLast(1) !in prefixes) rest = rest.dropLast(1)
            if (rest.isNotEmpty()) result += rest
        }
        return result
    }
}
