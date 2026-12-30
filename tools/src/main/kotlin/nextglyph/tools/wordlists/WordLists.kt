package nextglyph.tools.wordlists

import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToLong

/** Résultat de construction : entrées, exclusions par motif, et compteurs descriptifs. */
data class WordListResult(
    val entries: List<WordEntry>,
    val exclusions: Map<String, Int>,
    val counters: Map<String, Int>,
)

/** Plus grande fréquence écrite : tient dans un `Int` côté moteur. */
const val MAX_FREQUENCY: Long = Int.MAX_VALUE.toLong()

/** Accumule les exclusions par motif, dans l'ordre d'apparition. */
internal class ExclusionLog {
    private val counts = LinkedHashMap<String, Int>()
    fun add(label: String) {
        counts.merge(label, 1, Int::plus)
    }
    fun asMap(): Map<String, Int> = counts
}

/**
 * Applique [WordFilter] à des (forme, fréquence) ; les fréquences sont ramenées dans [1, MAX_FREQUENCY].
 */
internal fun filterEntries(
    candidates: List<Pair<String, Long>>,
    log: ExclusionLog,
    extraCheck: (String) -> String? = { null },
): List<WordEntry> {
    val entries = ArrayList<WordEntry>(candidates.size)
    for ((display, frequency) in candidates) {
        val verdict = WordFilter.check(display)
        if (verdict is WordFilter.Verdict.Rejected) {
            log.add(verdict.reason.label)
            continue
        }
        val extra = extraCheck(display)
        if (extra != null) {
            log.add(extra)
            continue
        }
        entries += WordEntry(display, frequency.coerceIn(1L, MAX_FREQUENCY))
    }
    return entries
}

/** Tri de sortie : fréquence décroissante, puis forme (ordre des unités de code UTF-16). */
fun sortedForOutput(entries: List<WordEntry>): List<WordEntry> =
    entries.sortedWith(compareByDescending<WordEntry> { it.frequency }.thenBy { it.display })

object FrenchWordList {

    /** Fréquence par million -> entier : ×100, arrondi, minimum 1 (soit 0,01 par million). */
    const val SCALE: Double = 100.0

    /** Fréquence d'un mot absent de Lexique 4.10 (ou de fréquence nulle). */
    const val FLOOR: Long = 1L

    const val EXCLUSION_DUPLICATE = "forme en double fusionnée"

    fun scaled(perMillion: Double): Long =
        if (perMillion.isNaN() || perMillion <= 0.0) FLOOR else (perMillion * SCALE).roundToLong().coerceIn(FLOOR, MAX_FREQUENCY)

    /** Listes françaises séparées par licence : une par source (`docs/DATA.md`). */
    data class Split(val lexique: WordListResult, val dicollecte: WordListResult)

    /**
     * Listes séparées par source, aucune ne contenant de données de l'autre :
     * - `lexique` : orthographes de Lexique 4.10 (en minuscules, Lexique ne distingue pas la casse)
     *   et leur fréquence [scaled] (CC BY-SA 4.0) ;
     * - `dicollecte` : formes de Dicollecte, casse comprise, à la fréquence [FLOOR] (MPL-2.0).
     *
     * Fusionnées par le moteur (`LexiconSet`, Lexique déclaré sans casse), elles redonnent la liste
     * de [build], à ceci près qu'une forme présente dans les deux sources compte le plancher en plus.
     */
    fun split(dicollecte: Collection<String>, lexique: Map<String, Double>): Split {
        val lexiqueLog = ExclusionLog()
        val lexiqueEntries = filterEntries(lexique.map { (form, perMillion) -> form to scaled(perMillion) }, lexiqueLog)
        val dicoLog = ExclusionLog()
        val dicoForms = LinkedHashSet<String>()
        for (form in dicollecte) {
            if (!dicoForms.add(canonicalApostrophes(form))) dicoLog.add(EXCLUSION_DUPLICATE)
        }
        val dicoEntries = filterEntries(dicoForms.map { it to FLOOR }, dicoLog)
        return Split(
            WordListResult(lexiqueEntries, lexiqueLog.asMap(), mapOf("formes Lexique" to lexique.size)),
            WordListResult(dicoEntries, dicoLog.asMap(), mapOf("formes Dicollecte" to dicoForms.size)),
        )
    }

