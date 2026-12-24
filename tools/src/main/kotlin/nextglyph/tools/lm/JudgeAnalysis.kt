package nextglyph.tools.lm

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconAlphabet
import nextglyph.engine.lm.NeuralLm
import nextglyph.engine.lm.NeuralReranker
import nextglyph.engine.lm.SentenceScorer
import nextglyph.engine.predict.Candidate
import nextglyph.engine.predict.CandidateRanker
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.SpaceCase
import nextglyph.engine.predict.WordTaps
import nextglyph.engine.predict.noisy.NoisyConfig
import nextglyph.engine.predict.noisy.NoisyCorrector
import nextglyph.engine.text.TextNormalizer
import nextglyph.tools.analysis.AnalyzeSpacesCli
import nextglyph.tools.analysis.EngineAnalysis
import nextglyph.tools.analysis.KeyboardLayout
import nextglyph.tools.analysis.nc2.UserTypist
import nextglyph.tools.analysis.noisy.NoisyChannelAnalysis
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Tokenizer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Locale
import kotlin.random.Random

/*
 * Juge neuronal de la correction automatique (issue #105, rapport LM4). Phrases Tatoeba de test, utilisateur simulé de
 * NC2 (substitutions, lettres sautées, frappes en trop, inversions). Deux tableaux :
 * - le décodeur seul, pour plusieurs poids α du modèle dans l'a priori et plusieurs seuils ;
 * - l'espace du moteur complet (Predictor.decide, prudence normale) : sans second avis, avec le reclassement
 *   neuronal d'avant #105, puis avec le juge.
 */

private const val SEED = 20261223L
private val JUDGE_SIGMAS = listOf(0.25, 0.35)
private val TAUS = listOf(0.90, 0.95, 0.97, 0.98, 0.99)
private val ALPHAS = listOf(0.0, 0.1, 0.3, 0.5, 0.7, 1.0)
private val MODES = listOf("moteur seul", "reclassement neuronal (avant #105)", "reclassement + juge (#105)")

/** Phrases parcourues en plus pour les seuls mots hors lexique tapés justes, par phrase mesurée. */
private const val CLEAN_FACTOR = 5

private class Counts(size: Int) {
    var total = 0L
    var top1 = 0L
    val fixed = LongArray(size)
    val wrong = LongArray(size)

    fun add(o: Counts) {
        total += o.total
        top1 += o.top1
        for (i in fixed.indices) {
            fixed[i] += o.fixed[i]
            wrong[i] += o.wrong[i]
        }
    }
}

private class Measures {
    val decoder = HashMap<Pair<Double, Int>, Counts>()
    val engine = HashMap<Pair<Int, Int>, Counts>()

    fun add(o: Measures) {
        o.decoder.forEach { (k, v) -> decoder.getOrPut(k) { Counts(TAUS.size) }.add(v) }
        o.engine.forEach { (k, v) -> engine.getOrPut(k) { Counts(1) }.add(v) }
    }
}

/** Arguments : dossiers wordlists, corpus, lexiques, lexiques des paquets (es), fichier de sortie, phrases par langue et par σ. */
fun main(args: Array<String>) {
    require(args.size == 6) { "Usage : analyzeLmJudge <wordlists> <corpus> <lexicons> <lexiques des paquets> <sortie> <phrases>" }
    val (wordLists, corpus, lexicons, packs) = args.take(4).map { Paths.get(it) }
    val sentences = args[5].toInt()
    val report = StringBuilder("# Juge neuronal de la correction automatique (#105), résultats bruts\n\n")
    val languages = listOf(
        Triple(Language.FR, KeyboardLayout.AZERTY, lexicons),
        Triple(Language.EN, KeyboardLayout.QWERTY, lexicons),
        Triple(Language.ES, KeyboardLayout.QWERTY, packs),
    )
    for ((language, layoutKind, directory) in languages) run(language, layoutKind, wordLists, corpus, directory, sentences, report)
    val output = Paths.get(args[4])
    output.parent?.let(Files::createDirectories)
    Files.writeString(output, report)
    println(report)
}

