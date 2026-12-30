package nextglyph.tools.wordlists

import java.util.Locale

/** Graphie propre à l'américain ([american]) et son équivalent britannique, ou `null` s'il n'en a pas. */
data class SpellingVariant(val american: String, val british: String?)

/** Liste de l'anglais britannique et table des graphies qui a servi à la construire. */
data class BritishWordList(
    val result: WordListResult,
    val variants: List<SpellingVariant>,
    val accepted: List<AcceptedSpelling>,
    val contextPairs: List<Pair<String, String>>,
    val names: List<String>,
) {
    /** Lignes de `en-GB.variants.tsv` : couples, contexte seul (`<`) et noms connus (`=`). */
    fun spellingLines(): List<String> = variants.map { "${it.american}\t${it.british.orEmpty()}" } +
        contextPairs.map { "<${it.first}\t${it.second}" } + names.map { "=$it\t" }
}

/** Graphie admise sans être proposée, et la forme proposée à sa place. */
data class AcceptedSpelling(val form: String, val preferred: String?)

/**
 * Appariement des graphies britanniques et américaines (issue #81), sans autre source que les listes SCOWL : une
 * forme propre au britannique est rapprochée d'une forme propre à l'américain quand le remplacement d'une
 * séquence de [RULES] donne exactement cette forme. La table VarCon n'est pas dans l'archive des listes.
 */
object BritishVariant {

    /** Séquences (britannique → américaine), essayées dans cet ordre, à chaque position puis à toutes. */
    val GENERAL_RULES: List<Pair<String, String>> = listOf(
        "our" to "or", "is" to "iz", "ys" to "yz", "tre" to "ter", "bre" to "ber", "vre" to "ver", "cre" to "cer",
        "gre" to "ger", "fre" to "fer", "ll" to "l", "l" to "ll", "ogu" to "og", "ogue" to "og", "ae" to "e",
        "oe" to "e", "ence" to "ense", "mme" to "m", "eable" to "able", "dge" to "dg", "que" to "ck", "que" to "k",
        "ement" to "ment", "grey" to "gray", "ce" to "se", "se" to "ce", "plough" to "plow", "yre" to "ire",
        "ou" to "o", "pp" to "p", "tt" to "t", "ss" to "s", "ey" to "y", "ey" to "ay", "ph" to "f",
        "ction" to "xion", "ould" to "old",
    )

    /** Règles visant un mot précis, ajoutées au vu des formes restées sans équivalent (GB1 mesure avec et sans). */
    val WORD_RULES: List<Pair<String, String>> = listOf(
        "mould" to "mold", "sceptic" to "skeptic", "pyjama" to "pajama",
        "tyre" to "tire", "kerb" to "curb", "gaol" to "jail", "aluminium" to "aluminum", "storey" to "story",
        "draught" to "draft", "llery" to "lry", "mum" to "mom", "maths" to "math", "moustache" to "mustache",
        "aeroplane" to "airplane", "cosy" to "cozy", "ageing" to "aging", "axe" to "ax", "manoeuvr" to "maneuver",
        "manoeuvre" to "maneuver",
    )

    /** Flexions et mots isolés ajoutés d'après les formes restées sans équivalent les plus fréquentes (GB1 mesure avec et sans). */
    val CORPUS_RULES: List<Pair<String, String>> = listOf(
        "red" to "ered", "ring" to "ering", "sing" to "cing", "sed" to "ced", "lity" to "lty", "lette" to "let",
        "artef" to "artif", "aptor" to "apter", "liquor" to "licor", "whisky" to "whiskey", "miaow" to "meow",
        "mollusc" to "mollusk", "nought" to "naught", "arse" to "ass", "tsar" to "czar", "zz" to "z",
        "flaut" to "flut", "furore" to "furor", "ambience" to "ambiance",
    )

    val RULES: List<Pair<String, String>> = GENERAL_RULES + WORD_RULES + CORPUS_RULES
    /** Règles qui valent aussi pour une forme à majuscule : dérivés en -ise (`Americanise`). */
    private val PROPER_NAME_RULES: List<Pair<String, String>> = listOf("is" to "iz", "ys" to "yz")

    /**
     * Formes britanniques que les règles courtes apparient à tort à un autre mot (`cree` et `cere`, `manilla` et
     * `Manila`), relues une par une sur les couples de ces règles (voir docs/analysis/GB1).
     */
    val EXCLUDED_BRITISH: Set<String> = setOf(
        "aeq", "aerogenic", "aerose", "aerugo", "aet", "bael", "barque", "barque's", "barques", "claroes", "cosiness",
        "cree", "cree's", "crees", "daeva", "freity", "goey", "gre", "greenuk", "haem", "increate", "kaed", "loesses", "manilla", "matres",
        "oecus", "poe", "proemial", "rouble", "rouble's", "roubles", "saeta", "stree", "taels", "tref", "ventre", "verey",
    )

