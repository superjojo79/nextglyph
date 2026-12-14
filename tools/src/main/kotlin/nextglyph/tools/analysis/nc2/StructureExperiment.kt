package nextglyph.tools.analysis.nc2

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.Prudence
import nextglyph.engine.predict.SpaceCase
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.predict.WordTaps
import nextglyph.tools.analysis.CorpusWords
import nextglyph.tools.analysis.EngineAnalysis
import nextglyph.tools.analysis.SpaceInput
import nextglyph.tools.analysis.noisy.ContextPrior
import nextglyph.tools.analysis.noisy.Hypothesis
import nextglyph.tools.analysis.noisy.KeyOffsets
import nextglyph.tools.analysis.noisy.MethodTally
import nextglyph.tools.analysis.noisy.NoisyChannelAnalysis
import nextglyph.tools.analysis.noisy.NoisyChannelDecoder
import nextglyph.tools.analysis.noisy.NoisyExperiment
import nextglyph.tools.analysis.noisy.TapLikelihood
import nextglyph.tools.wordlists.Tokenizer
import kotlin.math.ln
import kotlin.random.Random

/**
 * NC2, volet 1 : le décodeur de NC1 corrige-t-il encore quand l'utilisateur n'est plus idéal ? Trois utilisateurs simulés
 * (substitutions seules ; + omissions, ajouts, inversions ; + décalage de visée propre à chaque lettre) tapent les mots du
 * corpus de test avec un σ réel, que les décodeurs supposent à [Nc2Config.decoderSigma] (ils se trompent). Quatre décodeurs
 * se comparent au moteur actuel : substitutions seules (NC1), éditions d ≤ 2 et d ≤ 3, éditions d ≤ 2 avec le décalage connu.
 * Les mots hors lexique tapés justes mesurent les fausses corrections.
 */
internal class StructureExperiment(private val config: Nc2Config) {

    private class Scenario(val label: String, val rates: StructureRates, val offsets: KeyOffsets)

    private class Decoder(val label: String, val likelihood: TapLikelihood, val decode: (String, List<TypedTap?>) -> List<Hypothesis>)