private fun run(language: Language, layoutKind: KeyboardLayout, wordLists: Path, corpus: Path, lexicons: Path, sentences: Int, report: StringBuilder) {
    val code = language.code
    val input = AnalyzeSpacesCli.spaceInput(language, layoutKind, wordLists, corpus, lexicons, System.out)
    val model = NeuralLm.load(Files.readAllBytes(Paths.get("build/data/$code.nglm")), code)
    val layout = KeyboardLayouts.of(EngineAnalysis.layoutKind(input.input.layout))
    val set = input.input.set
    val tokenizer = Tokenizer(language)
    val test = input.input.test
    val settings = PredictionSettings()
    val predictors = ThreadLocal.withInitial {
        Predictor(mapOf(code to set), layout).also { p -> input.model?.let { p.useNgrams(mapOf(code to it)) } }
    }
    val chosen = test.indices.filter { NoisyChannelAnalysis.keepFor(it, test.size, sentences * CLEAN_FACTOR) }.take(sentences * CLEAN_FACTOR).map { test[it] }
    for (sigma in JUDGE_SIGMAS) {
        val total = Measures()
        chosen.indices.toList().parallelStream().map { n ->
            val full = n % CLEAN_FACTOR == 0
            val predictor = predictors.get()
            val state = predictor.initialLanguageState(code)
            val corrector = NoisyCorrector(listOf(set), layout, NoisyConfig()).also { c -> input.model?.let { c.models = listOf(it) } }
            val typist = UserTypist(layout, sigma)
            val random = Random(SEED + n)
            val scorer = SentenceScorer(model)
            val measures = Measures()
            var previous: String? = null
            var context = ""
            for (token in tokenizer.tokens(chosen[n])) {
                val text = token.lowercase(Locale.ROOT)
                val key = runCatching { TextNormalizer.normalize(text) }.getOrNull()?.takeIf(LexiconAlphabet::isValidKey)
                if (key != null && NoisyChannelAnalysis.isPlain(key)) {
                    val known = set.containsKey(key)
                    val word = typist.type(key, random)
                    val clean = word.typed == key
                    // Fautes corrigeables (un texte qui n'est pas un mot), et mots hors lexique tapés justes (à ne pas toucher).
                    if (word.typed.isNotEmpty() && !set.containsKey(word.typed) && (known && !clean && full || !known && clean)) {
                        val group = if (!known) 0 else minOf(word.errors, 3)
                        val reranker = NeuralReranker(model, context)
                        val verdict = corrector.judge(word.typed, word.taps, TapSpatialModel.NONE, previous, doubleArrayOf(1.0))
                        val words = verdict?.ranked?.map { it.word }.orEmpty()
                        val scored = reranker.contextProbabilities(words.map { w -> set.displayForms(w).maxByOrNull { it.frequency }?.form ?: w } + word.typed)
                        val probabilities = words.zip(scored).toMap()
                        for (alpha in ALPHAS) {
                            val c = measures.decoder.getOrPut(alpha to group) { Counts(TAUS.size) }
                            c.total++
                            val judged = verdict?.withContext(probabilities, alpha, scored.last()) ?: continue
                            if (judged.word == key) c.top1++
                            for ((i, tau) in TAUS.withIndex()) if (judged.posterior >= tau) { if (judged.word == key) c.fixed[i]++ else c.wrong[i]++ }
                        }
                        val rankers = listOf(
                            null,
                            object : CandidateRanker {
                                override fun rank(candidates: List<Candidate>) = reranker.rank(candidates)
                            },
                            reranker,
                        )
                        for ((mode, ranker) in rankers.withIndex()) {
                            val p = predictor.decide(word.typed, word.typed, state, settings, WordTaps(word.taps), previous, context = previous, ranker = ranker)
                            val c = measures.engine.getOrPut(mode to group) { Counts(1) }
                            c.total++
                            if (p.candidates.firstOrNull()?.key == key) c.top1++
                            val inserted = runCatching { TextNormalizer.normalize(p.inserted) }.getOrNull()
                            if (p.case == SpaceCase.DOMINANT) { if (inserted == key) c.fixed[0]++ else c.wrong[0]++ }
                        }
                    }
                }
                scorer.append(text)
                context = if (context.isEmpty()) text else "$context $text"
                previous = text
            }
            measures
        }.toList().forEach(total::add)
        report.append("## $code, σ = $sigma\n\n### Décodeur seul : poids α du modèle dans l'a priori\n\n")
        report.append("| Fautes | α | Textes | Bon mot en tête | " + TAUS.joinToString(" | ") { "τ $it : juste / faux" } + " |\n")
        report.append("|---|---|---|---|" + "---|".repeat(TAUS.size) + "\n")
        for (group in listOf(1, 2, 3, 0)) for (alpha in ALPHAS) {
            val c = total.decoder[alpha to group] ?: continue
            report.append("| ${label(group)} | $alpha | ${c.total} | ${if (group == 0) "–" else pct(c.top1, c.total)} | ")
            report.append(TAUS.indices.joinToString(" | ") { "${if (group == 0) "–" else pct(c.fixed[it], c.total)} / ${pct(c.wrong[it], c.total)}" } + " |\n")
        }
        report.append("\n### Espace du moteur complet (prudence normale)\n\n| Fautes | Décision | Textes | Bon mot en tête | Corrigés juste | Changés à tort |\n|---|---|---|---|---|---|\n")
        for (group in listOf(1, 2, 3, 0)) for ((mode, name) in MODES.withIndex()) {
            val c = total.engine[mode to group] ?: continue
            report.append("| ${label(group)} | $name | ${c.total} | ${if (group == 0) "–" else pct(c.top1, c.total)} | ${if (group == 0) "–" else pct(c.fixed[0], c.total)} | ${pct(c.wrong[0], c.total)} |\n")
        }
        report.append('\n')
        println("$code σ=$sigma fait")
    }
}

private fun label(group: Int) = when (group) {
    0 -> "hors lexique, tapé juste"
    3 -> "3 ou plus"
    else -> "$group"
}

private fun pct(part: Long, total: Long) = String.format(Locale.ROOT, "%.2f %%", if (total == 0L) 0.0 else 100.0 * part / total)