    /** Fins de mot où `oe` vient d'un `o` suivi d'une désinence (`shoer`, `vetoer`), pas d'une ligature. */
    private val O_INFLECTIONS = setOf("", "s", "d", "r", "rs", "'s")

    /** Formes qui se correspondent pour le seul contexte des modèles, sans règle. */
    private val CONTEXT_PAIRS: List<Pair<String, String>> = listOf("learnt" to "learned")

    /**
     * Table des graphies des listes [scowl] :
     * - un couple par forme propre au britannique qui a un équivalent propre à l'américain ;
     * - une ligne sans équivalent ([SpellingVariant.british] `null`) par forme américaine sans majuscule restée seule.
     *
     * Les formes sont comparées à casse égale : le nom `Gray` des listes communes ne garde pas `gray` hors de la
     * table. Une forme à majuscule n'est appariée que par les règles en -ise ([PROPER_NAME_RULES]) : `Manilla` n'est
     * pas la graphie britannique de `Manila`.
     *
     * Quand plusieurs formes britanniques répondent à la même américaine, la plus courante (niveau SCOWL le plus
     * bas, puis ordre des caractères) vient en premier : c'est celle que le clavier propose.
     */
    fun variants(scowl: List<ScowlEntry>, rules: List<Pair<String, String>> = RULES): List<SpellingVariant> {
        val levels = levels(scowl)
        val common = levels[ScowlDialect.COMMON].orEmpty()
        val american = levels[ScowlDialect.AMERICAN].orEmpty()
        val british = levels[ScowlDialect.BRITISH].orEmpty()
        val americanOnly = american.keys.filterTo(LinkedHashSet()) { it !in common && it !in british }

        val pairs = HashMap<String, MutableList<String>>()
        for (form in britishOnly(levels)) {
            val usable = if (isProperName(form)) rules.filter { it in PROPER_NAME_RULES } else rules
            val match = candidates(form, usable).firstOrNull { it in americanOnly } ?: continue
            pairs.getOrPut(match) { ArrayList() } += form
        }
        return americanOnly.sorted().flatMap { form ->
            pairs[form]?.map { SpellingVariant(form, it) }
                ?: if (isProperName(form)) emptyList() else listOf(SpellingVariant(form, null))
        }
    }

    /**
     * Couples `britannique → forme commune` qui ne servent qu'à interroger les modèles de mot suivant
     * (`programme` → `program`) : la forme commune reste valable et proposée en variante britannique.
     */
    fun contextPairs(scowl: List<ScowlEntry>): List<Pair<String, String>> {
        val levels = levels(scowl)
        val common = levels[ScowlDialect.COMMON].orEmpty()
        val paired = variants(scowl).mapNotNull { it.british }.toSet()
        val byRule = britishOnly(levels)
            .filter { !isProperName(it) && it !in paired }
            .mapNotNull { form -> candidates(form, RULES).firstOrNull { it in common }?.let { form to it } }
        val british = levels[ScowlDialect.BRITISH].orEmpty()
        val listed = CONTEXT_PAIRS.filter { (from, to) -> (from in british || from in common) && (to in common || to in levels[ScowlDialect.AMERICAN].orEmpty()) }
        return (listed + byRule).distinctBy { it.first }.sortedBy { it.first }
    }

    /**
     * Formes à majuscule propres aux listes américaines sans équivalent britannique (`Greenville`, `Manila`) :
     * elles restent dans le lexique britannique.
     */
    fun americanNames(scowl: List<ScowlEntry>, variants: List<SpellingVariant>): List<ScowlEntry> {
        val paired = variants.filter { it.british != null }.mapTo(HashSet()) { it.american }
        return scowl.filter { it.dialect == ScowlDialect.AMERICAN && isProperName(it.form) && it.form !in paired }
    }

    /**
     * Noms connus (`Matt`, `Tyre`, `Louvre`) dont les lettres sont aussi une graphie de la table : écrits avec une
     * majuscule, ils ne sont traduits dans aucun sens. Les dérivés appariés (`Americanise`) n'en sont pas.
     */
    fun knownNames(scowl: List<ScowlEntry>, variants: List<SpellingVariant>, contextPairs: List<Pair<String, String>>): List<String> {
        val keys = HashSet<String>()
        val paired = HashSet<String>()
        for (variant in variants) {
            keys += variant.american.lowercase(Locale.ROOT)
            paired += variant.american
            variant.british?.let {
                keys += it.lowercase(Locale.ROOT)
                paired += it
            }
        }
        contextPairs.forEach { keys += it.first.lowercase(Locale.ROOT) }
        return scowl.asSequence()
            // Toutes catégories : SCOWL range `Matt` parmi les abréviations.
            .filter { it.form.first().isUpperCase() && it.form.drop(1).any(Char::isLowerCase) }
            .map { it.form }
            .filter { it !in paired && it.lowercase(Locale.ROOT) in keys }
            .distinct().sorted().toList()
    }

