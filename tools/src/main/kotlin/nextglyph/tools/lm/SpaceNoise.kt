package nextglyph.tools.lm

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lm.NeuralLm
import nextglyph.engine.lm.NeuralReranker
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.Candidate
import nextglyph.engine.predict.CandidateRanker
import nextglyph.engine.predict.Prediction
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.Prudence
import nextglyph.engine.predict.SpaceCase
import nextglyph.engine.predict.WordTaps
import nextglyph.tools.analysis.AnalyzeCorpusCli
import nextglyph.tools.analysis.GaussianTapModel
import nextglyph.tools.analysis.KeyboardLayout
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Tokenizer
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Paths
import java.util.Locale
import kotlin.random.Random

/*
 * Validation par espace avec des frappes imprécises (rapport LM2). Chaque mot est tapé en entier avec le modèle
 * gaussien (GaussianTapModel), puis le moteur décide comme à l'appui sur l'espace, sans et avec le second avis.
 * La disposition est l'AZERTY au repos : les dispositions du mode extrême ne sont pas modélisées.
 */

private val SIGMAS = listOf(0.20, 0.25, 0.30, 0.35)
private val SPACE_THRESHOLDS = listOf(0.70, 0.80, 0.90, 0.95, 0.98)
private const val SEED = 20261208L

private class Tally {
    var intact = 0L
    var mistyped = 0L
    var fixed = 0L
    var damagedIntact = 0L
    var damagedMistyped = 0L

    fun add(other: Tally) {
        intact += other.intact
        mistyped += other.mistyped
        fixed += other.fixed
        damagedIntact += other.damagedIntact
        damagedMistyped += other.damagedMistyped
    }

    /** [result] est le texte après l'espace, [expected] le texte voulu, [unchanged] le texte tel que tapé. */
    fun record(result: String, expected: String, unchanged: String, clean: Boolean) {
        val bad = result != expected && result != unchanged
        if (clean) {
            intact++
            if (bad) damagedIntact++
        } else {
            mistyped++
            if (result == expected) fixed++ else if (bad) damagedMistyped++
        }
    }
}

/** Retient si le moteur a bien demandé un avis pour la dernière décision. */
private class Spy(private val delegate: CandidateRanker) : CandidateRanker {
    var used = false

    override fun rank(candidates: List<Candidate>): List<Candidate>? = delegate.rank(candidates).also { used = it != null }
}

private class SpaceMeasure(private val lexicon: LexiconSet, private val ngram: NgramModel, private val neural: NeuralLm) {
    private val layout = KeyboardLayouts.of(LayoutKind.AZERTY)

    private val predictors = ThreadLocal.withInitial {
        Predictor(mapOf("fr" to lexicon), layout).also { it.useNgrams(mapOf("fr" to ngram)) }
    }

    /** Une ligne par écart type : le moteur seul, puis chaque seuil de [SPACE_THRESHOLDS]. */
    fun evaluate(sentences: List<List<TestWord>>, prudence: Prudence): List<List<Tally>> {
        val settings = PredictionSettings(prudence = prudence)
        val parts = sentences.indices.toList().parallelStream().map { sentence(sentences[it], settings, it) }.toList()
        return SIGMAS.indices.map { s ->
            (0..SPACE_THRESHOLDS.size).map { c -> Tally().also { total -> parts.forEach { total.add(it[s][c]) } } }
        }
    }

    private fun sentence(words: List<TestWord>, settings: PredictionSettings, index: Int): List<List<Tally>> {
        val tallies = SIGMAS.map { (0..SPACE_THRESHOLDS.size).map { Tally() } }
        val predictor = predictors.get()
        val state = predictor.initialLanguageState("fr")
        val models = SIGMAS.map { GaussianTapModel(layout, it) }
        val before = StringBuilder()
        for ((i, word) in words.withIndex()) {
            val key = word.key
            if (key != null) {
                val reranker = NeuralReranker(neural, before)
                for ((s, model) in models.withIndex()) {
                    // Mêmes tirages pour toutes les prudences et tous les seuils.
                    val tapped = model.type(key, Random(SEED + index * 10_000L + i * 10L + s))
                    val text = before.toString() + tapped.typed
                    val taps = WordTaps(tapped.taps)
                    val expected = before.toString() + word.text
                    val clean = tapped.typed == key
                    fun result(span: String, inserted: String) = (text.dropLast(span.length) + inserted).lowercase(Locale.ROOT)

                    val alone = predictor.predict(text, state, settings, taps)
                    tallies[s][0].record(result(alone.span, alone.inserted), expected, text, clean)
                    val spy = Spy(reranker)
                    val advised = predictor.predict(text, state, settings, taps, spy)
                    for ((t, threshold) in SPACE_THRESHOLDS.withIndex()) {
                        val (span, inserted) = at(advised, spy.used, maxOf(threshold, settings.prudence.minProb), settings)
                        // Au seuil du moteur, la simulation doit reproduire sa décision.
                        if (threshold == settings.prudence.rankedMinProb) {
                            check(!spy.used || inserted == advised.inserted) { "Seuil simulé différent du moteur : $text" }
                        }
                        tallies[s][t + 1].record(result(span, inserted), expected, text, clean)
                    }
                }
            }
            before.append(word.text)
            if (!word.text.endsWith('\'')) before.append(' ')
        }
        return tallies
    }

