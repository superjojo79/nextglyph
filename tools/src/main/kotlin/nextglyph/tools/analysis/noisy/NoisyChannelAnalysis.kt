package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.PredictionConfig
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.Prudence
import nextglyph.engine.predict.SpaceCase
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.predict.WordTaps
import nextglyph.tools.analysis.CorpusAnalysis.Companion.f
import nextglyph.tools.analysis.CorpusWords
import nextglyph.tools.analysis.EngineAnalysis
import nextglyph.tools.analysis.GaussianTapModel
import nextglyph.tools.analysis.SpaceInput
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.SentencePartition
import nextglyph.tools.wordlists.Tokenizer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.random.Random

/**
 * Paramètres de l'expérience NC1 (canal bruité : a priori du contexte × proximité des frappes).
 *
 * @property sentences phrases du corpus de test par langue et par σ (échantillon déterministe).
 * @property unknownSentences phrases parcourues (par langue et par σ) pour les mots hors lexique tapés justes.
 * @property extremeWords mots joués en mode extrême (NC1-C) par langue et par σ, avec [extremeVariants].
 * @property sigmas écarts-types de frappe simulés (fraction de touche) ; 0,2 est celui des mesures M52, plus grand = plus de fautes.
 * @property maxErrors distances d'édition (substitutions) essayées par le décodeur.
 * @property thresholds seuils de probabilité a posteriori pour une correction automatique.
 * @property oovPrior probabilité a priori que le texte tapé soit déjà ce que l'utilisateur voulait alors qu'il n'est pas au lexique.
 * @property glue probabilité a priori d'une espace oubliée, d'une espace tapée comme une lettre voisine (`n`, `b`, `v`, `c`).
 */
data class NoisyChannelConfig(
    val sentences: Int = 3_000,
    val unknownSentences: Int = 40_000,
    val extremeWords: Int = 6_000,
    val extremeVariants: List<ExtremeVariant> = listOf(
        ExtremeVariant("spec (κ = 0)", 0.0),
        ExtremeVariant("élargi κ = 0,1", 0.1),
        ExtremeVariant("élargi κ = 0,3", 0.3),
        ExtremeVariant("élargi κ = 1", 1.0),
    ),
    val sigmas: List<Double> = listOf(0.25, 0.35),
    val maxErrors: List<Int> = listOf(1, 2, 3),
    val thresholds: List<Double> = listOf(0.5, 0.7, 0.8, 0.9, 0.95, 0.98),
    val oovPrior: Double = 0.03,
    val glue: Double = 0.01,
    val beam: Int = NoisyChannelDecoder.DEFAULT_BEAM,
    val seed: Long = 20261213L,
    val threads: Int = Runtime.getRuntime().availableProcessors(),
    val engine: PredictionConfig = PredictionConfig(),
) {
    init {
        require(sentences >= 1) { "Au moins une phrase est nécessaire ($sentences)." }
        require(sigmas.isNotEmpty() && sigmas.all { it > 0.0 }) { "Les σ doivent être strictement positifs ($sigmas)." }
        require(maxErrors.isNotEmpty() && maxErrors.all { it >= 1 }) { "Les distances doivent valoir au moins 1 ($maxErrors)." }
        require(thresholds.isNotEmpty() && thresholds.all { it > 0.0 && it < 1.0 }) { "Les seuils doivent être dans ]0 ; 1[ ($thresholds)." }
        require(oovPrior > 0.0 && oovPrior < 1.0) { "oovPrior doit être dans ]0 ; 1[ ($oovPrior)." }
        require(glue > 0.0 && glue < 1.0) { "glue doit être dans ]0 ; 1[ ($glue)." }
        require(threads >= 1) { "Au moins un fil est nécessaire ($threads)." }
    }
}

/** Compteurs d'un groupe de mots tapés pour une méthode : rang du bon mot et issue de la correction automatique à chaque seuil. */
class MethodTally(val thresholds: Int) {
    var n = 0L; private set
    var top1 = 0L; private set
    var top3 = 0L; private set
    val fixed = LongArray(thresholds)
    val wrong = LongArray(thresholds)

