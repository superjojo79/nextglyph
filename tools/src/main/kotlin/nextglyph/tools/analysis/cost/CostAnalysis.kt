package nextglyph.tools.analysis.cost

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.PredictionConfig
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.predict.WordTaps
import nextglyph.engine.predict.noisy.NoisyConfig
import nextglyph.tools.analysis.GaussianTapModel
import java.util.Locale
import kotlin.math.ceil
import kotlin.random.Random

/**
 * Réglages de la mesure du coût par frappe (issue #104).
 *
 * @property words mots mesurés par langue, chacun tapé une fois tel quel et une fois avec une faute.
 * @property warmupWords mots d'échauffement par langue, distincts des mots mesurés.
 * @property warmupPasses passes d'échauffement (compilation à chaud de la JVM).
 * @property sigma écart-type des frappes simulées, en largeurs de touche.
 * @property seed graine des tirages : deux exécutions rejouent les mêmes frappes.
 */
data class CostConfig(
    val words: Int = 500,
    val warmupWords: Int = 300,
    val warmupPasses: Int = 6,
    val sigma: Double = 0.20,
    val seed: Long = 104,
) {
    init {
        require(words >= 1) { "Au moins un mot à mesurer ($words)." }
        require(warmupWords >= 0) { "Le nombre de mots d'échauffement ne peut pas être négatif ($warmupWords)." }
        require(warmupPasses >= 0) { "Le nombre de passes ne peut pas être négatif ($warmupPasses)." }
        require(sigma >= 0.0 && sigma.isFinite()) { "L'écart-type doit être positif ou nul ($sigma)." }
    }
}

/** Mot du corpus et celui qui le précède dans sa phrase (`null` en tête). */
data class CostWord(val word: String, val previous: String?)

/** Une langue mesurée : [words] tirés de son corpus de test. */
class CostLanguage(val code: String, val words: List<CostWord>)

/** Une frappe rejouée : texte avant le curseur, frappes du mot en cours, et si ce préfixe diffère de l'intention. */
class Keystroke(val language: String, val text: String, val taps: List<TypedTap?>, val faulty: Boolean)

/** Durées (ns) et octets alloués de chaque frappe, dans l'ordre des frappes. */
class CostSamples(val nanos: LongArray, val bytes: LongArray)

/** Statistiques d'un groupe de frappes. */
data class CostStats(val count: Int, val p50Millis: Double, val p95Millis: Double, val p99Millis: Double, val meanMillis: Double, val meanKilobytes: Double) {

    companion object {
        /** Centiles au rang le plus proche : le plus petit échantillon couvrant la part demandée. */
        fun of(nanos: List<Long>, bytes: List<Long>): CostStats {
            require(nanos.isNotEmpty()) { "Aucune frappe à mesurer." }
            require(nanos.size == bytes.size) { "Une allocation par durée est attendue (${bytes.size} pour ${nanos.size})." }
            val sorted = nanos.sorted()
            fun percentile(percent: Int): Double = sorted[ceil(sorted.size * percent / 100.0).toInt() - 1] / NANOS_PER_MILLI
            return CostStats(
                sorted.size, percentile(50), percentile(95), percentile(99),
                sorted.average() / NANOS_PER_MILLI, bytes.average() / BYTES_PER_KILOBYTE,
            )
        }

        private const val NANOS_PER_MILLI = 1_000_000.0
        private const val BYTES_PER_KILOBYTE = 1024.0
    }
}

/**
 * Frappes simulées : chaque mot est tapé tel quel (écarts gaussiens de [sigma], qui font parfois toucher la voisine)
 * puis avec **une** faute tirée parmi voisine visée, lettre sautée, lettre doublée à côté et lettres inversées.
 */
class CostTypist(layout: KeyboardLayout, sigma: Double) {

    private val model = GaussianTapModel(layout, sigma)

    /** Les frappes du mot [word] (lettres `a`–`z`, au moins deux) sans faute voulue. */
    fun type(word: String, random: Random): List<TypedTap> = word.map { tap(it, random, 0.0) }

    /** Les frappes du mot [word] avec une faute. */
    fun typeWithFault(word: String, random: Random): List<TypedTap> {
        require(word.length >= 2) { "Le mot doit avoir au moins deux lettres ($word)." }
        val at = 1 + random.nextInt(word.length - 1)
        val kind = random.nextInt(FAULTS)
        val side = if (random.nextBoolean()) 1.0 else -1.0
        val taps = ArrayList<TypedTap>(word.length + 1)
        for ((i, c) in word.withIndex()) {
            when {
                i == at && kind == SUBSTITUTION -> taps += tap(c, random, side)
                i == at && kind == OMISSION -> Unit
                i == at && kind == INSERTION -> {
                    taps += tap(c, random, 0.0)
                    taps += tap(c, random, side)
                }
                // Inversion avec la lettre précédente, déjà tapée.
                i == at && kind == TRANSPOSITION -> taps.add(taps.size - 1, tap(c, random, 0.0))
                else -> taps += tap(c, random, 0.0)
            }
        }
        return taps
    }

    private fun tap(c: Char, random: Random, shift: Double): TypedTap =
        requireNotNull(model.tap(c, random, shift)) { "La lettre « $c » n'est pas sur la disposition." }

