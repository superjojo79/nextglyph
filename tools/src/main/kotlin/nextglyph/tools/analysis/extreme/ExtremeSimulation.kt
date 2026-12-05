package nextglyph.tools.analysis.extreme

import nextglyph.engine.adapt.DistributionSource
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.Distribution
import nextglyph.engine.predict.LanguageState
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.Prudence
import nextglyph.tools.analysis.CorpusWords
import nextglyph.tools.analysis.EngineAnalysis
import nextglyph.tools.analysis.SpaceOutcome
import nextglyph.tools.analysis.SpaceRule
import nextglyph.tools.wordlists.Tokenizer
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Paramètres de la simulation X1.
 *
 * @property epsilons masses désactivées ε testées (0,1 ; 0,2 ; 0,5 ; 1 %).
 * @property normalEpsilon ε « Normale » (cadrage §3.12), sur lequel porte le verdict ; l'une des [epsilons].
 * @property sigmas écarts types des taps bruités, en fraction de case (0,2 à 0,35).
 * @property samplePercent part des phrases de test monolingues analysées (échantillon déterministe).
 * @property mixedSamplePercent part des phrases du corpus mixte analysées (début du corpus).
 * @property prudence réglage de la validation par espace pour `Predictor.decide`.
 * @property zone décodage des zones de frappe.
 * @property speed coefficients du modèle de vitesse (provisoires).
 * @property cacheSize taille du cache de candidats du moteur, par langue.
 */
data class ExtremeConfig(
    val epsilons: List<Double> = listOf(0.001, 0.002, 0.005, 0.01),
    val normalEpsilon: Double = 0.002,
    val sigmas: List<Double> = listOf(0.20, 0.25, 0.30, 0.35),
    val samplePercent: Int = 5,
    val mixedSamplePercent: Int = 5,
    val prudence: Prudence = Prudence.NORMAL,
    val zone: ZoneConfig = ZoneConfig(),
    val speed: SpeedCoefficients = SpeedCoefficients(),
    val cacheSize: Int = 400_000,
    val seed: Long = 20261204L,
) {
    init {
        require(epsilons.isNotEmpty() && epsilons.all { it >= 0.0 && it < 1.0 }) { "Les ε doivent être non vides et dans [0 ; 1[ : $epsilons." }
        require(normalEpsilon in epsilons) { "L'ε Normale ($normalEpsilon) doit faire partie des ε testés ($epsilons)." }
        require(sigmas.isNotEmpty() && sigmas.all { it >= 0.0 && it.isFinite() }) { "Les écarts types doivent être non vides et positifs ou nuls : $sigmas." }
        require(samplePercent in 1..100 && mixedSamplePercent in 1..100) { "Les échantillons doivent être compris entre 1 et 100 %." }
    }

    /** Index de [normalEpsilon] dans [epsilons]. */
    val normalIndex: Int get() = epsilons.indexOf(normalEpsilon)
}

/** Occurrences et types distincts de mots, par nature de mot. */
class KindCounters {
    private val occurrences = LongArray(WordKind.entries.size)
    private val types = WordKind.entries.map { HashSet<String>() }

    fun add(kind: WordKind, type: String) {
        occurrences[kind.ordinal]++
        types[kind.ordinal].add(type)
    }

    fun occurrences(kind: WordKind): Long = occurrences[kind.ordinal]

    fun types(kind: WordKind): Int = types[kind.ordinal].size

    val totalOccurrences: Long get() = occurrences.sum()

    /** Types distincts, toutes natures confondues (un type peut avoir plusieurs natures : il n'est compté qu'une fois). */
    val totalTypes: Int get() = types.flatMapTo(HashSet()) { it }.size
}

/** Taps bruités d'un ε et d'un σ : lettres voulues actives tapées, et lettres décodées fausses selon la disposition. */
class NoiseCounters {
    var taps = 0L; private set
    var wrongExtreme = 0L; private set
    var wrongCompact = 0L; private set
    var wrongCalm = 0L; private set

