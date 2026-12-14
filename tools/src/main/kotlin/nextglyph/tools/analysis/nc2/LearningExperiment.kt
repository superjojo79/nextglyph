package nextglyph.tools.analysis.nc2

import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.predict.TypedTap
import nextglyph.tools.analysis.CorpusWords
import nextglyph.tools.analysis.EngineAnalysis
import nextglyph.tools.analysis.GaussianTapModel
import nextglyph.tools.analysis.SpaceInput
import nextglyph.tools.analysis.noisy.ExtremeBlockCounters
import nextglyph.tools.analysis.noisy.ExtremeBlockSimulation
import nextglyph.tools.analysis.noisy.KeyOffsets
import nextglyph.tools.analysis.noisy.NoisyChannelAnalysis
import nextglyph.tools.analysis.noisy.NoisyExperiment
import nextglyph.tools.analysis.noisy.TapLikelihood
import nextglyph.tools.wordlists.Tokenizer
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random

/** D'où vient le modèle spatial du décodeur du mode extrême. */
enum class LearningSource(val label: String) {
    NONE("sans modèle (centres des cases)"),
    TRANSFER("habitude du mode normal reprise telle quelle"),
    EXACT("habitude exacte du mode extrême (borne haute)"),
    FIRST("appris : premières lettres"),
    NEIGHBOURS("appris : lettres actives voisines"),
    BOTH("appris : premières lettres + voisines"),
    ALL("appris : toutes les frappes (borne haute)"),
    TRANSFER_BOTH("départ sur l'habitude normale + premières lettres + voisines"),
}

/**
 * NC2, volet 2 et 3 : un modèle spatial **propre au mode extrême**. Un utilisateur simulé a une habitude de visée par lettre
 * en mode normal ; en mode extrême (autre disposition, autre posture) elle ne lui ressemble qu'à hauteur de
 * [Nc2Config.transferCorrelation]. Il tape [Nc2Config.streamWords] mots du corpus en mode extrême sur la disposition classique
 * (ensemble actif de la spec) ; le décodeur des zones de frappe lit un [OffsetLearner] qui apprend, après chaque mot **non
 * bloqué** (le mot final est connu, l'utilisateur ayant corrigé ce qui devait l'être), les frappes retenues selon la
 * [LearningSource] : les premières lettres (rien n'y est filtré), les lettres dont une voisine active est à moins de
 * [NEIGHBOUR_RADIUS] touche (vraie discrimination), les deux, ou toutes. Les frappes dans une zone agrandie ne sont jamais
 * retenues pour elles-mêmes. Volet 3 : avant l'usage, l'utilisateur recopie N mots plus appliqués (σ et décalages × [Nc2Config.trainingCalm]),
 * chaque frappe comptant [Nc2Config.trainingWeight].
 *
 * Résultats par tranche de mots déjà tapés dans `result.extreme`, clé `« décalages ×facteur | mode | tranche »`. Mêmes mots et mêmes tirages de
 * frappes pour tous les modes (comparaison appariée).
 */
internal class LearningExperiment(private val config: Nc2Config) {

    private class Mode(val label: String, val source: LearningSource, val training: Int)

    private class Event(val tap: TypedTap, val letter: Char, val first: Boolean, val neighbour: Boolean)

    fun run(input: SpaceInput, sigma: Double, result: NoisyExperiment) {
        val layout = KeyboardLayouts.of(EngineAnalysis.layoutKind(input.input.layout))
        val set = input.input.set
        val tokenizer = Tokenizer(input.input.language)
        val words = ArrayList<String>()
        for ((index, sentence) in input.input.test.withIndex()) {
            if (words.size >= config.streamWords) break
            if (!NoisyChannelAnalysis.keepFor(index, input.input.test.size, config.sentences)) continue
            for (key in CorpusWords.keys(sentence, tokenizer).filterNotNull()) {
                if (NoisyChannelAnalysis.isPlain(key) && set.containsKey(key) && words.size < config.streamWords) words += key
            }
        }
        if (words.isEmpty()) return
        val modes = LearningSource.entries.map { Mode(it.label, it, 0) } +
            config.trainingWords.map { Mode("entraînement de $it mots + premières lettres + voisines", LearningSource.BOTH, it) }
        val simulation = ExtremeBlockSimulation(set, layout, sigma)
        val noise = GaussianTapModel(layout, sigma)
        val calm = GaussianTapModel(layout, sigma * config.trainingCalm)
        val labels = config.bucketLabels()
        val plain = TapLikelihood(layout, config.decoderSigma)
        for (scale in config.offsetScales) for (user in 0 until config.users) {
            val rng = Random(config.seed + USER_STRIDE * user)
            val normal = KeyOffsets.random(rng, config.offsetSdX * scale, config.offsetSdY * scale)
            val fresh = KeyOffsets.random(rng, config.offsetSdX * scale, config.offsetSdY * scale)
            val extreme = normal.scaled(config.transferCorrelation) + fresh.scaled(sqrt(1.0 - config.transferCorrelation * config.transferCorrelation))
            for (mode in modes) {
                val learner = OffsetLearner(if (mode.source == LearningSource.TRANSFER_BOTH) normal else KeyOffsets.NONE, config.priorWeight)
                val fixed = when (mode.source) {
                    LearningSource.TRANSFER -> normal
                    LearningSource.EXACT -> extreme
                    LearningSource.NONE -> KeyOffsets.NONE
                    else -> null
                }
                train(mode.training, words, calm, extreme, layout, learner)
                for ((index, word) in words.withIndex()) {
                    val counters = result.extreme.getOrPut("décalages ×$scale | ${mode.label} | ${labels[config.bucketOf(index)]}") { ExtremeBlockCounters() }
                    val offsets = fixed ?: learner.offsets()
                    val events = play(word, Random(config.seed + USER_STRIDE * user + index + 1), simulation, noise, extreme, offsets, layout, counters) ?: continue
                    for (e in events) {
                        if (!selected(mode.source, e)) continue
                        val rel = plain.relativeTo(e.tap, e.letter) ?: continue
                        learner.add(e.letter, rel.first, rel.second)
                    }
                }
            }
        }
    }

