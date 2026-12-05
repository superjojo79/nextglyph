package nextglyph.tools.wordlists

/**
 * Règles d'affixes d'un fichier Hunspell (`.aff`), limitées à ce que lit [HunspellExpander] : drapeaux
 * d'un caractère (`FLAG UTF-8` ou drapeaux ASCII par défaut), `PFX` et `SFX` avec condition, retrait
 * et ajout. Les autres directives (`SET`, `TRY`, `MAP`, `REP`...) sont ignorées.
 */
class HunspellAffixes private constructor(
    val prefixes: Map<Char, AffixGroup>,
    val suffixes: Map<Char, AffixGroup>,
) {

    /** Un drapeau d'affixe : ses règles et s'il se combine avec ceux de l'autre sorte (`Y`). */
    class AffixGroup(val flag: Char, val crossProduct: Boolean, val rules: List<AffixRule>)

    /**
     * Une règle : [strip] est retiré (côté mot), [add] ajouté, si le mot satisfait [condition].
     * [add] peut porter des drapeaux supplémentaires (`/ABC`) : ils sont lus mais ignorés.
     */
    class AffixRule(val prefix: Boolean, val strip: String, val add: String, condition: String) {
        private val pattern: Regex = Regex(if (prefix) "^(?:$condition)" else "(?:$condition)$")

        fun matches(word: String): Boolean =
            pattern.containsMatchIn(word) && (if (prefix) word.startsWith(strip) else word.endsWith(strip))

        fun apply(word: String): String =
            if (prefix) add + word.removePrefix(strip) else word.removeSuffix(strip) + add
    }

    companion object {

        /** Lit le texte d'un `.aff`. @throws WordListException si une règle est mal formée. */
        fun parse(lines: Sequence<String>): HunspellAffixes {
            val prefixes = LinkedHashMap<Char, AffixGroup>()
            val suffixes = LinkedHashMap<Char, AffixGroup>()
            val pending = HashMap<String, Pair<Boolean, MutableList<AffixRule>>>()
            for ((index, raw) in lines.withIndex()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val parts = line.split(WHITESPACE)
                val kind = parts[0]
                if (kind != "PFX" && kind != "SFX") continue
                val prefix = kind == "PFX"
                if (parts.size < 4 || parts[1].length != 1) throw WordListException("Fichier d'affixes ligne ${index + 1} : « $line » n'est pas une règle d'un seul caractère")
                val flag = parts[1][0]
                val key = kind + flag
                val target = if (prefix) prefixes else suffixes
                if (parts.size == 4 && (parts[2] == "Y" || parts[2] == "N") && parts[3].all { it.isDigit() }) {
                    if (target.containsKey(flag)) throw WordListException("Fichier d'affixes ligne ${index + 1} : drapeau $kind $flag défini deux fois")
                    val rules = ArrayList<AffixRule>()
                    pending[key] = (parts[2] == "Y") to rules
                    target[flag] = AffixGroup(flag, parts[2] == "Y", rules)
                } else {
                    val group = pending[key] ?: throw WordListException("Fichier d'affixes ligne ${index + 1} : règle $kind $flag sans en-tête")
                    if (parts.size < 5) throw WordListException("Fichier d'affixes ligne ${index + 1} : règle incomplète « $line »")
                    val strip = if (parts[2] == "0") "" else parts[2]
                    val add = parts[3].substringBefore('/').let { if (it == "0") "" else it }
                    val condition = parts[4]
                    group.second += try {
                        AffixRule(prefix, strip, add, condition)
                    } catch (e: IllegalArgumentException) {
                        throw WordListException("Fichier d'affixes ligne ${index + 1} : condition « $condition » invalide", e)
                    }
                }
            }
            return HunspellAffixes(prefixes, suffixes)
        }

        private val WHITESPACE = Regex("\\s+")
    }
}

/** Développe des entrées de dictionnaire Hunspell (`mot/DRAPEAUX`) en toutes leurs formes fléchies. */
object HunspellExpander {

    /** Entrée vide, ou ligne de commentaire. */
    private fun isBlank(line: String) = line.isBlank() || line.startsWith("#")

    /**
     * Formes d'une ligne `mot/DRAPEAUX` : le mot lui-même, chaque forme suffixée, préfixée, et les
     * combinaisons préfixe + suffixe quand les deux groupes se combinent (`Y`). L'ordre est stable et
     * sans doublon. Un drapeau inconnu est ignoré et compté dans [unknownFlags].
     */
    fun expand(entry: String, affixes: HunspellAffixes, unknownFlags: MutableMap<Char, Int>? = null): List<String> {
        val slash = entry.indexOf('/')
        val word = (if (slash < 0) entry else entry.substring(0, slash)).trim()
        if (word.isEmpty()) return emptyList()
        val flags = if (slash < 0) "" else entry.substring(slash + 1).substringBefore(' ').substringBefore('\t')
        val result = LinkedHashSet<String>()
        result += word
        val suffixGroups = ArrayList<HunspellAffixes.AffixGroup>()
        val prefixGroups = ArrayList<HunspellAffixes.AffixGroup>()
        for (flag in flags) {
            val sfx = affixes.suffixes[flag]
            val pfx = affixes.prefixes[flag]
            if (sfx != null) suffixGroups += sfx
            if (pfx != null) prefixGroups += pfx
            if (sfx == null && pfx == null) unknownFlags?.merge(flag, 1, Int::plus)
        }
        val suffixed = ArrayList<String>()
        for (group in suffixGroups) {
            for (rule in group.rules) {
                if (rule.matches(word)) {
                    val form = rule.apply(word)
                    result += form
                    if (group.crossProduct) suffixed += form
                }
            }
        }
        for (group in prefixGroups) {
            for (rule in group.rules) {
                if (!rule.matches(word)) continue
                result += rule.apply(word)
                if (group.crossProduct) {
                    for (form in suffixed) result += rule.add + form.removePrefix(rule.strip)
                }
            }
        }
        return result.toList()
    }

    /** Toutes les formes des [entries] (lignes de commentaire et vides ignorées), dans l'ordre d'apparition, sans doublon. */
    fun expandAll(entries: Sequence<String>, affixes: HunspellAffixes, unknownFlags: MutableMap<Char, Int>? = null): Set<String> {
        val forms = LinkedHashSet<String>()
        for (entry in entries) {
            if (isBlank(entry)) continue
            forms += expand(entry, affixes, unknownFlags)
        }
        return forms
    }
}