    /** Le moteur a remplacé le texte tapé par un mot plus long qui le commence (complétion, autre mode d'échec que la substitution). */
    val completed = LongArray(thresholds)

    fun add(rank: Int, outcomes: IntArray) {
        n++
        if (rank == 0) top1++
        if (rank in 0..2) top3++
        for (i in 0 until thresholds) {
            if (outcomes[i] == FIXED) fixed[i]++ else if (outcomes[i] == WRONG) wrong[i]++ else if (outcomes[i] == COMPLETION) completed[i]++
        }
    }

    companion object {
        const val NONE = 0
        const val FIXED = 1
        const val WRONG = 2
        const val COMPLETION = 3
    }
}

/** Résultats d'une expérience (une langue, un σ) : `méthode → groupe → compteurs`. */
class NoisyExperiment(val language: Language, val sigma: Double) {
    /** Échelle des mots hors lexique mesurée sur ce corpus (nats par lettre), `0` tant qu'elle n'est pas calibrée. */
    var oovNatsPerLetter = 0.0
    val tallies = LinkedHashMap<String, LinkedHashMap<String, MethodTally>>()
    val counts = LinkedHashMap<String, Long>()
    val extreme = LinkedHashMap<String, ExtremeBlockCounters>()

    fun count(label: String) {
        counts.merge(label, 1L, Long::plus)
    }
}

/**
 * Expérience NC1 : combiner la probabilité d'un mot dans son contexte et la vraisemblance des frappes pour corriger
 * des fautes de proximité à distance 1, 2 et 3, comparé au moteur actuel (`Predictor.decide`, distance 1) à quatre
 * mesures : rappel du bon mot en tête et dans les 3 premiers, corrections automatiques justes ou fausses à chaque
 * seuil, fausses corrections de mots hors lexique tapés justes, fausses coupures. Corpus de **test**, frappes simulées
 * par [GaussianTapModel] (substitutions de proximité seules).
 */
class NoisyChannelAnalysis(private val config: NoisyChannelConfig = NoisyChannelConfig(), private val log: (String) -> Unit = {}) {

    fun run(inputs: List<SpaceInput>): String {
        require(inputs.isNotEmpty()) { "Au moins une langue est nécessaire." }
        val jobs = ArrayList<Callable<NoisyExperiment>>()
        for (input in inputs) for (sigma in config.sigmas) jobs += Callable { experiment(input, sigma) }
        val pool = Executors.newFixedThreadPool(minOf(config.threads, jobs.size))
        val results = try {
            pool.invokeAll(jobs).map { it.get() }
        } finally {
            pool.shutdown()
        }
        return NoisyChannelReport(config).render(results)
    }

    internal fun experiment(input: SpaceInput, sigma: Double): NoisyExperiment {
        val started = System.nanoTime()
        val language = input.input.language
        val layout = KeyboardLayouts.of(EngineAnalysis.layoutKind(input.input.layout))
        val set = input.input.set
        val predictor = Predictor(mapOf(language.code to set), layout, config.engine, cacheSize = 50_000)
        if (input.model != null) predictor.useNgrams(mapOf(language.code to input.model))
        val state = predictor.initialLanguageState(language.code)
        val tapLikelihood = TapLikelihood(layout, sigma)
        val tokenizer = Tokenizer(language)
        val selected = ArrayList<List<String>>()
        for ((index, sentence) in input.input.test.withIndex()) {
            if (selected.size >= config.sentences) break
            if (!keep(index, input.input.test.size)) continue
            selected += CorpusWords.keys(sentence, tokenizer).filterNotNull()
        }
        val oovNats = natsPerLetter(set, selected.flatten().filter { isPlain(it) && set.containsKey(it) }.distinct().take(CALIBRATION_WORDS))
        val trial = Trial(
            language.code, set, predictor, state, GaussianTapModel(layout, sigma),
            NoisyChannelDecoder(set, tapLikelihood, config.beam), tapLikelihood, ContextPrior(input.model),
            Random(config.seed), NoisyExperiment(language, sigma), oovNats,
        )
        trial.result.oovNatsPerLetter = oovNats
        for (keys in selected) trial.sentence(keys)
        var scanned = 0
        for ((index, sentence) in input.input.test.withIndex()) {
            if (scanned >= config.unknownSentences) break
            if (!keepFor(index, input.input.test.size, config.unknownSentences)) continue
            scanned++
            trial.unknownWords(CorpusWords.keys(sentence, tokenizer).filterNotNull())
        }
        extremeBlocks(input, layout, sigma, trial.result)
        log("NC1 ${language.code} σ=$sigma en ${(System.nanoTime() - started) / NANOS_PER_SECOND} s")
        return trial.result
    }