    fun add(extremeWrong: Boolean, compactWrong: Boolean, calmWrong: Boolean) {
        taps++
        if (extremeWrong) wrongExtreme++
        if (compactWrong) wrongCompact++
        if (calmWrong) wrongCalm++
    }
}

/** Histogrammes par position dans le mot (1 … [POSITIONS], la dernière regroupant les suivantes), plus « toutes » et « dès la 2e ». */
class PositionedHistogram(binWidth: Double, bins: Int) {
    private val all = Array(POSITIONS + 2) { Histogram(binWidth, bins) }

    fun add(position: Int, value: Double) {
        all[minOf(position, POSITIONS - 1)].add(value)
        all[ALL].add(value)
        if (position >= 1) all[FROM_SECOND].add(value)
    }

    /** Position [index] (0 = première), ou [ALL] / [FROM_SECOND]. */
    operator fun get(index: Int): Histogram = all[index]

    companion object {
        const val POSITIONS: Int = 8
        const val ALL: Int = POSITIONS
        const val FROM_SECOND: Int = POSITIONS + 1
    }
}

/** Moyennes par position, comme [PositionedHistogram]. */
class PositionedMean {
    private val all = Array(PositionedHistogram.POSITIONS + 2) { Mean() }

    fun add(position: Int, value: Double) {
        all[minOf(position, PositionedHistogram.POSITIONS - 1)].add(value)
        all[PositionedHistogram.ALL].add(value)
        if (position >= 1) all[PositionedHistogram.FROM_SECOND].add(value)
    }

    operator fun get(index: Int): Mean = all[index]
}

/** Résultats d'un scénario (langue ou mélange) de la simulation X1. */
class ScenarioStats(val name: String, val epsilons: List<Double>, val sigmas: List<Double>) {
    private val e = epsilons.size

    var sentences = 0L
    /** Mots du corpus : mots indexables, mots hors alphabet, segments à chiffre ou symbole. */
    var words = 0L
    /** Mots indexables, tapés sur la grille (les autres n'entrent pas dans le modèle de vitesse). */
    var typedWords = 0L
    var letters = 0L
    var typedLetters = 0L
    var stoppedEarly = 0L

    val types = HashSet<String>()
    val outOfDictionary = KindCounters()
    val blocked = Array(e) { KindCounters() }
    val blockedBeforeStop = Array(e) { KindCounters() }
    val wordsWithEscape = LongArray(e)
    val outOfDictionaryWithEscape = LongArray(e)

    val active = Array(e) { PositionedHistogram(1.0, ExtremeGrid.SIZE + 1) }
    val zoneArea = Array(e) { PositionedHistogram(0.1, ExtremeGrid.SIZE * 10 + 1) }
    val zoneWidth = Array(e) { PositionedMean() }
    val idExtreme = Array(e) { PositionedMean() }
    val idCompact = Array(e) { PositionedMean() }
    val idCalm = Array(e) { PositionedMean() }

    val extreme = Array(e) { TimeTotals() }
    val compact = TimeTotals()
    val calm = TimeTotals()

    val noise = Array(e) { Array(sigmas.size) { NoiseCounters() } }
}

/**
 * Simulation X1 d'un scénario : chaque mot du corpus est « tapé » avec la grille alphabétique (zones de frappe,
 * ensemble actif, `✦` pour les lettres bloquées) et avec les deux références du mode normal (AZERTY ou QWERTY au
 * repos, Calme renforcé). Tout est déterministe pour une graine donnée.
 *
 * @property stateful vrai si le score de langue évolue avec les mots (corpus mixte) ; sinon les résultats par
 *   préfixe et par mot sont mis en cache.
 */
