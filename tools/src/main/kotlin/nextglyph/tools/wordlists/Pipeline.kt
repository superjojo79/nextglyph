package nextglyph.tools.wordlists

import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.text.TextNormalizer
import nextglyph.tools.data.ManifestException
import nextglyph.tools.data.ManifestParser
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Locale

/** Fichiers sources (téléchargés par `fetchData`) nécessaires à la construction. */
data class WordListInputs(
    val lexiqueZip: Path,
    val dicollecteLexiqueZip: Path,
    val scowlTarGz: Path,
    val tatoebaFr: Path,
    val tatoebaEn: Path,
    /** Abréviations de messagerie du projet (`tools/data/abbreviations-fr.txt`), ou `null`. */
    val abbreviationsFr: Path? = null,
    val abbreviationsEn: Path? = null,
    /** Langues à paquet téléchargeable (espagnol, néerlandais) : leur liste et leur corpus sont écrits à côté de fr et en. */
    val optional: List<OptionalLanguageInputs> = emptyList(),
)

/**
 * Sources d'une langue à paquet téléchargeable : [vocabulary] est l'archive RLA-ES (`.tar.gz`) pour [Language.ES]
 * et la liste de mots OpenTaal pour [Language.NL] ; [tatoeba] l'export des phrases de la langue.
 */
data class OptionalLanguageInputs(val language: Language, val vocabulary: Path, val tatoeba: Path)

/** Part d'un ensemble couverte : [covered] sur [total]. */
data class Coverage(val covered: Int, val total: Int) {
    val percent: Double get() = if (total == 0) 0.0 else 100.0 * covered / total

    fun render(): String = "$covered / $total (" + String.format(Locale.ROOT, "%.2f", percent) + " %)"
}

/** Couverture de la liste (par clés) sur les phrases de test. */
object CoverageAnalysis {

    const val TOP_WORDS: Int = 1000

    data class Result(val topWords: Coverage, val tokens: Coverage, val rejectedTokens: Int)

    /**
     * - `topWords` : parmi les [TOP_WORDS] clés les plus fréquentes du test (égalités : ordre alphabétique),
     *   combien sont dans la liste ;
     * - `tokens` : part des occurrences (clés valides) présentes dans la liste ;
     * - `rejectedTokens` : mots du test écartés par [WordFilter] (hors alphabet...).
     */
    fun compute(test: List<String>, tokenizer: Tokenizer, listKeys: Set<String>): Result {
        val counts = HashMap<String, Int>()
        var rejected = 0
        for (sentence in test) {
            for (token in tokenizer.tokens(sentence)) {
                when (val verdict = WordFilter.check(token)) {
                    is WordFilter.Verdict.Accepted -> counts.merge(verdict.key, 1, Int::plus)
                    is WordFilter.Verdict.Rejected -> rejected++
                }
            }
        }
        val top = counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(TOP_WORDS)
        val topCovered = top.count { it.key in listKeys }
        val tokenTotal = counts.values.sum()
        val tokenCovered = counts.entries.filter { it.key in listKeys }.sumOf { it.value }
        return Result(Coverage(topCovered, top.size), Coverage(tokenCovered, tokenTotal), rejected)
    }
}

data class ListStats(
    val language: Language,
    val entries: Int,
    val distinctKeys: Int,
    val exclusions: Map<String, Int>,
    val counters: Map<String, Int>,
    val trainSentences: Int,
    val testSentences: Int,
    val duplicateSentences: Int,
    val ignoredCorpusLines: Int,
    val coverage: CoverageAnalysis.Result,
    val maxFrequency: Long,
    val minFrequency: Long,
) {
    fun render(): String = buildString {
        appendLine("Liste de mots : ${language.code}")
        appendLine("entrées (formes d'affichage) : $entries")
        appendLine("clés distinctes (TextNormalizer.normalize) : $distinctKeys")
        appendLine("fréquence min / max : $minFrequency / $maxFrequency")
        appendLine("exclusions : ${exclusions.values.sum()}")
        for ((label, count) in exclusions) appendLine("  $label : $count")
        for ((label, count) in counters) appendLine("$label : $count")
        appendLine("phrases d'entraînement : $trainSentences")
        appendLine("phrases de test : $testSentences")
        appendLine("doublons de phrases écartés : $duplicateSentences")
        appendLine("lignes de corpus ignorées (mal formées ou autre langue) : $ignoredCorpusLines")
        appendLine("couverture des ${CoverageAnalysis.TOP_WORDS} mots les plus fréquents du test : ${coverage.topWords.render()}")
        appendLine("couverture des occurrences du test (mots valides) : ${coverage.tokens.render()}")
        appendLine("mots du test hors alphabet (non couverts, non comptés) : ${coverage.rejectedTokens}")
    }
}

