package nextglyph.tools.training

import nextglyph.tools.data.ManifestException
import nextglyph.tools.data.ManifestParser
import nextglyph.tools.wordlists.Archives
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Sentence
import nextglyph.tools.wordlists.TatoebaReader
import nextglyph.tools.wordlists.WordFilter
import nextglyph.tools.wordlists.WordListException
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Erreur de construction des phrases d'entraînement. */
class TrainingPhrasesException(message: String) : Exception(message)

/**
 * Ligne de commande de `:tools:buildTrainingPhrases` :
 * `<sources.json> <dossier de données> <dossier des listes de mots> <dossier de sortie>`.
 *
 * Pour chaque langue (fr, en, es, nl) : lit l'export Tatoeba déjà géré par le projet, dédoublonne,
 * écarte les phrases exclues à la main, filtre ([PhraseRules]), puis sélectionne
 * [PhraseRules.PHRASES_PER_LANGUAGE] phrases par couverture gloutonne des lettres rares et des
 * paires voisines des grilles AZERTY, QWERTY et alphabétique. Le fichier
 * `<dossier de sortie>/<langue>.tsv` reçoit une ligne `identifiant<TAB>phrase` par phrase, dans
 * l'ordre de sélection ; le rapport de couverture (après 10, 50 et 200 phrases) part sur la sortie.
 */
object BuildTrainingPhrasesCli {

    const val EXIT_OK = 0
    const val EXIT_FAILURE = 1
    const val EXIT_USAGE = 2

    private val LANGUAGES = listOf(Language.FR, Language.EN, Language.ES, Language.NL)

    private val TATOEBA_SOURCE_IDS = mapOf(
        Language.FR to "tatoeba-fra-sentences",
        Language.EN to "tatoeba-eng-sentences",
        Language.ES to "tatoeba-spa-sentences",
        Language.NL to "tatoeba-nld-sentences",
    )

    /** Paliers du rapport de couverture. */
    val REPORT_STEPS: List<Int> = listOf(10, 50, PhraseRules.PHRASES_PER_LANGUAGE)

    fun run(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        if (args.size != 4) {
            err.println("Usage : buildTrainingPhrases <sources.json> <dossier de données> <dossier des listes de mots> <dossier de sortie>")
            return EXIT_USAGE
        }
        val manifest = Paths.get(args[0])
        if (!Files.isRegularFile(manifest)) {
            err.println("Manifeste introuvable : $manifest")
            return EXIT_FAILURE
        }
        return try {
            val fileNames = ManifestParser.parse(Files.readString(manifest, Charsets.UTF_8)).associate { it.id to it.fileName }
            val dataDir = Paths.get(args[1])
            val wordlistsDir = Paths.get(args[2])
            val outputDir = Paths.get(args[3])
            val grids = TrainingGrids.all()
            val indexes = grids.map { PairIndex.of(it) }
            val selections = LinkedHashMap<Language, List<CandidatePhrase>>()
            for (language in LANGUAGES) {
                val sourceId = TATOEBA_SOURCE_IDS.getValue(language)
                val name = fileNames[sourceId] ?: throw TrainingPhrasesException("Source « $sourceId » absente du manifeste")
                val tatoebaFile = dataDir.resolve(name)
                if (!Files.isRegularFile(tatoebaFile)) throw TrainingPhrasesException("Fichier absent : $tatoebaFile (lancer :tools:fetchData)")
                val wordKeys = readWordKeys(wordlistsDir.resolve("${language.code}.tsv"))
                out.println("Langue ${language.code} : lecture de $name")
                val pool = loadPool(tatoebaFile, language, wordKeys, indexes, out)
                if (pool.size < PhraseRules.PHRASES_PER_LANGUAGE) {
                    throw TrainingPhrasesException(
                        "Langue ${language.code} : ${pool.size} phrases candidates, ${PhraseRules.PHRASES_PER_LANGUAGE} requises.",
                    )
                }
                val selected = GreedySelector(indexes, pool).select(PhraseRules.PHRASES_PER_LANGUAGE)
                writeTsv(outputDir.resolve("${language.code}.tsv"), selected)
                out.println("Langue ${language.code} : ${selected.size} phrases écrites (bassin : ${pool.size})")
                selections[language] = selected
            }
            printReport(out, grids, indexes, selections)
            EXIT_OK
        } catch (e: ManifestException) {
            err.println("Manifeste invalide ($manifest) : ${e.message}")
            EXIT_FAILURE
        } catch (e: TrainingPhrasesException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: WordListException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: IOException) {
            err.println("Lecture ou écriture impossible : ${e.message}")
            EXIT_FAILURE
        }
    }

