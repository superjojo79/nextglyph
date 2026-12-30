package nextglyph.tools.wordlists

import java.util.Locale

/** Graphie propre à l'américain ([american]) et son équivalent britannique, ou `null` s'il n'en a pas. */
data class SpellingVariant(val american: String, val british: String?)

/** Liste de l'anglais britannique et table des graphies qui a servi à la construire. */
data class BritishWordList(val result: WordListResult, val variants: List<SpellingVariant>)

/**
 * Appariement des graphies britanniques et américaines (issue #81), sans autre source que les listes SCOWL : une
 * forme propre au britannique est rapprochée d'une forme propre à l'américain quand le remplacement d'une
 * séquence de [RULES] donne exactement cette forme. La table VarCon n'est pas dans l'archive des listes.
 */
object BritishVariant {

    /** Séquences (britannique → américaine), essayées dans cet ordre, à chaque position puis à toutes. */
    val RULES: List<Pair<String, String>> = listOf(
        "our" to "or", "is" to "iz", "ys" to "yz", "tre" to "ter", "bre" to "ber", "vre" to "ver", "cre" to "cer",
        "gre" to "ger", "fre" to "fer", "ll" to "l", "l" to "ll", "ogu" to "og", "ogue" to "og", "ae" to "e",
        "oe" to "e", "ence" to "ense", "mme" to "m", "eable" to "able", "dge" to "dg", "que" to "ck", "que" to "k",
        "ement" to "ment", "grey" to "gray", "ce" to "se", "se" to "ce", "plough" to "plow", "yre" to "ire",
        "ou" to "o", "pp" to "p", "tt" to "t", "ss" to "s", "ey" to "y", "ey" to "ay", "ph" to "f",
        "ction" to "xion", "ould" to "old", "mould" to "mold", "sceptic" to "skeptic", "pyjama" to "pajama",
        "tyre" to "tire", "kerb" to "curb", "gaol" to "jail", "aluminium" to "aluminum", "storey" to "story",
        "draught" to "draft", "llery" to "lry", "mum" to "mom", "maths" to "math", "moustache" to "mustache",
        "aeroplane" to "airplane", "cosy" to "cozy", "ageing" to "aging", "axe" to "ax", "manoeuvr" to "maneuver",
        "manoeuvre" to "maneuver",
        // Flexions et mots isolés relevés dans le corpus après une première mesure (voir docs/analysis/GB1).
        "red" to "ered", "ring" to "ering", "sing" to "cing", "sed" to "ced", "lity" to "lty", "lette" to "let",
        "artef" to "artif", "aptor" to "apter", "liquor" to "licor", "whisky" to "whiskey", "miaow" to "meow",
        "mollusc" to "mollusk", "nought" to "naught", "arse" to "ass", "tsar" to "czar", "zz" to "z",
        "flaut" to "flut", "furore" to "furor", "ambience" to "ambiance",
    )

    /**
     * Table des graphies des listes [scowl] :
     * - un couple par forme propre au britannique qui a un équivalent propre à l'américain ;
     * - une ligne sans équivalent ([SpellingVariant.british] `null`) par forme américaine restée seule.
     *
     * Quand plusieurs formes britanniques répondent à la même américaine, la plus courante (niveau SCOWL le plus
     * bas, puis ordre des caractères) vient en premier : c'est celle que le clavier propose. Une forme américaine
     * qui existe aussi, à la casse près, dans les listes communes ou britanniques n'est pas dans la table.
     */
    fun variants(scowl: List<ScowlEntry>): List<SpellingVariant> {
        val levels = scowl.groupBy { it.dialect }.mapValues { (_, entries) ->
            entries.groupBy({ it.form }, { it.level }).mapValues { it.value.min() }
        }
        val common = levels[ScowlDialect.COMMON].orEmpty()
        val american = levels[ScowlDialect.AMERICAN].orEmpty()
        val british = levels[ScowlDialect.BRITISH].orEmpty()
        val kept = (common.keys + british.keys).mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        val americanOnly = american.keys.filterTo(LinkedHashSet()) { it.lowercase(Locale.ROOT) !in kept }

        val pairs = HashMap<String, MutableList<String>>()
        val britishOnly = british.keys.filter { it !in common && it !in american }
        for (form in britishOnly.sortedWith(compareBy<String> { british.getValue(it) }.thenBy { it })) {
            val match = candidates(form).firstOrNull { it in americanOnly } ?: continue
            pairs.getOrPut(match) { ArrayList() } += form
        }
        return americanOnly.sorted().flatMap { form ->
            pairs[form]?.map { SpellingVariant(form, it) } ?: listOf(SpellingVariant(form, null))
        }
    }

    /** Graphies américaines possibles de [british]. */
    private fun candidates(british: String): Sequence<String> = RULES.asSequence().flatMap { (from, to) ->
        val positions = generateSequence(british.indexOf(from)) { british.indexOf(from, it + 1) }
            .takeWhile { it >= 0 }
            .toList()
        val single = positions.map { british.substring(0, it) + to + british.substring(it + from.length) }
        if (positions.size > 1) single + british.replace(from, to) else single
    }.filter { it != british }
}