/** Orchestration : corpus, listes de mots et statistiques, écrits sous `outputRoot`. */
class WordListPipeline(private val log: (String) -> Unit = {}) {

    /** Contrôle général : aucune forme américaine sans majuscule n'est absente à la fois du lexique britannique et de la table. */
    private fun checkNoAmericanFormLost(scowl: List<ScowlEntry>, british: BritishWordList) {
        val known = british.result.entries.mapTo(HashSet()) { it.display }
        british.variants.mapTo(known) { it.american }
        val lost = scowl.filter { it.dialect == ScowlDialect.AMERICAN && it.form.none(Char::isUpperCase) && it.form !in known }
            .map { it.form }
            .filter { "'" !in it }
        check(lost.isEmpty()) { "Formes américaines absentes du lexique britannique et de la table : ${lost.take(20)}" }
    }

    fun run(inputs: WordListInputs, outputRoot: Path) {
        val corpusDir = outputRoot.resolve("corpus")
        val listDir = outputRoot.resolve("wordlists")
        Files.createDirectories(corpusDir)
        Files.createDirectories(listDir)

        log("Lexique 4.10 et Dicollecte")
        val lexique = Archives.withZipEntryLines(inputs.lexiqueZip, { it.endsWith("/Lexique4.1.tsv") }, LexiqueReader::read)
        val dicollecte = Archives.withZipEntryLines(
            inputs.dicollecteLexiqueZip,
            { it.substringAfterLast('/').let { n -> n.startsWith("lexique-grammalecte") && n.endsWith(".txt") } },
            DicollecteReader::read,
        )
        val abbreviationsFr = inputs.abbreviationsFr?.let(Abbreviations::read).orEmpty()
        val frBuilt = FrenchWordList.build(dicollecte.forms, lexique.perMillion)
        val frResult = frBuilt.copy(
            entries = Abbreviations.merge(frBuilt.entries, abbreviationsFr),
            counters = frBuilt.counters + mapOf("abréviations de messagerie" to abbreviationsFr.size),
        )
        val frCounters = frResult.counters + mapOf(
            "lignes Lexique mal formées" to lexique.malformedRows,
            "lignes Lexique à fréquence nulle" to lexique.zeroFrequencyRows,
            "lignes Dicollecte mal formées" to dicollecte.malformedRows,
        )
        val french = prepareCorpus(inputs.tatoebaFr, Language.FR, corpusDir)
        finish(Language.FR, frResult.copy(counters = frCounters), french, listDir)
        // Listes distribuées : une par licence (fr-lexique, fr-dicollecte), fusionnées par le moteur.
        val split = FrenchWordList.split(dicollecte.forms, lexique.perMillion)
        // Abréviations du projet : Apache-2.0, aussi livrées dans fr-lexique (le projet en détient les droits).
        writeList(listDir.resolve("$FRENCH_LEXIQUE.tsv"), Abbreviations.merge(split.lexique.entries, abbreviationsFr))
        writeList(listDir.resolve("$FRENCH_DICOLLECTE.tsv"), split.dicollecte.entries)
        log("Listes françaises séparées : ${split.lexique.entries.size} formes Lexique, ${split.dicollecte.entries.size} formes Dicollecte")

        log("SCOWL et corpus anglais")
        val scowl = ScowlReader.read(
            Archives.readTarGz(inputs.scowlTarGz, ScowlReader::isScowlFile),
            EnglishWordList.MAX_LEVEL,
        )
        val english = prepareCorpus(inputs.tatoebaEn, Language.EN, corpusDir)
        val counter = TokenCounter()
        val tokenizer = Tokenizer(Language.EN)
        english.split.train.forEach { counter.addSentence(tokenizer.tokens(it)) }
        val abbreviationsEn = inputs.abbreviationsEn?.let(Abbreviations::read).orEmpty()
        val enBuilt = EnglishWordList.build(scowl.entries, counter)
        val enResult = enBuilt.copy(entries = Abbreviations.merge(enBuilt.entries, abbreviationsEn))
        val enCounters = enResult.counters + mapOf(
            "abréviations de messagerie" to abbreviationsEn.size,
            "formes SCOWL au-dessus du niveau ${EnglishWordList.MAX_LEVEL} (ignorées)" to scowl.skippedAboveLevel,
            "mots comptés dans le corpus d'entraînement" to counter.totalTokens.toInt(),
        )
        finish(Language.EN, enResult.copy(counters = enCounters), english, listDir)

        // Variante britannique (issue #81) : mêmes corpus et abréviations, plus la table des graphies.
        val british = EnglishWordList.buildBritish(scowl.entries, counter)
        writeList(listDir.resolve("$BRITISH_ENGLISH.tsv"), Abbreviations.merge(british.result.entries, abbreviationsEn))
        writeLines(listDir.resolve(LexiconLanguage.BRITISH_SPELLINGS), british.spellingLines())
        // La fréquence américaine de chaque graphie admise, pour le choix des accents avec une autre langue (`defenses`).
        val americanFrequencies = enResult.entries.groupingBy { TextNormalizer.normalize(it.display) }.fold(0L) { sum, entry -> sum + entry.frequency }
        writeLines(
            listDir.resolve(LexiconLanguage.BRITISH_ACCEPTED),
            british.accepted.map { "${it.form}\t${it.preferred.orEmpty()}\t${americanFrequencies[TextNormalizer.normalize(it.form)] ?: 0L}" },
        )
        checkNoAmericanFormLost(scowl.entries, british)
        log(
            "Liste britannique : ${british.result.entries.size} formes SCOWL, " +
                "${british.variants.count { it.british != null }} couples de graphies, " +
                "${british.variants.count { it.british == null }} formes américaines sans équivalent, " +
                "${british.accepted.size} graphies admises sans être proposées",
        )

        for (input in inputs.optional) buildOptional(input, corpusDir, listDir)

        log("Corpus mixte")
        val mixed = MixedCorpus.interleave(french.split.test, english.split.test)
        writeLines(corpusDir.resolve("mixed-test.txt"), mixed.sentences)
        writeLines(corpusDir.resolve("mixed-test-languages.txt"), mixed.languages.map { it.code })
    }