    /**
     * Graphies admises en variante britannique sans être proposées, avec la forme proposée à leur place s'il y en a une :
     * - les formes en -ize (listes `british_z`) et les variantes britanniques courantes (`british_variant_1` :
     *   `judgment`, `advisor`) ;
     * - les formes américaines sans équivalent, qu'il ne faut pas changer en un autre mot ;
     * - les formes américaines appariées (`armor`, `airplane`, `gray`) : bien tapées, elles restent telles quelles
     *   au lieu d'être changées en un autre mot ; la forme britannique est celle que le clavier propose.
     */
    fun accepted(scowl: List<ScowlEntry>, variants: List<SpellingVariant>): List<AcceptedSpelling> {
        val proposed = HashMap<String, String>()
        for (entry in scowl) {
            if (entry.dialect == ScowlDialect.COMMON || entry.dialect == ScowlDialect.BRITISH) {
                proposed.putIfAbsent(entry.form, entry.form)
            }
        }
        val names = americanNames(scowl, variants).mapTo(HashSet()) { it.form }
        val pairs = HashMap<String, String>()
        for (variant in variants) variant.british?.let { pairs.putIfAbsent(variant.american, it) }

        val result = LinkedHashMap<String, String?>()
        fun admit(form: String, preferred: String?) {
            if (form !in proposed && form !in names && result[form] == null) result[form] = preferred
        }
        for (entry in scowl) {
            when (entry.dialect) {
                ScowlDialect.BRITISH_Z -> admit(entry.form, iseForm(entry.form, proposed.keys) ?: pairs[entry.form])
                ScowlDialect.BRITISH_VARIANT -> admit(entry.form, pairs[entry.form])
                else -> Unit
            }
        }
        for (variant in variants) admit(variant.american, pairs[variant.american])
        return result.map { AcceptedSpelling(it.key, it.value) }.sortedBy { it.form }
    }

    /** Forme en -ise de [form] parmi [proposed] : tous les `z` remplacés par `s`, sinon un seul. */
    private fun iseForm(form: String, proposed: Set<String>): String? {
        if ('z' !in form) return null
        val single = form.indices.filter { form[it] == 'z' }.map { form.substring(0, it) + "s" + form.substring(it + 1) }
        return (listOf(form.replace('z', 's')) + single).firstOrNull { it in proposed }
    }

    private fun isProperName(form: String): Boolean = form.any { it.isUpperCase() }

    private fun levels(scowl: List<ScowlEntry>): Map<ScowlDialect, Map<String, Int>> =
        scowl.groupBy { it.dialect }.mapValues { (_, entries) ->
            entries.groupBy({ it.form }, { it.level }).mapValues { it.value.min() }
        }

    /** Formes propres au britannique, de la plus courante à la plus rare. */
    private fun britishOnly(levels: Map<ScowlDialect, Map<String, Int>>): List<String> {
        val british = levels[ScowlDialect.BRITISH].orEmpty()
        val common = levels[ScowlDialect.COMMON].orEmpty()
        val american = levels[ScowlDialect.AMERICAN].orEmpty()
        return british.keys.filter { it !in common && it !in american && it !in EXCLUDED_BRITISH }
            .sortedWith(compareBy<String> { british.getValue(it) }.thenBy { it })
    }

    /** Graphies américaines possibles de [british]. */
    private fun candidates(british: String, rules: List<Pair<String, String>>): Sequence<String> = rules.asSequence().flatMap { (from, to) ->
        val positions = generateSequence(british.indexOf(from)) { british.indexOf(from, it + 1) }
            .takeWhile { it >= 0 }
            // Une finale en `ae` est un pluriel latin (`pennae`), pas la graphie britannique d'un mot en `e`.
            .filterNot { from == "ae" && british.substring(it + from.length) in setOf("", "'s") }
            .filterNot { from == "oe" && british.substring(it + from.length) in O_INFLECTIONS }
            .toList()
        val single = positions.map { british.substring(0, it) + to + british.substring(it + from.length) }
        // Le remplacement partout ne vaut que si aucune occurrence n'a été écartée.
        if (positions.size > 1) single + british.replace(from, to) else single
    }.filter { it != british }
}