    /** Recopie de [count] mots plus appliqués : toutes les frappes sont étiquetées par la lettre visée. */
    private fun train(count: Int, words: List<String>, calm: GaussianTapModel, extreme: KeyOffsets, layout: KeyboardLayout, learner: OffsetLearner) {
        if (count == 0) return
        val likelihood = TapLikelihood(layout, config.decoderSigma)
        val random = Random(config.seed + TRAINING_SEED)
        val factor = config.trainingCalm
        for (i in 0 until count) {
            for (c in words[i % words.size]) {
                val tap = calm.tap(c, random, extreme.dx(c) * factor, extreme.dy(c) * factor) ?: continue
                val rel = likelihood.relativeTo(tap, c) ?: continue
                learner.add(c, rel.first, rel.second, config.trainingWeight)
            }
        }
    }

    private fun selected(source: LearningSource, e: Event): Boolean = when (source) {
        LearningSource.FIRST -> e.first
        LearningSource.NEIGHBOURS -> !e.first && e.neighbour
        LearningSource.BOTH, LearningSource.TRANSFER_BOTH -> e.first || e.neighbour
        LearningSource.ALL -> true
        else -> false
    }

    /**
     * Joue [word] ; renvoie les frappes étiquetées si le mot n'a pas été bloqué (sinon `null`).
     */
    private fun play(
        word: String,
        random: Random,
        simulation: ExtremeBlockSimulation,
        noise: GaussianTapModel,
        extreme: KeyOffsets,
        offsets: KeyOffsets,
        layout: KeyboardLayout,
        counters: ExtremeBlockCounters,
    ): List<Event>? {
        val likelihood = TapLikelihood(layout, config.decoderSigma, offsets)
        val typed = StringBuilder()
        val events = ArrayList<Event>()
        var hadError = false
        for (i in word.indices) {
            val c = word[i]
            val probabilities = simulation.probabilities(typed.toString(), emptyList(), 0.0)
            val active = simulation.activeSet(probabilities, i == 0)
            val tap = noise.tap(c, random, extreme.dx(c), extreme.dy(c)) ?: return null
            if (!active[c - 'a']) {
                counters.word(blocked = true, wrongText = false, hadError = hadError)
                return null
            }
            val decoded = decode(tap, active, probabilities, likelihood, offsets)
            counters.letter(decoded != c)
            if (decoded != c) hadError = true
            typed.append(decoded)
            val neighbour = ('a'..'z').any { other -> other != c && active[other - 'a'] && (likelihood.distance(c, other) ?: Double.MAX_VALUE) < NEIGHBOUR_RADIUS }
            events += Event(tap, c, i == 0, neighbour)
        }
        counters.word(blocked = false, wrongText = typed.toString() != word, hadError = hadError)
        return events
    }

    /** Noyau de la zone de la case touchée (décalée de l'habitude) si elle est active, sinon la lettre active qui maximise `ln N + λ ln max(r, minPrior)`. */
    internal fun decode(tap: TypedTap, active: BooleanArray, probabilities: DoubleArray, likelihood: TapLikelihood, offsets: KeyOffsets): Char {
        val hit = tap.letter
        if (hit in 'a'..'z' && active[hit - 'a']) {
            val rel = likelihood.relativeTo(tap, hit)
            if (rel != null && abs(rel.first - offsets.dx(hit)) <= CORE && abs(rel.second - offsets.dy(hit)) <= CORE) return hit
        }
        val peak = probabilities.max()
        var best = '?'
        var bestScore = Double.NEGATIVE_INFINITY
        for (c in 'a'..'z') {
            if (!active[c - 'a']) continue
            val relative = if (peak > 0.0) probabilities[c - 'a'] / peak else 1.0
            val score = likelihood.logLikelihood(tap, hit, c) + LAMBDA * ln(max(relative, MIN_PRIOR))
            if (score > bestScore) {
                bestScore = score
                best = c
            }
        }
        return best
    }

    companion object {
        const val NEIGHBOUR_RADIUS = 1.5
        private const val CORE = 0.25
        private const val LAMBDA = 0.6
        private const val MIN_PRIOR = 0.05
        private const val USER_STRIDE = 1_000_003L
        private const val TRAINING_SEED = 77L
    }
}