    fun run(input: SpaceInput, sigma: Double, result: NoisyExperiment) {
        val language = input.input.language
        val layout = KeyboardLayouts.of(EngineAnalysis.layoutKind(input.input.layout))
        val set = input.input.set
        val tokenizer = Tokenizer(language)
        val predictor = Predictor(mapOf(language.code to set), layout, config.engine, cacheSize = CACHE)
        if (input.model != null) predictor.useNgrams(mapOf(language.code to input.model))
        val state = predictor.initialLanguageState(language.code)
        val settings = PredictionSettings(prudence = Prudence.NORMAL)
        val prior = ContextPrior(input.model)
        val taus = config.thresholds

        val selected = ArrayList<List<String>>()
        for ((index, sentence) in input.input.test.withIndex()) {
            if (selected.size >= config.sentences) break
            if (!NoisyChannelAnalysis.keepFor(index, input.input.test.size, config.sentences)) continue
            selected += CorpusWords.keys(sentence, tokenizer).filterNotNull()
        }
        val unknown = ArrayList<Pair<String?, String>>()
        var scanned = 0
        for ((index, sentence) in input.input.test.withIndex()) {
            if (scanned >= config.unknownSentences) break
            if (!NoisyChannelAnalysis.keepFor(index, input.input.test.size, config.unknownSentences)) continue
            scanned++
            var previous: String? = null
            for (key in CorpusWords.keys(sentence, tokenizer).filterNotNull()) {
                if (NoisyChannelAnalysis.isPlain(key) && !set.containsKey(key)) unknown += previous to key
                previous = key
            }
        }
        val oovNats = NoisyChannelAnalysis.natsPerLetter(set, selected.flatten().filter { NoisyChannelAnalysis.isPlain(it) && set.containsKey(it) }.distinct().take(CALIBRATION))
        result.oovNatsPerLetter = oovNats

        val habit = KeyOffsets.random(Random(config.seed xor language.code.hashCode().toLong()), config.offsetSdX, config.offsetSdY)
        val scenarios = listOf(
            Scenario("substitutions seules", StructureRates.NONE, KeyOffsets.NONE),
            Scenario("+ fautes de structure", config.rates, KeyOffsets.NONE),
            Scenario("+ structure + décalage de visée", config.rates, habit),
        )
        fun record(method: String, groups: List<String>, rank: Int, outcomes: IntArray) {
            val byGroup = result.tallies.getOrPut(method) { LinkedHashMap() }
            for (group in groups) byGroup.getOrPut(group) { MethodTally(taus.size) }.add(rank, outcomes)
        }

        for ((s, scenario) in scenarios.withIndex()) {
            val typist = UserTypist(layout, sigma, scenario.offsets, scenario.rates)
            val random = Random(config.seed + s)
            val blind = TapLikelihood(layout, config.decoderSigma)
            val aware = TapLikelihood(layout, config.decoderSigma, scenario.offsets)
            val flat = NoisyChannelDecoder(set, blind, config.beam)
            val edits = EditDecoder(set, blind, EditCosts(), config.beam)
            val decoders = ArrayList<Decoder>()
            decoders += Decoder("NC1 substitutions d≤2", blind) { t, taps -> flat.decode(t, taps, 2) }
            decoders += Decoder("NC2 éditions d≤2", blind) { t, taps -> edits.decode(t, taps, 2) }
            decoders += Decoder("NC2 éditions d≤3", blind) { t, taps -> edits.decode(t, taps, 3) }
            if (scenario.offsets !== KeyOffsets.NONE) {
                val knowing = EditDecoder(set, aware, EditCosts(), config.beam)
                decoders += Decoder("NC2 éditions d≤2, décalage connu", aware) { t, taps -> knowing.decode(t, taps, 2) }
            }

            fun judge(label: String, previous: String?, intended: String, typed: String, taps: List<TypedTap?>, groups: List<String>) {
                val p = predictor.decide(typed, typed, state, settings, WordTaps(taps), previous)
                val rank = p.candidates.indexOfFirst { it.key == intended }
                val inserted = CorpusWords.keyOf(p.inserted) ?: "?"
                val outcome = when {
                    p.case != SpaceCase.DOMINANT -> MethodTally.NONE
                    inserted == intended -> MethodTally.FIXED
                    inserted.length > typed.length && inserted.startsWith(typed) -> MethodTally.COMPLETION
                    else -> MethodTally.WRONG
                }
                record("$label — moteur actuel (Normale)", groups, rank, IntArray(taus.size) { outcome })
                for (d in decoders) {
                    val scored = d.decode(typed, taps).map { it.word to prior.logPrior(previous, it.word, it.logPrior) + it.logLikelihood }
                        .sortedByDescending { it.second }
                    val oov = oovScore(d.likelihood, typed, taps, oovNats)
                    record("$label — ${d.label}", groups, scored.indexOfFirst { it.first == intended },
                        NoisyChannelAnalysis.posteriors(taus, scored.map { it.second }, oov, scored.map { it.first }, intended))
                }
            }

            for (keys in selected) {
                var previous: String? = null
                for (intended in keys) {
                    val before = previous
                    previous = intended
                    if (!NoisyChannelAnalysis.isPlain(intended) || !set.containsKey(intended)) continue
                    val word = typist.type(intended, random)
                    result.count("${scenario.label} : mots")
                    if (word.typed.isEmpty() || word.typed == intended) continue
                    if (set.containsKey(word.typed)) {
                        result.count("${scenario.label} : fautes donnant un autre mot du lexique (cas 1, hors de portée)")
                        continue
                    }
                    result.count("${scenario.label} : fautes corrigeables")
                    judge(scenario.label, before, intended, word.typed, word.taps, listOf(kindOf(word), ALL_FAULTS))
                }
            }
            for ((before, intended) in unknown) {
                val word = typist.type(intended, random)
                if (word.typed != intended) continue
                result.count("${scenario.label} : mots hors lexique tapés justes")
                judge(scenario.label, before, intended, word.typed, word.taps, listOf(CLEAN_UNKNOWN))
            }
        }
    }

    /** Score de l'hypothèse « le texte tapé est déjà voulu, hors lexique », à l'échelle des mots du lexique (voir NC1). */
    private fun oovScore(likelihood: TapLikelihood, typed: String, taps: List<TypedTap?>, nats: Double): Double =
        ln(config.oovPrior) - (typed.length + 1) * nats + typed.indices.sumOf { likelihood.logLikelihood(taps[it], typed[it], typed[it]) }

    private fun kindOf(word: TypedWord): String {
        val kinds = listOf(word.omissions > 0, word.insertions > 0, word.transpositions > 0, word.substitutions > 0).count { it }
        return when {
            kinds > 1 -> "plusieurs sortes de fautes"
            word.omissions > 0 -> "lettre sautée"
            word.insertions > 0 -> "frappe en trop"
            word.transpositions > 0 -> "deux lettres inversées"
            else -> "lettre voisine tapée"
        }
    }

    companion object {
        const val ALL_FAULTS = "toutes les fautes"
        const val CLEAN_UNKNOWN = "hors lexique, tapé juste (ne pas toucher)"
        private const val CACHE = 50_000
        private const val CALIBRATION = 5_000
    }
}
