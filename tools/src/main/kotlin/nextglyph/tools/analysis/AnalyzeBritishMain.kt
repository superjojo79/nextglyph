package nextglyph.tools.analysis

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.AcceptedSpellings
import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.predict.WordTaps
import nextglyph.tools.lexicons.LexiconCompiler
import nextglyph.tools.wordlists.Archives
import nextglyph.tools.wordlists.BritishVariant
import nextglyph.tools.wordlists.EnglishWordList
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.ScowlDialect
import nextglyph.tools.wordlists.ScowlReader
import nextglyph.tools.wordlists.TokenCounter
import nextglyph.tools.wordlists.Tokenizer
import nextglyph.tools.wordlists.SentencePartition
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale
import kotlin.random.Random

/*
 * Mesure GB1 (issue #81) : effet de la variante britannique sur toutes les formes propres au britannique, les noms
 * propres, les graphies admises et des phrases neutres, avec le prédicteur et le modèle de mot suivant de
 * l'application. « Avant » = lexique et table reconstruits avec les seuls motifs généraux ; « après » = livrés.
 * Les phrases de test sont partagées en deux moitiés (réglage A, évaluation B).
 * Arguments : dossier des listes, dossier du corpus, dossier des lexiques, archive SCOWL, rapport, phrases par groupe.
 */

private const val SEED = 20261230L
private val WORD = Regex("[a-z]+")
private val NAME = Regex("[A-Z][a-z]+")
private val FINAL = listOf("US", "UK avant", "UK après")
private val NEIGHBOURS: Map<Char, String> = run {
    val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    rows.flatMap { row -> row.indices.map { i -> row[i] to listOfNotNull(row.getOrNull(i - 1), row.getOrNull(i + 1)).joinToString("") } }.toMap()
}

private class Tally {
    var words = 0
    var kept = 0
    var keptAmericanized = 0
    var fixed = 0
    var fixedAmerican = 0
    var left = 0
    var other = 0
    var otherPreferred = 0
    var fixedTapped = 0
    var otherTapped = 0
    var completionWords = 0
    var completed = 0
    var next = 0
}

/** Une faute : voisine de la même rangée, lettre oubliée ou lettres inversées, sur un mot d'au moins 4 lettres. */
private fun typo(word: String, random: Random): String {
    val i = 1 + random.nextInt(word.length - 1)
    return when (random.nextInt(3)) {
        0 -> word.substring(0, i) + NEIGHBOURS.getValue(word[i]).let { it[random.nextInt(it.length)] } + word.substring(i + 1)
        1 -> word.removeRange(i, i + 1)
        else -> if (i + 1 < word.length) word.substring(0, i) + word[i + 1] + word[i] + word.substring(i + 2) else word.dropLast(1)
    }
}

/** Frappes au centre des touches du mot tapé (`null` hors `a`–`z`). */
private fun centeredTaps(word: String) =
    WordTaps(word.lowercase(Locale.ROOT).map { if (it in 'a'..'z') TypedTap(it, 0.0, 0.0) else null })

private fun lexicon(file: File): Lexicon = RandomAccessFile(file, "r").use {
    Lexicon.load(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()))
}

private fun medianMillis(block: () -> Unit): String {
    val times = List(21) { val start = System.nanoTime(); block(); System.nanoTime() - start }.sorted()
    return String.format(Locale.ROOT, "%.2f ms", times[times.size / 2] / 1e6)
}