    /**
     * Bassin de candidats : dédoublonnage par texte (le plus petit identifiant gagne), phrases
     * exclues à la main écartées, puis filtres de [PhraseRules].
     */
    internal fun loadPool(
        tatoebaFile: Path,
        language: Language,
        wordKeys: Set<String>,
        indexes: List<PairIndex>,
        out: PrintStream,
    ): List<CandidatePhrase> {
        val read = Archives.withBzip2Lines(tatoebaFile) { TatoebaReader.read(it, language) }
        val byText = LinkedHashMap<String, Sentence>()
        for (sentence in read.sentences.sortedBy { it.id }) {
            byText.putIfAbsent(PhraseRules.clean(sentence.text), sentence)
        }
        val excludedManually = byText.values.count { ExcludedSentences.isExcluded(language, it.id) }
        val rejections = HashMap<PhraseRules.Rejection, Int>()
        val pool = ArrayList<CandidatePhrase>()
        for (sentence in byText.values) {
            if (ExcludedSentences.isExcluded(language, sentence.id)) continue
            when (val verdict = PhraseRules.check(sentence.text, language, wordKeys)) {
                is PhraseRules.Verdict.Accepted -> pool += CandidatePhrase(sentence.id, PhraseRules.clean(sentence.text), indexes)
                is PhraseRules.Verdict.Rejected -> rejections.merge(verdict.reason, 1, Int::plus)
            }
        }
        val details = PhraseRules.Rejection.entries.joinToString(", ") { "${it.label} : ${rejections[it] ?: 0}" }
        out.println(
            "  ${read.sentences.size} phrases lues, ${byText.size} distinctes, $excludedManually exclues à la main, " +
                "${pool.size} candidates ($details)",
        )
        return pool
    }

    /** Clés de la liste de mots d'une langue (`<code>.tsv` produit par `:tools:buildWordLists`). */
    internal fun readWordKeys(file: Path): Set<String> {
        if (!Files.isRegularFile(file)) {
            throw TrainingPhrasesException("Liste de mots absente : $file (lancer :tools:buildWordLists)")
        }
        val keys = HashSet<String>()
        Files.newBufferedReader(file, Charsets.UTF_8).use { reader ->
            for (line in reader.lineSequence()) {
                if (line.isBlank()) continue
                when (val verdict = WordFilter.check(line.substringBefore('\t'))) {
                    is WordFilter.Verdict.Accepted -> keys += verdict.key
                    is WordFilter.Verdict.Rejected -> {}
                }
            }
        }
        if (keys.isEmpty()) throw TrainingPhrasesException("Liste de mots vide : $file")
        return keys
    }

    /** Écrit le fichier `<langue>.tsv` : UTF-8, fins de ligne LF, sans en-tête, dans l'ordre de sélection. */
    internal fun writeTsv(path: Path, selection: List<CandidatePhrase>) {
        path.parent?.let(Files::createDirectories)
        Files.newBufferedWriter(path, Charsets.UTF_8).use { writer ->
            for (phrase in selection) {
                writer.write(phrase.id.toString())
                writer.write('\t'.code)
                writer.write(phrase.text)
                writer.write('\n'.code)
            }
        }
    }

    /** Rapport de couverture : lettres a-z, puis paires voisines par langue et par grille. */
    internal fun printReport(out: PrintStream, grids: List<NamedGrid>, indexes: List<PairIndex>, selections: Map<Language, List<CandidatePhrase>>) {
        val header = REPORT_STEPS.joinToString(" | ") { "$it phrases" }
        val rule = REPORT_STEPS.joinToString(" | ") { "---" }
        out.println()
        out.println("Couverture des lettres a-z (sur 26) :")
        out.println("| langue | $header |")
        out.println("|---| $rule |")
        for ((language, selection) in selections) {
            val counts = REPORT_STEPS.joinToString(" | ") { "${SelectionCoverage.letters(selection, it)}/26" }
            out.println("| ${language.code} | $counts |")
        }
        out.println()
        out.println("Paires de lettres voisines couvertes (sur le total de la grille) :")
        out.println("| langue | grille | $header |")
        out.println("|---|---| $rule |")
        for ((language, selection) in selections) {
            for ((index, grid) in grids.withIndex()) {
                val counts = REPORT_STEPS.joinToString(" | ") { "${SelectionCoverage.pairs(selection, index, it)}/${indexes[index].size}" }
                out.println("| ${language.code} | ${grid.name} | $counts |")
            }
        }
    }
}