    /** NC1-C : mots du corpus de test joués en mode extrême sur la disposition classique, avec chaque variante d'ensemble actif. */
    private fun extremeBlocks(input: SpaceInput, layout: nextglyph.engine.layout.KeyboardLayout, sigma: Double, result: NoisyExperiment) {
        val simulation = ExtremeBlockSimulation(input.input.set, layout, sigma)
        val tokenizer = Tokenizer(input.input.language)
        var played = 0
        var seed = config.seed
        for ((index, sentence) in input.input.test.withIndex()) {
            if (played >= config.extremeWords) break
            if (!keepFor(index, input.input.test.size, config.sentences)) continue
            for (key in CorpusWords.keys(sentence, tokenizer).filterNotNull()) {
                if (key.isEmpty() || !key.all { it in 'a'..'z' } || !input.input.set.containsKey(key)) continue
                played++
                seed++
                for (variant in config.extremeVariants) {
                    simulation.play(key, variant, seed, result.extreme.getOrPut(variant.label) { ExtremeBlockCounters() })
                }
            }
        }
    }

    private fun keep(index: Int, total: Int): Boolean = keepFor(index, total, config.sentences)

    private inner class Trial(
        val code: String,
        val set: LexiconSet,
        val predictor: Predictor,
        val state: nextglyph.engine.predict.LanguageState,
        val model: GaussianTapModel,
        val decoder: NoisyChannelDecoder,
        val likelihood: TapLikelihood,
        val prior: ContextPrior,
        val random: Random,
        val result: NoisyExperiment,
        private val oovNats: Double,
    ) {
        private val taus = config.thresholds
        private val settings = Prudence.entries.associateWith { PredictionSettings(prudence = it) }

        fun sentence(keys: List<String>) {
            var previous: String? = null
            for (key in keys) {
                if (isPlain(key)) word(previous, key)
                previous = key
            }
            for (i in 0 until keys.size - 1) {
                val a = keys[i]
                val b = keys[i + 1]
                if (isPlain(a) && isPlain(b) && set.containsKey(a) && set.containsKey(b) && pairCounter++ % PAIR_STRIDE == 0) pair(keys.getOrNull(i - 1), a, b)
            }
        }

        private var pairCounter = 0

        /** Passe des mots hors lexique : ils sont tapés justes (chaque frappe dans sa touche), le moteur ne doit pas les changer. */
        fun unknownWords(keys: List<String>) {
            var previous: String? = null
            for (key in keys) {
                if (isPlain(key) && !set.containsKey(key)) word(previous, key, clean = true)
                previous = key
            }
        }

        /** Frappes dans la touche voulue : tirées jusqu'à tomber sur la lettre. */
        private fun cleanWord(word: String): nextglyph.tools.analysis.SimulatedWord {
            val taps = word.map { c ->
                repeat(MAX_TRIES) {
                    val tap = model.tap(c, random) ?: return@map null
                    if (tap.letter == c) return@map tap
                }
                if (c in 'a'..'z') TypedTap(c, 0.0, 0.0) else null
            }
            return nextglyph.tools.analysis.SimulatedWord(word, taps)
        }

        /** Un mot tapé avec les fautes du modèle gaussien, décodé par le moteur et par chaque variante du canal bruité. */
        private fun word(previous: String?, intended: String, clean: Boolean = false) {
            val typedWord = if (clean) cleanWord(intended) else model.type(intended, random)
            val typed = typedWord.typed
            val taps = typedWord.taps
            val errors = intended.indices.count { intended[it] != typed[it] }
            val intendedKnown = set.containsKey(intended)
            val typedKnown = set.containsKey(typed)
            if (clean) {
                result.count("mots hors lexique tapés justes")
            } else {
                if (!intendedKnown) return
                result.count("mots")
                if (errors > 0) result.count("fautes")
            }
            if (errors > 0 && intendedKnown && typedKnown) {
                result.count("mot voulu faussé en un autre mot du lexique (hors de portée : cas 1)")
                return
            }
            if (typedKnown) return
            val groups = groupsOf(intended, errors, intendedKnown) ?: return
            // Moteur actuel : distance 1, tous les réglages de prudence.
            for (prudence in listOf(Prudence.CAUTIOUS, Prudence.NORMAL, Prudence.BOLD)) {
                val p = predictor.decide(typed, typed, state, settings.getValue(prudence), WordTaps(taps), previous)
                val rank = p.candidates.indexOfFirst { it.key == intended }
                val inserted = keyOf(p.inserted)
                val outcome = when {
                    p.case != SpaceCase.DOMINANT -> MethodTally.NONE
                    inserted == intended -> MethodTally.FIXED
                    inserted.length > typed.length && inserted.startsWith(typed) -> MethodTally.COMPLETION
                    else -> MethodTally.WRONG
                }
                record("moteur actuel ($prudence)", groups, rank, IntArray(taus.size) { outcome })
            }
            val oov = oovLogScore(typed, taps)
            val all = decoder.decode(typed, taps, config.maxErrors.max())
            for (k in config.maxErrors) {
                val hypotheses = all.filter { it.errors <= k }
                for ((label, context) in listOf("unigramme" to null, "bigramme" to previous)) {
                    val scored = hypotheses.map { it to prior.logPrior(context, it.word, it.logPrior) + it.logLikelihood }
                        .sortedByDescending { it.second }
                    record("canal bruité d≤$k, $label", groups, scored.indexOfFirst { it.first.word == intended }, posteriors(taus, scored.map { it.second }, oov, scored.map { it.first.word }, intended))
                }
            }
            // Mêmes hypothèses que d≤2 avec bigramme, plus les coupures : mesure les fausses coupures de mots isolés.
            val withSplits = (all.filter { it.errors <= SPLIT_ERRORS }.map { it.word to prior.logPrior(previous, it.word, it.logPrior) + it.logLikelihood } +
                splitHypotheses(typed, taps, previous, SPLIT_ERRORS)).sortedByDescending { it.second }
            record("canal bruité d≤$SPLIT_ERRORS, bigramme + coupures", groups, withSplits.indexOfFirst { it.first == intended }, posteriors(taus, withSplits.map { it.second }, oov, withSplits.map { it.first }, intended))
        }

        /**
         * Score de l'hypothèse « le texte tapé est déjà le mot voulu, hors lexique » : `ln(oovPrior)`, plus la probabilité de
         * cette suite de lettres (`exp(-(longueur+1) · oovNats)`, `oovNats` mesuré sur les mots du corpus, voir [natsPerLetter]), plus sa vraisemblance
         * littérale. Même échelle que `ln P(mot) + Σ ln P(frappe | lettre)` des mots du lexique.
         */
        private fun oovLogScore(typed: String, taps: List<TypedTap?>): Double =
            ln(config.oovPrior) - (typed.length + 1) * oovNats + literalLogLikelihood(typed, taps)

        private fun literalLogLikelihood(typed: String, taps: List<TypedTap?>): Double =
            typed.indices.sumOf { if (typed[it] in 'a'..'z') likelihood.logLikelihood(taps[it], typed[it], typed[it]) else 0.0 }

        /**
         * Coupures du texte tapé [typed] en deux mots (espace oubliée, ou tapée sur `n`, `b`, `v`, `c`), chaque moitié
         * décodée avec au plus [maxErrors] lettres fausses au total : `« gauche droite » → score`, a priori de
         * coupure compris. Les trois meilleurs mots de chaque moitié seulement.
         */
        fun splitHypotheses(typed: String, taps: List<TypedTap?>, previous: String?, maxErrors: Int): List<Pair<String, Double>> {
            val out = ArrayList<Pair<String, Double>>()
            val glue = ln(config.glue)
            for (s in 1 until typed.length) {
                for (skip in 0..1) {
                    if (skip == 1 && (typed[s] !in SPACE_BAR_LETTERS || s + 1 >= typed.length)) continue
                    val rest = s + skip
                    if (rest >= typed.length) continue
                    val left = decoder.decode(typed.substring(0, s), taps.subList(0, s), maxErrors).take(PART_CANDIDATES)
                    if (left.isEmpty()) continue
                    val right = decoder.decode(typed.substring(rest), taps.subList(rest, typed.length), maxErrors).take(PART_CANDIDATES)
                    for (l in left) for (r in right) {
                        if (l.errors + r.errors > maxErrors) continue
                        val score = prior.logPrior(previous, l.word, l.logPrior) + l.logLikelihood +
                            prior.logPrior(l.word, r.word, r.logPrior) + r.logLikelihood + glue
                        out += "${l.word} ${r.word}" to score
                    }
                }
            }
            return out
        }

        private fun record(method: String, groups: List<String>, rank: Int, outcomes: IntArray) {
            val byGroup = result.tallies.getOrPut(method) { LinkedHashMap() }
            for (group in groups) byGroup.getOrPut(group) { MethodTally(taus.size) }.add(rank, outcomes)
        }

        /** Deux mots voisins tapés collés (espace oubliée) ou avec une lettre voisine de la barre d'espace à la place de l'espace. */
        private fun pair(before: String?, a: String, b: String) {
            for (variant in listOf("espace oubliée", "espace tapée sur n, b, v ou c")) {
                val wa = model.type(a, random)
                val wb = model.type(b, random)
                val typed: String
                val taps: List<TypedTap?>
                if (variant == "espace oubliée") {
                    typed = wa.typed + wb.typed
                    taps = wa.taps + wb.taps
                } else {
                    val letter = SPACE_BAR_LETTERS[random.nextInt(SPACE_BAR_LETTERS.length)]
                    typed = wa.typed + letter + wb.typed
                    taps = wa.taps + TypedTap(letter, random.nextDouble(-0.4, 0.4), random.nextDouble(0.25, 0.5)) + wb.taps
                }
                if (set.containsKey(typed)) continue
                val errors = a.indices.count { a[it] != wa.typed[it] } + b.indices.count { b[it] != wb.typed[it] }
                val intended = "$a $b"
                val group = "$variant, ${if (errors == 0) "sans faute" else if (errors == 1) "1 lettre fausse" else "2 lettres fausses ou plus"}"
                val groups = listOf(group)
                for (prudence in listOf(Prudence.CAUTIOUS, Prudence.NORMAL, Prudence.BOLD)) {
                    val p = predictor.decide(typed, typed, state, settings.getValue(prudence), WordTaps(taps), before)
                    val outcomes = IntArray(taus.size) { if (p.case != SpaceCase.DOMINANT) MethodTally.NONE else if (keyOf(p.inserted) == intended) MethodTally.FIXED else MethodTally.WRONG }
                    record("espaces, moteur actuel ($prudence)", groups, if (outcomes[0] == MethodTally.FIXED) 0 else -1, outcomes)
                }
                val oov = oovLogScore(typed, taps)
                val hypotheses = (decoder.decode(typed, taps, SPLIT_ERRORS).map { it.word to prior.logPrior(before, it.word, it.logPrior) + it.logLikelihood } +
                    splitHypotheses(typed, taps, before, SPLIT_ERRORS)).sortedByDescending { it.second }
                record("espaces, canal bruité d≤$SPLIT_ERRORS, bigramme", groups, hypotheses.indexOfFirst { it.first == intended }, posteriors(taus, hypotheses.map { it.second }, oov, hypotheses.map { it.first }, intended))
            }
        }
    }