fun main(args: Array<String>) {
    val (wordlists, corpus, lexicons) = args.take(3).map(::File)
    val archive = File(args[3])
    val report = File(args[4])
    val perGroup = args.getOrNull(5)?.toInt() ?: 1500

    val variantsFile = File(lexicons, "en-GB.variants.tsv")
    val variantLines = File(wordlists, "en-GB.variants.tsv").readLines().filter { !it.startsWith("=") }
    val pairs = variantLines.filter { !it.startsWith("<") }.map { it.split('\t') }.filter { it.size == 2 && it[1].isNotEmpty() }
    val americanOf = pairs.associate { it[1] to it[0] }
    val variantWords = variantLines.flatMap { it.removePrefix("<").split('\t') }.filterTo(HashSet()) { it.isNotEmpty() }
    val spellings = variantsFile.useLines { SpellingVariants.parse(it) }

    val scowl = ScowlReader.read(Archives.readTarGz(archive.toPath(), ScowlReader::isScowlFile), EnglishWordList.MAX_LEVEL).entries
    fun formsOf(dialect: ScowlDialect) = scowl.filter { it.dialect == dialect }.mapTo(HashSet()) { it.form }
    val notBritishOnly = formsOf(ScowlDialect.COMMON) + formsOf(ScowlDialect.AMERICAN)
    val britishOnly = formsOf(ScowlDialect.BRITISH).filterTo(HashSet()) { it !in notBritishOnly }
    val britishLower = britishOnly.filterTo(HashSet()) { WORD.matches(it) }

    // « Avant » : mêmes corpus et listes, sans les règles ajoutées au vu des mots.
    val counter = TokenCounter()
    val tokenizer = Tokenizer(Language.EN)
    File(corpus, "en-train.txt").useLines { lines -> lines.forEach { counter.addSentence(tokenizer.tokens(it)) } }
    val before = EnglishWordList.buildBritish(scowl, counter, BritishVariant.GENERAL_RULES)
    val beforeBytes = LexiconCompiler.compile("en-GB", before.result.entries).bytes
    val beforeSpellings = SpellingVariants.parse(before.spellingLines().asSequence())
    val beforeAccepted = AcceptedSpellings.parse(before.accepted.map { "${it.form}\t${it.preferred.orEmpty()}" }.asSequence())
    val pairedBefore = before.variants.mapNotNullTo(HashSet()) { it.british }
    val lateWords = britishLower.filterTo(HashSet()) { it in americanOf && it !in pairedBefore }

    val ngrams = File(lexicons, "en.ngrm").readBytes()
    val usModel = NgramModel.load(ByteBuffer.wrap(ngrams))
    val accepted = File(lexicons, "en-GB.accepted.tsv").useLines { AcceptedSpellings.parse(it) }
    fun predictor(bytes: Lexicon, model: NgramModel, table: AcceptedSpellings): Pair<Predictor, NgramModel> {
        val set = LexiconSet(listOf(bytes), accepted = table)
        return Predictor(mapOf("en" to set), KeyboardLayouts.QWERTY).also { it.useNgrams(mapOf("en" to model)) } to model
    }
    val engines = FINAL.zip(
        listOf(
            predictor(lexicon(File(lexicons, "en.nglx")), usModel, AcceptedSpellings.NONE),
            predictor(Lexicon.load(ByteBuffer.wrap(beforeBytes)), usModel.withSpelling(beforeSpellings), beforeAccepted),
            predictor(lexicon(File(lexicons, "en-GB.nglx")), usModel.withSpelling(spellings), accepted),
        ),
    )

    val sentences = File(corpus, "en-test.txt").readLines().withIndex()
        .sortedBy { SentencePartition.mix(it.index.toLong()) }
        .map { (_, line) -> line.split(' ').map { it.trim { c -> !c.isLetter() && c != '\'' } }.filter { it.isNotEmpty() } }
    val halves = listOf("A" to sentences.filterIndexed { i, _ -> i % 2 == 0 }, "B" to sentences.filterIndexed { i, _ -> i % 2 == 1 })

    val settings = PredictionSettings()
    var identical = 0
    var identicalDecisions = 0
    var compared = 0
    fun measure(group: List<List<String>>, targets: (Int, String) -> Boolean, compare: Boolean = false): Map<String, Tally> {
        val tallies = FINAL.associateWith { Tally() }
        for ((s, words) in group.withIndex()) {
            for ((i, word) in words.withIndex()) {
                if (word.length < 4 || !targets(i, word)) continue
                val before2 = words.take(i).joinToString("") { "$it " }
                val typed = typo(word.lowercase(Locale.ROOT), Random(SEED + s * 1000L + i))
                    .let { if (word[0].isUpperCase()) it.replaceFirstChar(Char::uppercaseChar) else it }
                val outcomes = engines.map { (name, engine) ->
                    val (predictor, model) = engine
                    val t = tallies.getValue(name)
                    val state = predictor.initialLanguageState("en")
                    val exact = predictor.predict(before2 + word, state, settings).inserted
                    val corrected = predictor.predict(before2 + typed, state, settings).inserted
                    t.words++
                    if (exact == word) t.kept++ else if (exact == americanOf[word]) t.keptAmericanized++
                    when (corrected) {
                        word -> t.fixed++
                        typed -> t.left++
                        americanOf[word] -> t.fixedAmerican++
                        else -> t.other++
                    }
                    if (corrected != word && corrected.equals(accepted.preferredOf(word), ignoreCase = true)) t.otherPreferred++
                    when (predictor.predict(before2 + typed, state, settings, centeredTaps(typed)).inserted) {
                        word -> t.fixedTapped++
                        typed, americanOf[word] -> Unit
                        else -> t.otherTapped++
                    }
                    var bar = emptyList<String>()
                    if (word.length >= 5) {
                        bar = predictor.predict(before2 + word.dropLast(2), state, settings).bar.slots.map { it.text }
                        t.completionWords++
                        if (word in bar) t.completed++
                    }
                    if (model.next(words.take(i), 3).any { it.text == word }) t.next++
                    listOf(exact, corrected, bar)
                }
                if (compare) {
                    compared++
                    if (outcomes[0] == outcomes[2]) identical++
                    if (outcomes[0].take(2) == outcomes[2].take(2)) identicalDecisions++
                }
            }
        }
        return tallies
    }

    fun percent(part: Int, whole: Int) = if (whole == 0) "-" else String.format(Locale.ROOT, "%.1f %%", 100.0 * part / whole)
    fun StringBuilder.table(title: String, tallies: Map<String, Tally>) {
        appendLine("### $title").appendLine()
        appendLine("| Mesure | ${FINAL.joinToString(" | ")} |").appendLine("|---|---|---|---|")
        fun row(label: String, value: (Tally) -> String) =
            appendLine("| $label | ${FINAL.joinToString(" | ") { value(tallies.getValue(it)) }} |")
        row("Mots mesurés") { it.words.toString() }
        row("Tapé juste, gardé tel quel à l'espace") { percent(it.kept, it.words) }
        row("Tapé juste, remplacé par la graphie américaine") { percent(it.keptAmericanized, it.words) }
        row("Une faute : mot voulu rétabli") { percent(it.fixed, it.words) }
        row("Une faute : changée en la graphie américaine") { percent(it.fixedAmerican, it.words) }
        row("Une faute : laissée telle quelle") { percent(it.left, it.words) }
        row("Une faute : autre mot") { percent(it.other, it.words) }
        row("Une faute : autre mot, dont la forme proposée par la variante") { percent(it.otherPreferred, it.words) }
        row("Une faute, positions au centre des touches : mot voulu rétabli") { percent(it.fixedTapped, it.words) }
        row("Une faute, positions au centre des touches : autre mot") { percent(it.otherTapped, it.words) }
        row("Mot voulu dans la barre, 2 lettres manquantes") { percent(it.completed, it.completionWords) }
        row("Mot suivant dans les 3 premiers") { percent(it.next, it.words) }
        appendLine()
    }

    val text = buildString {
        appendLine("# Mesure GB1 : résultats bruts").appendLine()
        appendLine("Corpus de test anglais : ${sentences.size} phrases, moitiés A (réglage) et B (évaluation).").appendLine()
        appendLine("Formes propres au britannique dans SCOWL : ${britishOnly.size}, dont ${britishLower.size} en minuscules sans apostrophe.")
        appendLine("Couples : ${pairedBefore.size} formes avec les seuls motifs généraux, ${americanOf.size} livrées ; graphies admises : ${File(lexicons, "en-GB.accepted.tsv").readLines().size}.").appendLine()
        for ((half, all) in halves) {
            fun group(filter: (Int, String) -> Boolean) =
                all.filter { words -> words.indices.any { words[it].length >= 4 && filter(it, words[it]) } }
            fun StringBuilder.section(title: String, filter: (Int, String) -> Boolean, limit: Int = Int.MAX_VALUE) {
                val chosen = group(filter).take(limit)
                table("$title (${chosen.size} phrases)", measure(chosen, filter))
            }
            appendLine("## Moitié $half").appendLine()
            section("Toutes les formes propres au britannique", { _, w -> w in britishLower })
            section("Dont formes n'ayant servi à aucune règle tardive", { _, w -> w in britishLower && w !in lateWords })
            section("Dont formes appariées seulement par les règles tardives", { _, w -> w in lateWords })
            section("Noms propres (majuscule hors début de phrase)", { i, w -> i > 0 && NAME.matches(w) }, perGroup)
            section("Graphies en -ize admises", { _, w -> WORD.matches(w) && 'z' in w && accepted.preferredOf(w) != null })
            section("Autres graphies admises", { _, w -> WORD.matches(w) && accepted.contains(w) && ('z' !in w || accepted.preferredOf(w) == null) })
            val neutral = all.filter { words -> words.none { it.lowercase(Locale.ROOT) in variantWords } }.take(perGroup)
            identical = 0
            identicalDecisions = 0
            compared = 0
            table("Phrases neutres (${neutral.size} phrases)", measure(neutral, { _, w -> WORD.matches(w) }, compare = true))
            appendLine("Neutres, mots identiques entre US et UK après : espace $identicalDecisions / $compared (${percent(identicalDecisions, compared)}), espace et barre $identical / $compared (${percent(identical, compared)}).").appendLine()
        }

        // Une graphie en -ize fautive doit aller vers -ise.
        var words = 0
        var toIse = 0
        var toIze = 0
        var left = 0
        val ukPredictor = engines[2].second.first
        for ((s, sentence) in halves[1].second.withIndex()) {
            for ((i, word) in sentence.withIndex()) {
                val preferred = accepted.preferredOf(word) ?: continue
                if (word.length < 4 || 'z' !in word || !WORD.matches(word)) continue
                val typed = typo(word, Random(SEED + s * 1000L + i))
                words++
                val context = sentence.take(i).joinToString("") { "$it " }
                when (ukPredictor.predict(context + typed, ukPredictor.initialLanguageState("en"), settings).inserted) {
                    preferred -> toIse++
                    word -> toIze++
                    typed -> left++
                }
            }
        }
        appendLine("## Faute sur une graphie en -ize (moitié B, UK après)").appendLine()
        appendLine("$words mots : forme en -ise ${percent(toIse, words)}, forme en -ize ${percent(toIze, words)}, laissée ${percent(left, words)}, autre ${percent(words - toIse - toIze - left, words)}.").appendLine()
        appendLine("## Chargement (JVM, médiane de 21)").appendLine()
        appendLine("- `en.nglx` : ${medianMillis { lexicon(File(lexicons, "en.nglx")) }}")
        appendLine("- `en-GB.nglx` : ${medianMillis { lexicon(File(lexicons, "en-GB.nglx")) }}")
        appendLine("- tables des graphies (UK seulement) : ${medianMillis { variantsFile.useLines { SpellingVariants.parse(it) }; File(lexicons, "en-GB.accepted.tsv").useLines { AcceptedSpellings.parse(it) } }}")
    }
    report.absoluteFile.parentFile.mkdirs()
    report.writeText(text)
    println(text)
}
