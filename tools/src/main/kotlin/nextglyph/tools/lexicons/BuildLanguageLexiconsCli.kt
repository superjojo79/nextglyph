package nextglyph.tools.lexicons

import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.ngram.NgramPruning
import nextglyph.tools.ngrams.BuildNgramsCli
import nextglyph.tools.ngrams.NgramTrainer
import nextglyph.tools.wordlists.Language
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Paths

/**
 * `buildLanguageLexicons <listes> <corpus> <sortie>` : construit, pour chaque langue de paquet
 * (`LexiconLanguage.OPTIONAL` : `es`, `nl`) dont `<listes>/<langue>.tsv` existe, `<sortie>/<langue>.nglx` et
 * `<sortie>/<langue>.ngrm`, avec leurs rapports. Ces fichiers ne vont jamais dans l'APK : ils alimentent les
 * paquets de langue (`buildDictionaryPack --language`). Aucune liste présente : rien à faire, code 0.
 *
 * Les budgets sont plus larges que ceux de l'APK (8 Mio de lexique et 5 Mio de modèle par langue) : un paquet se
 * télécharge à la demande.
 */
class BuildLanguageLexiconsCli(
    private val lexiconBudget: Long = LANGUAGE_LEXICON_BUDGET_BYTES,
    private val ngramBudget: Long = LANGUAGE_NGRAM_BUDGET_BYTES,
    private val maxPrefixes: Int = BuildLexiconsCli.MAX_PREFIXES,
    private val pruning: NgramPruning = NgramTrainer.DEFAULT_PRUNING,
    private val nanoTime: () -> Long = System::nanoTime,
) {

    fun run(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        if (args.size != 3) {
            err.println("Usage : buildLanguageLexicons <dossier des listes> <dossier du corpus> <dossier de sortie>")
            return EXIT_FAILURE
        }
        val wordlists = Paths.get(args[0])
        val present = LexiconLanguage.OPTIONAL.filter { Files.isRegularFile(wordlists.resolve("$it.tsv")) }
        if (present.isEmpty()) {
            out.println("Aucune liste de langue de paquet dans $wordlists : rien à construire.")
            return EXIT_OK
        }
        val lexicons = BuildLexiconsCli(present, lexiconBudget, maxPrefixes, nanoTime).run(args, out, err)
        val languages = present.map { code -> Language.entries.first { it.code == code } }
        val ngrams = BuildNgramsCli(languages, ngramBudget, pruning, nanoTime).run(args, out, err)
        return maxOf(lexicons, ngrams)
    }

    companion object {
        const val EXIT_OK = 0
        const val EXIT_FAILURE = 1

        /** Budget de lexique d'une langue de paquet : 24 Mio (l'espagnol développé compte plus de 700 000 formes). */
        const val LANGUAGE_LEXICON_BUDGET_BYTES: Long = 24L * 1024 * 1024

        /** Budget de modèle de mot suivant d'une langue de paquet : 12 Mio. */
        const val LANGUAGE_NGRAM_BUDGET_BYTES: Long = 12L * 1024 * 1024
    }
}