    /**
     * La décision de l'espace si le seuil des candidats reclassés valait [minProb]. Seul le choix entre garder le
     * texte et insérer le premier candidat dépend du seuil ; les mots du dictionnaire et les textes protégés non.
     */
    private fun at(p: Prediction, used: Boolean, minProb: Double, settings: PredictionSettings): Pair<String, String> {
        // Sans avis, ou apostrophe révélée par le mot suivant (span élargi aux deux mots) : décision du moteur.
        val widened = p.span != p.word && p.candidates.firstOrNull()?.replaces != p.span
        if (!used || p.case == SpaceCase.WORD || widened) return p.span to p.inserted
        val first = p.candidates.firstOrNull() ?: return p.span to p.inserted
        val second = p.candidates.getOrNull(1)?.probability ?: 0.0
        val dominant = first.probability >= minProb && first.probability >= settings.prudence.minRatio * second
        return if (dominant) (first.replaces ?: p.word) to first.text else p.word to p.word
    }
}

private fun share(part: Long, total: Long) = if (total == 0L) "—" else String.format(Locale.ROOT, "%.2f %%", part * 100.0 / total)

/** Arguments : dossier wordlists, dossier corpus, dossier lexicons, dossier `tools/lm/data`, fichier de sortie. */
fun main(args: Array<String>) {
    require(args.size == 5) { "Usage : analyzeLmSpaces <wordlists> <corpus> <lexicons> <données lm> <sortie>" }
    val (wordLists, corpus, lexicons, data) = args.take(4).map { Paths.get(it) }
    val neural = NeuralLm.load(Files.readAllBytes(data.resolve("model").resolve("fr.nglm")))
    val input = AnalyzeCorpusCli.input(Language.FR, KeyboardLayout.AZERTY, wordLists, corpus, System.out, split = true)
    val ngram = NgramModel.load(ByteBuffer.wrap(Files.readAllBytes(lexicons.resolve("fr.ngrm"))))
    val measure = SpaceMeasure(input.set, ngram, neural)
    val tokenizer = Tokenizer(Language.FR)
    val sets = linkedMapOf(
        "Tatoeba (test)" to sample(input.test) { tokenizer.tokens(it).map { w -> w.lowercase(Locale.ROOT) } },
        "Discussions Wikipédia (pages jamais vues)" to sample(unseen(data, lines(data, "talk"))) { it.split(' ') },
    )
    val report = StringBuilder("# Résultats bruts : espace avec frappes imprécises\n\n")
    for ((name, sentences) in sets) {
        for (prudence in Prudence.entries) {
            println("$name, $prudence : ${sentences.size} phrases")
            val results = measure.evaluate(sentences, prudence)
            report.append("## $name — prudence $prudence, ${sentences.size} phrases\n\n")
            report.append("| σ | Mots mal tapés | Décision | Mal tapés rétablis | Mal tapés remplacés par un autre | Bien tapés abîmés |\n|---|---|---|---|---|---|\n")
            for ((s, row) in results.withIndex()) {
                for ((c, t) in row.withIndex()) {
                    val label = if (c == 0) "moteur seul" else "avec modèle, seuil ${SPACE_THRESHOLDS[c - 1]}"
                    report.append(
                        "| ${SIGMAS[s]} | ${share(t.mistyped, t.mistyped + t.intact)} | $label | ${share(t.fixed, t.mistyped)} | " +
                            "${share(t.damagedMistyped, t.mistyped)} | ${share(t.damagedIntact, t.intact)} |\n",
                    )
                }
            }
            report.append('\n')
        }
    }
    val output = Paths.get(args[4])
    output.parent?.let(Files::createDirectories)
    Files.writeString(output, report)
    println(report)
}
