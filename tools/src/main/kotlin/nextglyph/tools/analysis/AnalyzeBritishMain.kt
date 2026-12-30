package nextglyph.tools.analysis

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.PredictionSettings
import nextglyph.tools.wordlists.SentencePartition
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.Locale
import kotlin.random.Random

/*
 * Mesure GB1 (issue #81) : effet de la variante britannique sur des phrases de test à graphie britannique et sur des
 * phrases sans mot propre à une variante, avec le prédicteur et le modèle de mot suivant de l'application.
 * Arguments : dossier des listes, dossier du corpus, dossier des lexiques, rapport, nombre de phrases par groupe.
 */

private const val SEED = 20261230L
private val WORD = Regex("[a-z]+")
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

private fun lexicon(file: File): Lexicon = RandomAccessFile(file, "r").use {
    Lexicon.load(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()))
}

private fun medianMillis(block: () -> Unit): String {
    val times = List(21) { val start = System.nanoTime(); block(); System.nanoTime() - start }.sorted()
    return String.format(Locale.ROOT, "%.2f ms", times[times.size / 2] / 1e6)
}

fun main(args: Array<String>) {
    val (wordlists, corpus, lexicons) = args.take(3).map(::File)
    val report = File(args[3])
    val perGroup = args.getOrNull(4)?.toInt() ?: 1500

    val variantsFile = File(lexicons, "en-GB.variants.tsv")
    val pairs = File(wordlists, "en-GB.variants.tsv").readLines().map { it.split('\t') }.filter { it.size == 2 && it[1].isNotEmpty() }
    val americanOf = pairs.associate { it[1] to it[0] }
    val variantWords = File(wordlists, "en-GB.variants.tsv").readLines().flatMap { it.split('\t') }.filterTo(HashSet()) { it.isNotEmpty() }
    val spellings = variantsFile.useLines { SpellingVariants.parse(it) }

    val ngrams = File(lexicons, "en.ngrm").readBytes()
    val usModel = NgramModel.load(java.nio.ByteBuffer.wrap(ngrams))
    val ukModel = usModel.withSpelling(spellings)
    fun predictor(file: String, model: NgramModel) =
        Predictor(mapOf("en" to LexiconSet(lexicon(File(lexicons, file)))), KeyboardLayouts.QWERTY).also { it.useNgrams(mapOf("en" to model)) }
    val engines = listOf("US" to (predictor("en.nglx", usModel) to usModel), "UK" to (predictor("en-GB.nglx", ukModel) to ukModel))

    val british = ArrayList<List<String>>()
    val neutral = ArrayList<List<String>>()
    var total = 0
    File(corpus, "en-test.txt").readLines().withIndex()
        .sortedBy { SentencePartition.mix(it.index.toLong()) }
        .forEach { (_, line) ->
            total++
            val words = line.split(' ').map { it.trim { c -> !c.isLetter() && c != '\'' } }.filter { it.isNotEmpty() }
            val lower = words.map { it.lowercase(Locale.ROOT) }
            if (lower.any { it in americanOf }) {
                if (british.size < perGroup) british += words
            } else if (lower.none { it in variantWords } && neutral.size < perGroup) {
                neutral += words
            }
        }

    val settings = PredictionSettings()
    var identical = 0
    var identicalDecisions = 0
    var compared = 0
    fun measure(sentences: List<List<String>>, targets: (String) -> Boolean, compare: Boolean): Map<String, Tally> {
        val tallies = engines.associate { it.first to Tally() }
        for ((s, words) in sentences.withIndex()) {
            for ((i, word) in words.withIndex()) {
                if (word.length < 4 || !WORD.matches(word) || !targets(word)) continue
                val before = words.take(i).joinToString("") { "$it " }
                val typed = typo(word, Random(SEED + s * 1000L + i))
                val outcomes = engines.map { (name, engine) ->
                    val (predictor, model) = engine
                    val t = tallies.getValue(name)
                    val state = predictor.initialLanguageState("en")
                    val exact = predictor.predict(before + word, state, settings).inserted
                    val corrected = predictor.predict(before + typed, state, settings).inserted
                    t.words++
                    if (exact == word) t.kept++ else if (exact == americanOf[word]) t.keptAmericanized++
                    when (corrected) {
                        word -> t.fixed++
                        typed -> t.left++
                        americanOf[word] -> t.fixedAmerican++
                        else -> t.other++
                    }
                    var bar = emptyList<String>()
                    if (word.length >= 5) {
                        bar = predictor.predict(before + word.dropLast(2), state, settings).bar.slots.map { it.text }
                        t.completionWords++
                        if (word in bar) t.completed++
                    }
                    if (model.next(words.take(i), 3).any { it.text == word }) t.next++
                    listOf(exact, corrected, bar)
                }
                if (compare) {
                    compared++
                    if (outcomes[0] == outcomes[1]) identical++
                    if (outcomes[0].take(2) == outcomes[1].take(2)) identicalDecisions++
                }
            }
        }
        return tallies
    }

    fun percent(part: Int, whole: Int) = if (whole == 0) "-" else String.format(Locale.ROOT, "%.1f %%", 100.0 * part / whole)
    fun StringBuilder.table(title: String, tallies: Map<String, Tally>) {
        appendLine("## $title").appendLine()
        appendLine("| Mesure | US | UK |").appendLine("|---|---|---|")
        fun row(label: String, value: (Tally) -> String) =
            appendLine("| $label | ${value(tallies.getValue("US"))} | ${value(tallies.getValue("UK"))} |")
        row("Mots mesurés") { it.words.toString() }
        row("Tapé juste, gardé tel quel à l'espace") { percent(it.kept, it.words) }
        row("Tapé juste, remplacé par la graphie américaine") { percent(it.keptAmericanized, it.words) }
        row("Une faute : mot voulu rétabli") { percent(it.fixed, it.words) }
        row("Une faute : changée en la graphie américaine") { percent(it.fixedAmerican, it.words) }
        row("Une faute : laissée telle quelle") { percent(it.left, it.words) }
        row("Une faute : autre mot") { percent(it.other, it.words) }
        row("Mot voulu dans la barre, 2 lettres manquantes") { percent(it.completed, it.completionWords) }
        row("Mot suivant dans les 3 premiers") { percent(it.next, it.words) }
        appendLine()
    }

    val britishTallies = measure(british, { it in americanOf }, compare = false)
    val neutralTallies = measure(neutral, { true }, compare = true)
    val text = buildString {
        appendLine("# Mesure GB1 : variante britannique").appendLine()
        appendLine("Corpus de test anglais : $total phrases ; ${british.size} à graphie britannique, ${neutral.size} neutres.").appendLine()
        table("Mots à graphie britannique", britishTallies)
        table("Phrases neutres (tous les mots d'au moins 4 lettres)", neutralTallies)
        appendLine("Phrases neutres, mots identiques entre US et UK : espace (mot juste et mot fautif) $identicalDecisions / $compared (${percent(identicalDecisions, compared)}), espace et barre $identical / $compared (${percent(identical, compared)}).").appendLine()
        appendLine("## Chargement (JVM, médiane de 21)").appendLine()
        appendLine("- `en.nglx` : ${medianMillis { lexicon(File(lexicons, "en.nglx")) }}")
        appendLine("- `en-GB.nglx` : ${medianMillis { lexicon(File(lexicons, "en-GB.nglx")) }}")
        appendLine("- `en-GB.variants.tsv` (${spellings.javaClass.simpleName}) : ${medianMillis { variantsFile.useLines { SpellingVariants.parse(it) } }}")
    }
    report.absoluteFile.parentFile.mkdirs()
    report.writeText(text)
    println(text)
}
