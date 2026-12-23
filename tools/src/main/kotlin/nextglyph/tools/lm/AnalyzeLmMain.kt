package nextglyph.tools.lm

import nextglyph.engine.lm.*
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.ngram.NgramPruning
import nextglyph.tools.analysis.AnalyzeCorpusCli
import nextglyph.tools.analysis.KeyboardLayout
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.SentencePartition
import nextglyph.tools.wordlists.Tokenizer
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Locale
import kotlin.math.abs
import kotlin.system.measureNanoTime

private const val SENTENCES = 3000
private const val FREQUENT_WORDS = 150
private const val LATENCY_SENTENCES = 100
private val TOPS = listOf(8, 5)
private const val CANDIDATE_SENTENCES = 15_000
private const val SHINGLE = 6
private const val WIKI_NGRAM_WORDS = 60_000_000L
private val WEIGHTS = listOf(0.2, 0.4, 0.6, 0.8, 1.0, 1.3)
private val THRESHOLDS = listOf(0.7, 0.8, 0.9, 0.95, 0.98, 0.995)

/**
 * Arguments : dossier wordlists, dossier corpus, dossier des n-grammes de la langue, dossier `tools/lm/data` de la langue,
 * fichier de sortie, puis le code de la langue (`fr`, `en`, `es`) et, facultatif, la trace de saisie à écrire.
 */