    private fun keyOf(text: String): String = text.split(' ').joinToString(" ") { CorpusWords.keyOf(it) ?: "?" }

    companion object {
        /**
         * Coût moyen, en nats par lettre (fin de mot comprise), des [words] sous le trie du lexique : `-ln P(mot) / (longueur + 1)`
         * moyenné par mot (types, non occurrences), ou [UNIFORM_NATS] sans mot. Sert d'échelle à un mot hors lexique ressemblant à un mot du lexique.
         */
        internal fun natsPerLetter(set: LexiconSet, words: List<String>): Double {
            if (words.isEmpty()) return UNIFORM_NATS
            return words.sumOf { word ->
                var logP = 0.0
                for (i in word.indices) logP += ln(set.distribution(word.substring(0, i)).probability(word[i]))
                logP += ln(set.distribution(word).endProbability)
                -logP / (word.length + 1)
            } / words.size
        }

        private const val NANOS_PER_SECOND = 1_000_000_000L

        /** Phrase (rang [index] sur [total]) retenue pour atteindre à peu près [wanted] phrases, de façon reproductible. */
        internal fun keepFor(index: Int, total: Int, wanted: Int): Boolean =
            total <= wanted || Math.floorMod(SentencePartition.mix(index.toLong()), total.toLong()) < wanted

        /** Clé faite uniquement de lettres `a` à `z`, la seule que le simulateur sait taper. */
        internal fun isPlain(key: String) = key.isNotEmpty() && key.all { it in 'a'..'z' }

        /** Issue de chaque seuil : le meilleur mot est-il le voulu, et sa probabilité a posteriori atteint-elle le seuil. */
        internal fun posteriors(taus: List<Double>, scores: List<Double>, oov: Double, words: List<String>, intended: String): IntArray {
            val out = IntArray(taus.size)
            if (scores.isEmpty()) return out
            val top = scores[0]
            val total = scores.sumOf { exp(it - max(top, oov)) } + exp(oov - max(top, oov))
            val posterior = exp(top - max(top, oov)) / total
            for ((i, tau) in taus.withIndex()) {
                if (posterior >= tau) out[i] = if (words[0] == intended) MethodTally.FIXED else MethodTally.WRONG
            }
            return out
        }

        /**
         * Groupes d'un mot tapé hors lexique : faute à corriger (mot voulu au lexique, 1, 2 ou 3 lettres fausses,
         * puis par longueur) ou mot hors lexique tapé juste, qu'il ne faut pas toucher.
         */
        internal fun groupsOf(intended: String, errors: Int, intendedKnown: Boolean): List<String>? {
            if (!intendedKnown) return if (errors == 0) listOf("hors lexique, tapé juste (ne pas toucher)") else null
            if (errors == 0) return null
            val bucket = "faute : ${minOf(errors, 3)}${if (errors >= 3) "+" else ""} lettre(s) fausse(s)"
            val length = when {
                intended.length <= 3 -> "1-3 lettres"
                intended.length <= 5 -> "4-5 lettres"
                else -> "6 lettres et plus"
            }
            return listOf(bucket, "$bucket, mot de $length")
        }

        private const val SPLIT_ERRORS = 2
        private const val CALIBRATION_WORDS = 5_000

        /** Coût d'une lettre tirée au hasard parmi les 26 lettres et la fin : `ln 27`. */
        internal val UNIFORM_NATS = ln(27.0)
        private const val MAX_TRIES = 20
        private const val PAIR_STRIDE = 4
        private const val PART_CANDIDATES = 3
        private const val SPACE_BAR_LETTERS = "nbvc"
    }
}
