package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideColumns
import nextglyph.engine.glide.GlideContext
import nextglyph.engine.glide.GlideDecoder
import nextglyph.engine.glide.GlideLayout
import nextglyph.engine.glide.GlideNetwork
import nextglyph.engine.glide.GlideResult
import nextglyph.engine.glide.LearnedColumns
import nextglyph.engine.glide.Point
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.random.Random

/** Résultat d'une saisie : rang (1, 2, 3 ; 0 au-delà ou absent) du mot attendu sans et avec contexte. */
class GlideOutcome(
    val sample: GlideSample,
    val rank: Int,
    val contextRank: Int,
    val contextTop: String?,
    val exhausted: Boolean,
)

/** Part des saisies justes, avec son intervalle à 95 % par rééchantillonnage des sessions. */
data class Proportion(val value: Double, val low: Double, val high: Double, val count: Int)

/** Latence d'un décodage (avec reclassement), en millisecondes. */
data class Latency(val median: Double, val p95: Double, val count: Int)

/** Colonnes de [trace] : celles du [network] appris, sinon les colonnes géométriques de G1. */
internal fun glideColumns(trace: List<Point>, layout: GlideLayout, config: GlideConfig, network: GlideNetwork?): GlideColumns =
    if (network == null) {
        GeometricColumns(trace, layout, config)
    } else {
        LearnedColumns(network.logProbabilities(trace, layout.letterCentres), config.keyBonus)
    }

/** Exécute le décodeur sur des saisies et résume les résultats. */
class GlideEvaluation(
    private val lexicons: LexiconSet,
    private val layout: GlideLayout,
    private val model: NgramModel?,
    private val config: GlideConfig,
    private val network: GlideNetwork? = null,
) {

    private fun decoder() = GlideDecoder(lexicons, config.decoding())

    private fun context() = model?.let { GlideContext(it, config.lambda) }

    private fun outcome(decoder: GlideDecoder, context: GlideContext?, sample: GlideSample): GlideOutcome {
        val candidates = decoder.decode(sample.trace, glideColumns(sample.trace, layout, config, network), layout)
        val plain = decoder.rank(candidates)
        val ranked = decoder.rank(candidates, sample.previous, context)
        return GlideOutcome(sample, rankOf(plain, sample.target), rankOf(ranked, sample.target), ranked.firstOrNull()?.key, decoder.exhausted)
    }

    private fun rankOf(results: List<GlideResult>, target: String): Int = results.take(TOP).indexOfFirst { it.key == target } + 1

    /** Résultats des [samples], dans leur ordre, calculés par [GlideConfig.threads] fils. */
    fun evaluate(samples: List<GlideSample>): List<GlideOutcome> {
        if (samples.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(config.threads)
        try {
            val size = (samples.size + config.threads - 1) / config.threads
            val tasks = samples.chunked(size).map { part ->
                Callable {
                    val decoder = decoder()
                    val context = context()
                    part.map { outcome(decoder, context, it) }
                }
            }
            return pool.invokeAll(tasks).flatMap { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    /**
     * Latence sur un seul fil : [warmUp] saisies pour échauffer la machine virtuelle et le cache du trie, puis les
     * [measured] suivantes chronométrées (reprises depuis le début s'il n'y en a pas assez).
     */
    fun latency(samples: List<GlideSample>, warmUp: Int = WARM_UP, measured: Int = MEASURED, clock: () -> Long = System::nanoTime): Latency {
        require(warmUp >= 0 && measured >= 1) { "Échauffement positif et au moins une mesure ($warmUp, $measured)." }
        if (samples.isEmpty()) return Latency(0.0, 0.0, 0)
        val decoder = decoder()
        val context = context()
        for (i in 0 until warmUp) outcome(decoder, context, samples[i % samples.size])
        val times = DoubleArray(measured) { i ->
            val sample = samples[(warmUp + i) % samples.size]
            val started = clock()
            outcome(decoder, context, sample)
            (clock() - started) / NANOS_PER_MILLI
        }
        times.sort()
        return Latency(GlideStatistics.quantile(times, 0.5), GlideStatistics.quantile(times, P95), measured)
    }

    private companion object {
        const val TOP = 3
        const val WARM_UP = 500
        const val MEASURED = 2_000
        const val P95 = 0.95
        const val NANOS_PER_MILLI = 1_000_000.0
    }
}

/** Statistiques du rapport. */
object GlideStatistics {

    /** Quantile [q] (rang le plus proche) de valeurs triées, non vides. */
    fun quantile(sorted: DoubleArray, q: Double): Double {
        require(sorted.isNotEmpty()) { "Aucune valeur." }
        require(q in 0.0..1.0) { "Le quantile doit être dans [0, 1] ($q)." }
        return sorted[Math.round(q * (sorted.size - 1)).toInt()]
    }

    /** Part des [outcomes] vérifiant [hit], `0` s'il n'y en a aucun. */
    fun share(outcomes: List<GlideOutcome>, hit: (GlideOutcome) -> Boolean): Double =
        if (outcomes.isEmpty()) 0.0 else outcomes.filter(hit).size.toDouble() / outcomes.size

    /**
     * Part des [outcomes] vérifiant [hit] ; les bornes à 95 % viennent de [replicates] tirages avec remise des
     * sessions entières (les traces d'une même personne ne sont pas indépendantes).
     */
    fun proportion(outcomes: List<GlideOutcome>, replicates: Int, seed: Long, hit: (GlideOutcome) -> Boolean): Proportion {
        require(replicates >= 1) { "Au moins un tirage est nécessaire ($replicates)." }
        if (outcomes.isEmpty()) return Proportion(0.0, 0.0, 0.0, 0)
        val sessions = outcomes.groupBy { it.sample.session }.toSortedMap().values.toList()
        val hits = IntArray(sessions.size) { sessions[it].filter(hit).size }
        val sizes = IntArray(sessions.size) { sessions[it].size }
        val random = Random(seed)
        val values = DoubleArray(replicates) {
            var correct = 0L
            var total = 0L
            repeat(sessions.size) {
                val i = random.nextInt(sessions.size)
                correct += hits[i]
                total += sizes[i]
            }
            correct.toDouble() / total
        }
        values.sort()
        return Proportion(share(outcomes, hit), quantile(values, LOW), quantile(values, HIGH), outcomes.size)
    }

    /** Top-1 (avec contexte) de chaque session d'au moins [minimum] saisies, trié. */
    fun perSession(outcomes: List<GlideOutcome>, minimum: Int): DoubleArray =
        outcomes.groupBy { it.sample.session }.values
            .filter { it.size >= minimum }
            .map { part -> share(part) { it.contextRank == 1 } }
            .toDoubleArray().also { it.sort() }

    /** Paires « attendu → proposé » (avec contexte) vues au moins [minimum] fois, les plus fréquentes d'abord. */
    fun confusions(outcomes: List<GlideOutcome>, minimum: Int): List<Pair<Pair<String, String>, Int>> =
        outcomes.filter { it.contextRank != 1 && it.contextTop != null }
            .groupingBy { it.sample.target to it.contextTop!! }.eachCount()
            .filterValues { it >= minimum }
            .toList()
            .sortedWith(compareByDescending<Pair<Pair<String, String>, Int>> { it.second }.thenBy { it.first.first }.thenBy { it.first.second })

    private const val LOW = 0.025
    private const val HIGH = 0.975
}