    private companion object {
        const val FAULTS = 4
        const val SUBSTITUTION = 0
        const val OMISSION = 1
        const val INSERTION = 2
        const val TRANSPOSITION = 3
    }
}

/**
 * Mesure le temps de `Predictor.predict` à chaque frappe, sans et avec le décodeur à canal bruité, sur le même flux de
 * frappes et après le même échauffement. [nanoTime] et [allocatedBytes] sont injectés pour les tests.
 */
class CostAnalysis(
    private val lexicons: Map<String, LexiconSet>,
    private val models: Map<String, NgramModel>,
    private val layout: KeyboardLayout,
    private val config: CostConfig = CostConfig(),
    private val nanoTime: () -> Long = System::nanoTime,
    private val allocatedBytes: () -> Long = { 0L },
) {

    /** Frappes de [words] de la langue [code] : chaque mot tel quel puis avec une faute. */
    fun keystrokes(code: String, words: List<CostWord>, random: Random): List<Keystroke> {
        val typist = CostTypist(layout, config.sigma)
        val result = ArrayList<Keystroke>()
        for (word in words) {
            for (taps in listOf(typist.type(word.word, random), typist.typeWithFault(word.word, random))) {
                val typed = taps.joinToString("") { it.letter.toString() }
                val context = word.previous?.let { "$it " }.orEmpty()
                for (length in 1..taps.size) {
                    val prefix = typed.substring(0, length)
                    result += Keystroke(code, context + prefix, taps.subList(0, length), prefix != word.word.take(length))
                }
            }
        }
        return result
    }

    /** Prédicteur prêt à mesurer ; [decoder] : avec la correction automatique sûre. */
    fun predictor(decoder: Boolean): Predictor {
        val predictor = Predictor(lexicons, layout, PredictionConfig(noisy = NoisyConfig(enabled = decoder)))
        predictor.useNgrams(models)
        predictor.prepare()
        return predictor
    }

    /** Rejoue [strokes] sur [predictor] et chronomètre chaque frappe. */
    fun replay(predictor: Predictor, strokes: List<Keystroke>): CostSamples {
        val settings = PredictionSettings()
        val states = predictor.languages.associateWith { predictor.initialLanguageState(it) }
        val nanos = LongArray(strokes.size)
        val bytes = LongArray(strokes.size)
        for ((i, stroke) in strokes.withIndex()) {
            val state = states.getValue(stroke.language)
            val taps = WordTaps(stroke.taps, TapSpatialModel.NONE)
            val before = allocatedBytes()
            val start = nanoTime()
            predictor.predict(stroke.text, state, settings, taps)
            nanos[i] = nanoTime() - start
            bytes[i] = allocatedBytes() - before
        }
        return CostSamples(nanos, bytes)
    }

    /** Rapport Markdown : échauffement sur [warmup], puis mesure sur [measured], sans et avec décodeur. */
    fun run(warmup: List<CostLanguage>, measured: List<CostLanguage>): String {
        val random = Random(config.seed)
        val warm = warmup.flatMap { keystrokes(it.code, it.words.take(config.warmupWords), random) }
        val strokes = measured.flatMap { keystrokes(it.code, it.words.take(config.words), random) }
        require(strokes.isNotEmpty()) { "Aucune frappe à mesurer." }
        val variants = listOf("sans décodeur" to predictor(false), "avec décodeur" to predictor(true))
        repeat(config.warmupPasses) {
            for ((_, predictor) in variants) replay(predictor, warm)
        }
        val results = variants.map { (name, predictor) -> name to replay(predictor, strokes) }
        return report(strokes, results)
    }

    private fun report(strokes: List<Keystroke>, results: List<Pair<String, CostSamples>>): String {
        val groups = ArrayList<Pair<String, (Keystroke) -> Boolean>>()
        groups += "toutes les frappes" to { _ -> true }
        groups += "frappes justes" to { s -> !s.faulty }
        groups += "frappes après une faute" to { s -> s.faulty }
        for (code in strokes.map { it.language }.distinct()) groups += "langue $code" to { s -> s.language == code }
        val text = StringBuilder()
        text.append("## Coût par frappe de Predictor.predict\n\n")
        text.append("Graine ${config.seed}, sigma ${format(config.sigma)}, ${config.words} mots mesurés et ${config.warmupWords} d'échauffement par langue, ")
        text.append("${config.warmupPasses} passes d'échauffement.\n\n")
        text.append("| variante | frappes | n | p50 (ms) | p95 (ms) | p99 (ms) | moyenne (ms) | alloué moyen (Ko) |\n")
        text.append("|---|---|---:|---:|---:|---:|---:|---:|\n")
        for ((group, belongs) in groups) {
            val indexes = strokes.indices.filter { belongs(strokes[it]) }
            if (indexes.isEmpty()) continue
            for ((name, samples) in results) {
                val stats = CostStats.of(indexes.map { samples.nanos[it] }, indexes.map { samples.bytes[it] })
                text.append("| $name | $group | ${stats.count} | ${format(stats.p50Millis)} | ${format(stats.p95Millis)} | ")
                text.append("${format(stats.p99Millis)} | ${format(stats.meanMillis)} | ${format(stats.meanKilobytes)} |\n")
            }
        }
        return text.toString()
    }

    private fun format(value: Double) = String.format(Locale.ROOT, "%.2f", value)
}