    private fun buildOptional(input: OptionalLanguageInputs, corpusDir: Path, listDir: Path) {
        val language = input.language
        log("Vocabulaire ${language.code} : ${input.vocabulary.fileName}")
        val counters = LinkedHashMap<String, Int>()
        val vocabulary: Collection<String> = when (language) {
            Language.ES -> {
                val source = RlaEsReader.read(Archives.readTarGz(input.vocabulary, RlaEsReader::isRlaEsFile))
                val affixes = HunspellAffixes.parse(source.affixes.lineSequence())
                val unknownFlags = LinkedHashMap<Char, Int>()
                val forms = HunspellExpander.expandAll(source.entries.asSequence(), affixes, unknownFlags)
                counters["lemmes RLA-ES"] = source.entries.size
                counters["drapeaux inconnus (ignorés)"] = unknownFlags.values.sum()
                forms
            }
            Language.NL -> {
                val read = Files.newBufferedReader(input.vocabulary, Charsets.UTF_8).use { PlainWordListReader.read(it.lineSequence()) }
                counters["lignes vides OpenTaal"] = read.blankLines
                read.words
            }
            else -> throw WordListException("Langue ${language.code} : pas de source de vocabulaire optionnelle")
        }
        val corpus = prepareCorpus(input.tatoeba, language, corpusDir)
        val counter = TokenCounter()
        val tokenizer = Tokenizer(language)
        corpus.split.train.forEach { counter.addSentence(tokenizer.tokens(it)) }
        val result = CorpusWordList.build(vocabulary, counter)
        val all = result.counters + counters + mapOf("mots comptés dans le corpus d'entraînement" to counter.totalTokens.toInt())
        finish(language, result.copy(counters = all), corpus, listDir)
    }

    private class PreparedCorpus(val split: CorpusSplit, val ignored: Int)

    private fun writeList(path: Path, entries: List<WordEntry>) =
        writeLines(path, sortedForOutput(entries).map { "${it.display}\t${it.frequency}" })

    companion object {
        /** Liste française des formes et fréquences de Lexique 4.10 (CC BY-SA 4.0). */
        const val FRENCH_LEXIQUE: String = "fr-lexique"

        /** Liste française des formes de Dicollecte (MPL-2.0). */
        const val FRENCH_DICOLLECTE: String = "fr-dicollecte"

        /** Liste de l'anglais britannique (étiquette BCP 47). */
        const val BRITISH_ENGLISH: String = "en-GB"
    }

    private fun prepareCorpus(file: Path, language: Language, corpusDir: Path): PreparedCorpus {
        log("Corpus ${language.code} : lecture de ${file.fileName}")
        val read = Archives.withBzip2Lines(file) { TatoebaReader.read(it, language) }
        val split = CorpusSplitter.split(read.sentences)
        writeLines(corpusDir.resolve("${language.code}-train.txt"), split.train)
        writeLines(corpusDir.resolve("${language.code}-test.txt"), split.test)
        return PreparedCorpus(split, read.malformed + read.otherLanguage)
    }