    /**
     * Vocabulaire = formes de Dicollecte + formes de Lexique absentes de Dicollecte (à la casse près).
     * Fréquence = Lexique si la forme y est, sinon [FLOOR]. Pour un groupe de variantes de casse
     * (`paris`, `Paris`), la forme tout en minuscules porte la fréquence de Lexique (qui ne
     * distingue pas la casse) ; s'il n'y a pas de variante minuscule, toutes la portent.
     */
    fun build(dicollecte: Collection<String>, lexique: Map<String, Double>): WordListResult {
        val log = ExclusionLog()
        val dicoForms = LinkedHashSet<String>()
        for (form in dicollecte) {
            if (!dicoForms.add(canonicalApostrophes(form))) log.add(EXCLUSION_DUPLICATE)
        }
        val dicoLower = dicoForms.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        val lexiqueOnly = lexique.keys.filter { it !in dicoLower }
        val groups = (dicoForms + lexiqueOnly).groupBy { it.lowercase(Locale.ROOT) }

        var floored = 0
        val candidates = ArrayList<Pair<String, Long>>()
        for ((lower, forms) in groups) {
            val perMillion = lexique[lower]
            val owner = if (lower in forms) lower else null
            for (form in forms) {
                val fromLexique = perMillion != null && (owner == null || form == owner)
                if (!fromLexique) floored++
                candidates += form to (if (perMillion != null && fromLexique) scaled(perMillion) else FLOOR)
            }
        }
        val entries = filterEntries(candidates, log)
        return WordListResult(
            entries,
            log.asMap(),
            mapOf(
                "formes Dicollecte" to dicoForms.size,
                "formes Lexique seul" to lexiqueOnly.size,
                "formes à fréquence plancher" to floored,
            ),
        )
    }
}

/** Comptages de mots d'un corpus, séparant le premier mot de phrase (majuscule d'initiale). */
class TokenCounter {
    private val inside = HashMap<String, Long>()
    private val initial = HashMap<String, Long>()
    var totalTokens: Long = 0
        private set

    fun addSentence(tokens: List<String>) {
        tokens.forEachIndexed { index, token ->
            totalTokens++
            val map = if (index == 0) initial else inside
            map.merge(token, 1L, Long::plus)
        }
    }

    fun occurrences(form: String): Long = (inside[form] ?: 0L) + (initial[form] ?: 0L)

    fun initialOccurrences(form: String): Long = initial[form] ?: 0L
}

object EnglishWordList {

    /** Niveau SCOWL maximal retenu : 70 = vocabulaire courant (au-delà : sources à attribution spéciale). */
    const val MAX_LEVEL: Int = 70

    const val EXCLUSION_DUPLICATE = "forme en double fusionnée"
    const val EXCLUSION_POSSESSIVE = "possessif 's jamais vu dans le corpus"

    /**
     * A priori de niveau : 1000 au niveau 10, divisé par deux tous les 10 niveaux, minimum 1
     * (10 -> 1000, 20 -> 500, 35 -> 176, 50 -> 62, 60 -> 31, 70 -> 15, 95 -> 2).
     */
    fun prior(level: Int): Long = (1000.0 * 0.5.pow((level - 10) / 10.0)).toLong().coerceAtLeast(1L)

    /**
     * Niveau à partir duquel les occurrences du corpus sont plafonnées (biais de Tatoeba) : en dessous (10 à 25), le mot est
     * courant dans toute langue écrite et Tatoeba est cru ; au-dessus, un mot très fréquent dans Tatoeba mais rare
     * ailleurs (`Tom`, `Mary`, niveau 50 : 414 561 et 141 969 occurrences) est un biais du corpus, pas de l'anglais.
     */
    const val CAP_FROM_LEVEL: Int = 30

    /** Plafond des occurrences pour un mot de niveau ≥ [CAP_FROM_LEVEL] : cette fois son a priori de niveau. */
    const val MAX_OCCURRENCES_PER_PRIOR: Long = 100L

    /** Occurrences retenues pour une forme de niveau [level] : plafonnées à [MAX_OCCURRENCES_PER_PRIOR] × a priori dès [CAP_FROM_LEVEL]. */
    fun cappedOccurrences(count: Long, level: Int): Long =
        if (level >= CAP_FROM_LEVEL) minOf(count, MAX_OCCURRENCES_PER_PRIOR * prior(level)) else count

    /**
     * Fréquence = occurrences dans la partie entraînement (plafonnées, voir [cappedOccurrences]) + a priori du niveau (le plus courant
     * des niveaux de la forme). Un mot sans occurrence reçoit donc exactement le plancher de son niveau.
     *
     * Un premier mot de phrase capitalisé (`The`, `Tom`) est compté pour la forme d'affichage
     * correspondante : `the` si le lexique n'a pas `The`, sinon `The`.
     * Un possessif en `'s` (hors contractions) jamais vu dans le corpus est exclu.
     *
     * Les listes britanniques sont ignorées : l'anglais américain est `english-*` + `american-*`.
     */
    fun build(scowl: List<ScowlEntry>, counter: TokenCounter): WordListResult =
        assemble(scowl.filter { it.dialect == ScowlDialect.COMMON || it.dialect == ScowlDialect.AMERICAN }, counter, emptyMap())