fun main(args: Array<String>) {
    require(args.size in 6..7) { "Usage : analyzeLm <wordlists> <corpus> <lexicons> <données lm> <sortie> <langue> [trace]" }
    val (wordLists, corpus, lexicons, data) = args.take(4).map { Paths.get(it) }
    val language = Language.entries.first { it.code == args[5] }
    val code = language.code
    val model = data.resolve("model")
    val neural = NeuralLm.load(Files.readAllBytes(model.resolve("$code.nglm")), code)
    check(neural, model.resolve("check.txt"))
    val input = AnalyzeCorpusCli.input(language, if (language == Language.FR) KeyboardLayout.AZERTY else KeyboardLayout.QWERTY, wordLists, corpus, System.out, split = true)
    val ngram = NgramModel.load(ByteBuffer.wrap(Files.readAllBytes(lexicons.resolve("$code.ngrm"))))
    val frequent = words(wordLists, code, FREQUENT_WORDS)
    val trace = args.getOrNull(6)?.let(Paths::get)
    val wikiNgram = if (trace == null) wikiNgram(data, code) else ngram
    val analysis = RerankAnalysis(input.set, ngram, neural, frequent, wikiNgram, language = language)
    val tokenizer = Tokenizer(language)
    val sets = linkedMapOf(
        "Tatoeba (test)" to sample(input.test) { tokenizer.tokens(it).map { w -> w.lowercase(Locale.ROOT) } },
        "Discussions Wikipédia (pages jamais vues)" to sample(unseen(data, lines(data, "talk"))) { it.split(' ') },
        "Articles Wikipédia (pages jamais vues)" to sample(unseen(data, lines(data, "article"))) { it.split(' ') },
    )
    if (trace != null) {
        trace.parent?.let(Files::createDirectories)
        Files.write(trace, analysis.trace(sets.values.first().take(LATENCY_SENTENCES), TOPS.first()))
        println("Trace de saisie écrite dans $trace")
        return
    }
    val report = StringBuilder("# Résultats bruts de l'évaluation du modèle neuronal ($code)\n\n")
    report.append("Poids du reclassement réglés sur la première moitié de chaque échantillon, mesures sur la seconde.\n\n")
    for ((name, sentences) in sets) {
        println("$name : ${sentences.size} phrases")
        val tune = sentences.subList(0, sentences.size / 2)
        val eval = sentences.subList(sentences.size / 2, sentences.size)
        val kinds = listOf(Ranker.Kind.NGRAM, Ranker.Kind.WIKI_NGRAM, Ranker.Kind.NEURAL)
        val engine = Ranker(Ranker.Kind.ENGINE, 0.0)
        val candidates = listOf(engine) + kinds.flatMap { kind -> WEIGHTS.map { Ranker(kind, it) } }
        val tuned = analysis.evaluate(tune, candidates)
        val best = kinds.map { kind ->
            candidates.indices.filter { candidates[it].kind == kind }.maxBy { tuned[it].saved }.let { candidates[it] }
        }
        // Correction prudente : le seuil de validation le plus utile qui n'abîme pas plus de mots que le moteur actuel.
        val strict = THRESHOLDS.map { best.last().copy(minProb = it) }
        val strictTuned = analysis.evaluate(tune, strict)
        val safe = strict.indices.filter { strictTuned[it].damagedRate <= tuned[0].damagedRate }
        val prudent = strict[safe.maxByOrNull { strictTuned[it].fixedRate } ?: strict.lastIndex]
        val rankers = listOf(engine) + best + prudent + TOPS.map { prudent.copy(top = it, spaceTop = if (it == TOPS.first()) Int.MAX_VALUE else it) }
        val results = analysis.evaluate(eval, rankers)
        report.append("## $name — ${eval.size} phrases, ${results[0].words} mots\n\n")
        report.append("| Classement | Poids | Frappes économisées | Mot suivant dans les 3 | Fautes corrigées | Remplacements à tort |\n|---|---|---|---|---|---|\n")
        for ((ranker, c) in rankers.zip(results)) {
            report.append("| ${ranker.kind.label}${ranker.minProb?.let { ", seuil de correction $it" }.orEmpty()}${ranker.top.takeIf { it < Int.MAX_VALUE }?.let { ", $it candidats à la frappe, ${ranker.spaceTop.takeIf { s -> s < Int.MAX_VALUE } ?: 20} à l'espace" }.orEmpty()} | ${ranker.weight} | ${pct(c.saved)} | ${pct(c.topThree)} | ${pct(c.fixedRate)} | ${pct(c.damagedRate)} |\n")
        }
        report.append('\n')
    }
    report.append("## Coût (PC, un seul fil, Kotlin pur)\n\n- Taille du modèle : ${Files.size(model.resolve("$code.nglm"))} octets\n")
    val benchmarked = sets.values.first().take(LATENCY_SENTENCES)
    for (top in listOf(Int.MAX_VALUE) + TOPS) {
        val (starts, letters) = analysis.benchmark(benchmarked, Ranker(Ranker.Kind.NEURAL, 1.3, top = top))
        val label = if (top == Int.MAX_VALUE) "20" else top.toString()
        report.append("- Reclassement à chaque lettre ($label candidats) : médiane ${ms(letters, 0.5)}, p95 ${ms(letters, 0.95)}\n")
        if (top == Int.MAX_VALUE) report.append("- Mots proposés avant la première lettre (une fois par mot) : médiane ${ms(starts, 0.5)}, p95 ${ms(starts, 0.95)}\n")
    }
    val appendTimes = ArrayList<Long>()
    repeat(2) { pass ->
        for (sentence in benchmarked) {
            val scorer = SentenceScorer(neural)
            for (word in sentence) {
                val t = measureNanoTime { scorer.append(word.text) }
                if (pass == 1) appendTimes += t
            }
        }
    }
    report.append("- Ajout d'un mot au contexte (une fois par mot) : médiane ${ms(appendTimes, 0.5)}, p95 ${ms(appendTimes, 0.95)}\n")
    val output = Paths.get(args[4])
    output.parent?.let(Files::createDirectories)
    Files.writeString(output, report)
    println(report)
}

/**
 * N-gramme construit sur le même corpus que le modèle neuronal (une part, pour tenir en mémoire), élagué plus
 * largement que le modèle embarqué : sépare l'apport du corpus de celui du réseau.
 */
private fun wikiNgram(data: Path, code: String): NgramModel {
    val builder = NgramModelBuilder(code, NgramPruning(maxBigramFollowers = 64, maxTrigramFollowers = 16, maxVocabulary = 60_000))
    val files = Files.list(data).use { all -> all.filter { it.fileName.toString().matches(Regex("train-\\d+\\.txt")) }.sorted().toList() }
    val perFile = WIKI_NGRAM_WORDS / files.size
    for (file in files) {
        var words = 0L
        Files.newBufferedReader(file).useLines { lines ->
            for (line in lines) {
                val tokens = line.split(' ')
                builder.addSentence(tokens)
                words += tokens.size
                if (words >= perFile) break
            }
        }
    }
    val bytes = builder.build()
    println("N-gramme Wikipédia : ${builder.tokenCount} mots, ${bytes.size} octets")
    return NgramModel.load(ByteBuffer.wrap(bytes))
}

/** Les [count] mots les plus fréquents de la liste de la langue [code]. */
private fun words(wordLists: Path, code: String, count: Int): List<String> =
    Files.readAllLines(wordLists.resolve("$code.tsv")).take(count).map { it.substringBefore('\t').lowercase(Locale.ROOT) }

internal fun lines(data: Path, kind: String): List<String> =
    Files.list(data).use { files -> files.filter { it.fileName.toString().matches(Regex("test-\\d+-$kind\\.txt")) }.sorted().toList() }
        .flatMap(Files::readAllLines)

/**
 * Écarte les phrases de test qui partagent [SHINGLE] mots d'affilée avec l'entraînement (messages types recopiés
 * d'une page à l'autre, citations) ou se répètent entre elles : elles mesureraient la mémoire, pas la prédiction.
 */
internal fun unseen(data: Path, lines: List<String>): List<String> {
    val candidates = lines.indices.sortedBy { SentencePartition.mix(it.toLong()) }.asSequence()
        .map { lines[it] }.distinct().filter { it.split(' ').size in 3..40 }.take(CANDIDATE_SENTENCES).toList()
    val wanted = candidates.flatMapTo(HashSet()) { shingles(it) }
    val seen = HashSet<String>()
    val files = Files.list(data).use { all -> all.filter { it.fileName.toString().matches(Regex("train-\\d+\\.txt")) }.sorted().toList() }
    for (file in files) {
        Files.newBufferedReader(file).useLines { train -> train.forEach { line -> shingles(line).forEach { if (it in wanted) seen += it } } }
    }
    val used = HashSet<String>()
    val kept = candidates.filter { sentence ->
        val own = shingles(sentence)
        own.none { it in seen || it in used }.also { if (it) used += own }
    }
    println("Phrases de test jamais vues : ${kept.size} sur ${candidates.size} examinées")
    return kept
}

/** Suites de [SHINGLE] mots ; une phrase plus courte est sa propre suite. */
private fun shingles(line: String): List<String> {
    val words = line.split(' ')
    return if (words.size <= SHINGLE) listOf(line) else words.windowed(SHINGLE).map { it.joinToString(" ") }
}

/** Échantillon déterministe de phrases de 3 à 40 mots. */
internal fun sample(lines: List<String>, split: (String) -> List<String>): List<List<TestWord>> =
    lines.indices.sortedBy { SentencePartition.mix(it.toLong()) }.asSequence()
        .map { split(lines[it]).filter(String::isNotEmpty) }
        .filter { it.size in 3..40 }
        .take(SENTENCES)
        .map { words -> words.map(RerankAnalysis::word) }
        .toList()

/** Le moteur Kotlin doit retrouver la log-probabilité calculée par PyTorch avec les mêmes poids. */
private fun check(model: NeuralLm, file: Path) {
    val (sentence, expected) = Files.readAllLines(file)
    val found = SentenceScorer(model).logProb(*sentence.split(' ').toTypedArray())
    println("Vérification : PyTorch $expected, Kotlin $found")
    check(abs(found - expected.toDouble()) < 0.05) { "Le moteur Kotlin ne reproduit pas le modèle." }
}

private fun ms(values: List<Long>, quantile: Double) =
    String.format(Locale.ROOT, "%.2f ms", values.sorted()[(values.size * quantile).toInt()] / 1e6)

private fun pct(value: Double) = String.format(Locale.ROOT, "%.2f %%", value * 100)