    private fun finish(language: Language, result: WordListResult, corpus: PreparedCorpus, listDir: Path) {
        val sorted = sortedForOutput(result.entries)
        val lines = sorted.map { "${it.display}\t${it.frequency}" }
        writeLines(listDir.resolve("${language.code}.tsv"), lines)
        val keys = sorted.mapTo(HashSet()) { (WordFilter.check(it.display) as WordFilter.Verdict.Accepted).key }
        val stats = ListStats(
            language = language,
            entries = sorted.size,
            distinctKeys = keys.size,
            exclusions = result.exclusions,
            counters = result.counters,
            trainSentences = corpus.split.train.size,
            testSentences = corpus.split.test.size,
            duplicateSentences = corpus.split.duplicates,
            ignoredCorpusLines = corpus.ignored,
            coverage = CoverageAnalysis.compute(corpus.split.test, Tokenizer(language), keys),
            maxFrequency = sorted.firstOrNull()?.frequency ?: 0L,
            minFrequency = sorted.lastOrNull()?.frequency ?: 0L,
        )
        Files.writeString(listDir.resolve("${language.code}-stats.txt"), stats.render())
        log(stats.render())
    }
}

/** Ligne de commande de `:tools:buildWordLists` : `<sources.json> <dossier de données> <dossier de sortie>`. */
object BuildWordListsCli {

    const val EXIT_OK = 0
    const val EXIT_FAILURE = 1
    const val EXIT_USAGE = 2

    private const val LEXIQUE = "lexique-4-10-fr"
    private const val DICOLLECTE_LEXIQUE = "dicollecte-lexique-7-7-fr"
    private const val SCOWL = "scowl-final-lists-2020-12-07-en"
    private const val TATOEBA_FR = "tatoeba-fra-sentences"
    private const val TATOEBA_EN = "tatoeba-eng-sentences"
    private const val RLA_ES = "rla-es-cf67981-es"
    private const val OPENTAAL_NL = "opentaal-wordlist-b250510-nl"
    private const val TATOEBA_ES = "tatoeba-spa-sentences"
    private const val TATOEBA_NL = "tatoeba-nld-sentences"

    private fun abbreviationsFile(manifest: Path, language: String): Path =
        manifest.toAbsolutePath().resolveSibling("abbreviations-$language.txt").also {
            if (!Files.isRegularFile(it)) throw WordListException("Fichier d'abréviations absent : $it")
        }

    fun run(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        if (args.size != 3) {
            err.println("Usage : buildWordLists <sources.json> <dossier de données> <dossier de sortie>")
            return EXIT_USAGE
        }
        val manifest = Paths.get(args[0])
        if (!Files.isRegularFile(manifest)) {
            err.println("Manifeste introuvable : $manifest")
            return EXIT_FAILURE
        }
        return try {
            val fileNames = ManifestParser.parse(Files.readString(manifest)).associate { it.id to it.fileName }
            val dataDir = Paths.get(args[1])
            fun input(id: String): Path {
                val name = fileNames[id] ?: throw WordListException("Source « $id » absente du manifeste")
                return dataDir.resolve(name).also {
                    if (!Files.isRegularFile(it)) throw WordListException("Fichier absent : $it (lancer :tools:fetchData)")
                }
            }
            // Espagnol et néerlandais : construits seulement si leurs quatre fichiers sont dans le manifeste.
            val optional = listOfNotNull(
                optionalInput(Language.ES, RLA_ES, TATOEBA_ES, fileNames, ::input),
                optionalInput(Language.NL, OPENTAAL_NL, TATOEBA_NL, fileNames, ::input),
            )
            // Abréviations versionnées à côté du manifeste : tools/data/abbreviations-<langue>.txt
            val inputs = WordListInputs(
                input(LEXIQUE), input(DICOLLECTE_LEXIQUE), input(SCOWL), input(TATOEBA_FR), input(TATOEBA_EN),
                abbreviationsFile(manifest, "fr"), abbreviationsFile(manifest, "en"), optional,
            )
            WordListPipeline { out.println(it) }.run(inputs, Paths.get(args[2]))
            EXIT_OK
        } catch (e: ManifestException) {
            err.println("Manifeste invalide ($manifest) : ${e.message}")
            EXIT_FAILURE
        } catch (e: WordListException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: IOException) {
            err.println("Lecture ou écriture impossible : ${e.message}")
            EXIT_FAILURE
        }
    }

    private fun optionalInput(
        language: Language,
        vocabularyId: String,
        tatoebaId: String,
        fileNames: Map<String, String>,
        input: (String) -> Path,
    ): OptionalLanguageInputs? =
        if (vocabularyId in fileNames && tatoebaId in fileNames) OptionalLanguageInputs(language, input(vocabularyId), input(tatoebaId)) else null
}