    /**
     * Anglais britannique (`en-GB`, issue #81) : `english-*` + `british-*`, sans les formes propres à `american-*`.
     *
     * Tatoeba mêle les deux orthographes et l'américaine y domine : une forme propre au britannique reçoit en plus
     * les occurrences de la forme propre à l'américain qui lui correspond (`favourite` ← `favorite`, voir
     * [BritishVariant]), avant le plafond de niveau et l'a priori, qui restent les siens.
     */
    fun buildBritish(
        scowl: List<ScowlEntry>,
        counter: TokenCounter,
        rules: List<Pair<String, String>> = BritishVariant.RULES,
    ): BritishWordList {
        val variants = BritishVariant.variants(scowl, rules)
        val borrowed = variants.filter { it.british != null }.groupBy({ it.british.orEmpty() }, { it.american })
        val entries = scowl.filter { it.dialect == ScowlDialect.COMMON || it.dialect == ScowlDialect.BRITISH } +
            BritishVariant.americanNames(scowl, variants)
        val contextPairs = BritishVariant.contextPairs(scowl)
        return BritishWordList(
            assemble(entries, counter, borrowed),
            variants,
            BritishVariant.accepted(scowl, variants),
            contextPairs,
            BritishVariant.knownNames(scowl, variants, contextPairs),
        )
    }

    private fun assemble(scowl: List<ScowlEntry>, counter: TokenCounter, borrowed: Map<String, List<String>>): WordListResult {
        val log = ExclusionLog()
        val levels = LinkedHashMap<String, Int>()
        val contractions = HashSet<String>()
        for (entry in scowl) {
            val previous = levels[entry.form]
            if (previous != null) log.add(EXCLUSION_DUPLICATE)
            levels[entry.form] = if (previous == null) entry.level else minOf(previous, entry.level)
            if (entry.category == ScowlCategory.CONTRACTION) contractions += entry.form
        }
        fun occurrences(form: String): Long {
            val capitalized = form.replaceFirstChar { it.uppercase(Locale.ROOT) }
            val initialOfCapitalized =
                if (capitalized != form && capitalized !in levels) counter.initialOccurrences(capitalized) else 0L
            return counter.occurrences(form) + initialOfCapitalized
        }
        val counts = levels.keys.associateWith { form ->
            occurrences(form) + borrowed[form].orEmpty().sumOf(::occurrences)
        }
        val candidates = levels.map { (form, level) -> form to cappedOccurrences(counts.getValue(form), level) + prior(level) }
        val capped = levels.count { (form, level) -> cappedOccurrences(counts.getValue(form), level) < counts.getValue(form) }
        val entries = filterEntries(candidates, log) { form ->
            val possessive = form.endsWith("'s") && form !in contractions
            if (possessive && counts.getValue(form) == 0L) EXCLUSION_POSSESSIVE else null
        }
        val unseen = entries.count { counts.getValue(it.display) == 0L }
        return WordListResult(
            entries,
            log.asMap(),
            mapOf(
                "formes SCOWL" to levels.size,
                "formes sans occurrence (plancher de niveau)" to unseen,
                "formes aux occurrences plafonnées (biais du corpus)" to capped,
            ),
        )
    }
}

/**
 * Listes des langues à paquet téléchargeable (espagnol, néerlandais) : le vocabulaire vient d'une liste libre
 * de formes (RLA-ES développé par [HunspellExpander], OpenTaal), les fréquences du seul corpus Tatoeba.
 */
object CorpusWordList {

    const val EXCLUSION_DUPLICATE = "forme en double fusionnée"

    /** Fréquence d'une forme jamais vue dans le corpus d'entraînement. */
    const val FLOOR: Long = 1L

    /**
     * Fréquence = occurrences dans la partie entraînement + [FLOOR]. Un premier mot de phrase capitalisé
     * (`El`, `Het`) est compté pour la forme minuscule si le vocabulaire n'a pas la forme capitalisée
     * (même règle que l'anglais). Aucune pondération de niveau n'existe pour ces langues : un nom propre
     * très présent dans Tatoeba (`Tom`) peut donc dépasser sa vraie fréquence (voir docs/DATA.md).
     */
    fun build(vocabulary: Collection<String>, counter: TokenCounter): WordListResult {
        val log = ExclusionLog()
        val forms = LinkedHashSet<String>()
        for (form in vocabulary) {
            if (!forms.add(canonicalApostrophes(form))) log.add(EXCLUSION_DUPLICATE)
        }
        val counts = forms.associateWith { form ->
            val capitalized = form.replaceFirstChar { it.uppercase(Locale.ROOT) }
            val initialOfCapitalized = if (capitalized != form && capitalized !in forms) counter.initialOccurrences(capitalized) else 0L
            counter.occurrences(form) + initialOfCapitalized
        }
        val entries = filterEntries(forms.map { it to counts.getValue(it) + FLOOR }, log)
        return WordListResult(
            entries,
            log.asMap(),
            mapOf(
                "formes du vocabulaire" to forms.size,
                "formes sans occurrence (plancher)" to entries.count { counts.getValue(it.display) == 0L },
            ),
        )
    }
}