class ExtremeScenario(
    name: String,
    private val predictor: Predictor,
    kind: LayoutKind,
    private val stateful: Boolean,
    private val config: ExtremeConfig,
    infoCacheSize: Int = INFO_CACHE_SIZE,
) {
    val stats = ScenarioStats(name, config.epsilons, config.sigmas)

    private val settings = PredictionSettings(prudence = config.prudence)
    private val zones = ZoneDecoder(config.zone)
    private val compact = CompactBaseline(kind)
    private val calm = CalmBaseline(kind)
    private val random = Random(config.seed)
    private val epsilons = config.epsilons.toDoubleArray()
    private val infoCache = LruCache<String, PrefixInfo>(infoCacheSize)
    private val stopCache = HashMap<String, Int>()

    /** Ensemble actif, poids relatifs et zones d'un préfixe. */
    private class PrefixInfo(val known: Boolean, val relative: DoubleArray, val masks: IntArray) {
        private val areas = arrayOfNulls<DoubleArray>(masks.size)

        fun areas(e: Int, zones: ZoneDecoder): DoubleArray = areas[e] ?: zones.areas(masks[e], relative).also { areas[e] = it }
    }

    private class LruCache<K, V>(private val capacity: Int) : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = size > capacity
    }

    /**
     * Joue une phrase ; rend le score de langue à utiliser pour la suivante (inchangé si le scénario est sans état).
     */
    fun sentence(text: String, tokenizer: Tokenizer, start: LanguageState): LanguageState {
        var state = start
        stats.sentences++
        for (chunk in WordClassifier.digitOrSymbolChunks(text)) {
            stats.words++
            stats.types.add(chunk.lowercase())
            stats.outOfDictionary.add(WordKind.DIGIT_OR_SYMBOL, chunk.lowercase())
        }
        val tokens = tokenizer.tokens(text)
        for ((index, token) in tokens.withIndex()) {
            val kind = WordClassifier.classify(token, WordClassifier.isMidSentence(tokens, index))
            val key = CorpusWords.keyOf(token)
            if (key == null) {
                stats.words++
                stats.types.add(token.lowercase())
                stats.outOfDictionary.add(kind, token.lowercase())
                continue
            }
            word(key, kind, state)
            if (stateful) state = predictor.observe(state, key)
        }
        return if (stateful) state.endSentence() else state
    }

    private fun stateKey(state: LanguageState): String =
        if (stateful) state.weights.joinToString(",") { (it * 100).roundToInt().toString() } else ""

    private fun info(prefix: String, state: LanguageState): PrefixInfo =
        infoCache.getOrPut(prefix + '|' + stateKey(state)) { buildInfo(prefix, predictor.distribution(prefix, state)) }

    private fun buildInfo(prefix: String, distribution: Distribution): PrefixInfo {
        if (distribution.isUnknownPrefix) return PrefixInfo(false, DoubleArray(ExtremeGrid.SIZE) { 1.0 }, IntArray(epsilons.size) { ExtremeGrid.FULL_MASK })
        val probabilities = DoubleArray(ExtremeGrid.SIZE) { distribution.probability(ExtremeGrid.CHARS[it]) }
        val relative = ActiveSet.relativeWeights(probabilities)
        // Position 1 : aucune lettre n'est désactivée (cadrage §3.3).
        val masks = if (prefix.isEmpty()) IntArray(epsilons.size) { ExtremeGrid.FULL_MASK } else ActiveSet.masks(probabilities, epsilons)
        return PrefixInfo(true, relative, masks)
    }

    /**
     * Nombre de caractères réellement tapés : l'utilisateur s'arrête dès que la barre d'espace propose le bon mot
     * (`SpaceRule.attentive`, avec la décision du `Predictor` réel), sinon il tape le mot en entier.
     */
    private fun typedLength(key: String, state: LanguageState): Int {
        if (!stateful) stopCache[key]?.let { return it }
        var length = key.length
        for (k in 1 until key.length) {
            val prefix = key.substring(0, k)
            val decision = EngineAnalysis.decision(predictor.decide(prefix, prefix, state, settings))
            val outcome = SpaceRule.outcome(decision, prefix, key, EngineAnalysis.ENGINE_THRESHOLDS)
            if (outcome == SpaceOutcome.AUTO_COMPLETION || outcome == SpaceOutcome.AUTO_CORRECTION) {
                length = k
                break
            }
        }
        if (!stateful) stopCache[key] = length
        return length
    }

    private fun word(key: String, kind: WordKind, state: LanguageState) {
        stats.words++
        stats.typedWords++
        stats.types.add(key)
        val full = predictor.distribution(key, state)
        val inDictionary = !full.isUnknownPrefix && full.endProbability > 0.0
        val typed = typedLength(key, state)
        stats.letters += key.length
        stats.typedLetters += typed
        if (typed < key.length) stats.stoppedEarly++
        if (!inDictionary) stats.outOfDictionary.add(kind, key)

        val count = epsilons.size
        val blockedAt = IntArray(count) { -1 }
        val free = BooleanArray(count)
        val previous = Array(count) { SPACE }
        var previousCompact = compact.space
        var previousCalm = compact.space
        val source = DistributionSource { predictor.distribution(it, state) }

        for (i in key.indices) {
            val c = key[i]
            val grid = ExtremeGrid.indexOf(c)
            if (grid < 0) continue
            val isTyped = i < typed
            val prefix = key.substring(0, i)
            val info = info(prefix, state)

            // Références du mode normal : indépendantes de ε.
            var compactTarget: Target? = null
            var calmId = 0.0
            var compactId = 0.0
            if (isTyped) {
                calm.prepare(prefix, predictor.distribution(prefix, state), source)
                compactTarget = compact.target(c)
                val calmTarget = calm.target(c)
                compactId = if (compactTarget == null) CompactBaseline.APOSTROPHE_ID else Fitts.indexOfDifficulty(previousCompact.distanceTo(compactTarget), compactTarget.width)
                calmId = if (calmTarget == null) CompactBaseline.APOSTROPHE_ID else Fitts.indexOfDifficulty(previousCalm.distanceTo(calmTarget), calmTarget.width)
                stats.compact.tap(compactId, Fitts.hick(BASELINE_CHOICES))
                stats.calm.tap(calmId, Fitts.hick(BASELINE_CHOICES))
                if (compactTarget != null) previousCompact = compactTarget
                if (calmTarget != null) previousCalm = calmTarget
            }

            val aiming = ArrayList<Int>(count)
            for (e in 0 until count) {
                if (free[e] || !info.known) {
                    free[e] = true
                    if (isTyped) freeTap(e, grid, previous)
                    continue
                }
                val mask = info.masks[e]
                val n = Integer.bitCount(mask)
                stats.active[e].add(i, n.toDouble())
                if (ExtremeGrid.isActive(mask, grid)) {
                    if (isTyped) {
                        val area = info.areas(e, zones)[grid]
                        val target = cell(grid, sqrt(area * ExtremeGrid.CELL_WIDTH_DP * ExtremeGrid.CELL_HEIGHT_DP))
                        val id = Fitts.indexOfDifficulty(previous[e].distanceTo(target), target.width)
                        stats.extreme[e].tap(id, Fitts.hick(n))
                        previous[e] = target
                        stats.zoneArea[e].add(i, area)
                        stats.zoneWidth[e].add(i, target.width)
                        stats.idExtreme[e].add(i, id)
                        stats.idCompact[e].add(i, compactId)
                        stats.idCalm[e].add(i, calmId)
                        aiming += e
                    }
                } else {
                    blockedAt[e] = i
                    free[e] = true
                    if (isTyped) {
                        escapeTap(e, previous)
                        freeTap(e, grid, previous)
                    }
                }
            }
            if (compactTarget != null && aiming.isNotEmpty()) noise(c, grid, compactTarget, info, aiming)
        }

        // L'espace valide le mot.
        stats.compact.tap(Fitts.indexOfDifficulty(previousCompact.distanceTo(compact.space), compact.space.width), 0.0)
        stats.compact.endWord()
        stats.calm.tap(Fitts.indexOfDifficulty(previousCalm.distanceTo(compact.space), compact.space.width), 0.0)
        stats.calm.endWord()
        for (e in 0 until count) {
            stats.extreme[e].tap(Fitts.indexOfDifficulty(previous[e].distanceTo(SPACE), SPACE.width), 0.0)
            stats.extreme[e].endWord()
            if (inDictionary && blockedAt[e] >= 0) stats.blocked[e].add(kind, key)
            if (blockedAt[e] in 0 until typed) {
                if (inDictionary) stats.blockedBeforeStop[e].add(kind, key)
                stats.wordsWithEscape[e]++
                if (!inDictionary) stats.outOfDictionaryWithEscape[e]++
            }
        }
    }

    /** Frappe d'une lettre sur la grille au repos (après `✦`, ou préfixe inconnu) : 27 cases actives, case entière. */
    private fun freeTap(e: Int, grid: Int, previous: Array<Target>) {
        val target = cell(grid, effectiveWidth(ExtremeGrid.CELL_WIDTH_DP, ExtremeGrid.CELL_HEIGHT_DP))
        stats.extreme[e].tap(Fitts.indexOfDifficulty(previous[e].distanceTo(target), target.width), Fitts.hick(ExtremeGrid.SIZE))
        previous[e] = target
    }

    /** Appui sur `✦` : touche fixe, donc sans recherche visuelle, plus la pénalité de la lettre bloquée. */
    private fun escapeTap(e: Int, previous: Array<Target>) {
        stats.extreme[e].tap(Fitts.indexOfDifficulty(previous[e].distanceTo(ESCAPE), ESCAPE.width), 0.0)
        stats.extreme[e].escape()
        previous[e] = ESCAPE
    }

    /** Taps bruités sur la lettre voulue [c] : même tirage pour les trois dispositions. */
    private fun noise(c: Char, grid: Int, compactTarget: Target, info: PrefixInfo, aiming: List<Int>) {
        if (c !in 'a'..'z') return
        val calmTarget = calm.target(c) ?: return
        for ((s, sigma) in config.sigmas.withIndex()) {
            val dx = gaussian() * sigma
            val dy = gaussian() * sigma
            val compactWrong = compact.letterAt(compactTarget.x + dx * compactTarget.w, compactTarget.y + dy * compactTarget.h) != c
            val calmWrong = calm.decode(calmTarget.x + dx * compactTarget.w, calmTarget.y + dy * compactTarget.h) != c
            for (e in aiming) {
                val owner = zones.owner(ExtremeGrid.centerX(grid) + dx, ExtremeGrid.centerY(grid) + dy, info.masks[e], info.relative)
                stats.noise[e][s].add(owner != grid, compactWrong, calmWrong)
            }
        }
    }

    private fun gaussian(): Double = sqrt(-2.0 * ln(1.0 - random.nextDouble())) * cos(2.0 * Math.PI * random.nextDouble())

    private fun cell(grid: Int, width: Double): Target =
        Target(
            ExtremeGrid.centerX(grid) * ExtremeGrid.CELL_WIDTH_DP,
            ExtremeGrid.centerY(grid) * ExtremeGrid.CELL_HEIGHT_DP,
            width,
            width,
        )

    companion object {
        private const val INFO_CACHE_SIZE = 100_000

        /** Lettres de la disposition compacte, entre lesquelles l'utilisateur cherche. */
        private const val BASELINE_CHOICES = 26

        // Rangée du bas de la grille (cadrage §2.5) : `?123` 1,3 u | ✦ 1,2 u | espace 4,5 u | ↵ 1,3 u | ⌫ 1,7 u, 1 u = 36 dp.
        private const val UNIT_DP = 36.0
        private const val BOTTOM_ROW_Y = (ExtremeGrid.ROWS + 0.5) * ExtremeGrid.CELL_HEIGHT_DP

        /** Touche `✦` (échappatoire). */
        val ESCAPE: Target = bottomKey(1.3, 1.2)

        /** Touche espace de la grille. */
        val SPACE: Target = bottomKey(1.3 + 1.2, 4.5)

        private fun bottomKey(startUnits: Double, widthUnits: Double): Target =
            Target((startUnits + widthUnits / 2) * UNIT_DP, BOTTOM_ROW_Y, widthUnits * UNIT_DP, ExtremeGrid.CELL_HEIGHT_DP)
    }
}
