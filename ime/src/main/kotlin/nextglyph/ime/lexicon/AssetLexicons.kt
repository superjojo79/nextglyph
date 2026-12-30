package nextglyph.ime.lexicon

import android.content.res.AssetManager
import nextglyph.engine.lexicon.AcceptedSpellings
import nextglyph.engine.lexicon.EnglishVariant
import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.pack.InstalledPack
import nextglyph.engine.pack.PackFormat
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/**
 * Lexiques embarqués dans l'APK (`assets/fr-lexique.nglx`, `assets/fr-dicollecte.nglx`,
 * `assets/en.nglx`, `assets/en-GB.nglx`, produits par `:tools:buildLexicons`). Ils sont stockés non compressés
 * (`noCompress` dans la configuration Gradle) : chaque fichier est projeté en mémoire (`mmap`) à
 * l'endroit où il se trouve dans l'APK, sans copie ni lecture complète. Les modèles de mot suivant
 * (`assets/fr.ngrm`, `assets/en.ngrm`, #51) sont projetés de la même façon.
 *
 * Source à deux étages (issue #62, §10.7) : si un paquet de dictionnaires est installé ([pack]), ses fichiers
 * sont projetés à la place des assets, langue par langue. Si l'un des fichiers du paquet échoue (absent, tronqué,
 * illisible), toute la langue repart des assets et [onPackFailure] reçoit la langue et l'erreur : le clavier ne reste
 * jamais sans dictionnaire.
 *
 * Langues de paquet (espagnol, néerlandais ; spec §10.8) : absentes de l'APK, elles ne viennent que de leur paquet de
 * langue installé ([languagePacks]). Une langue de paquet sans paquet installé est ignorée par [openAll] et
 * [openNextWords] ; un paquet de langue illisible est signalé à [onPackFailure] et la langue est ignorée, sans
 * toucher aux autres.
 *
 * Variante britannique (issue #81) : avec [englishVariant] = UK, le lexique de `en` est toujours `en-GB.nglx` de
 * l'APK, même si un paquet est installé (la liste de fichiers des paquets, §10.7, est fermée). Le modèle de mot
 * suivant reste `en.ngrm` (du paquet ou de l'APK), vu à travers la table des graphies. Si le lexique ou l'une des tables
 * britanniques est illisible, l'anglais repart tout entier en américain et [onBritishFailure] reçoit l'erreur.
 *
 * @param pack paquet de base installé (`PackStore.current()`), ou `null` pour n'utiliser que les assets.
 * @param languagePacks paquets de langue installés, par code de langue.
 * @param onPackFailure rappel d'un échec de lecture du paquet pour une langue (journalisation).
 * @param englishVariant variante de l'anglais choisie (§10.6).
 * @param onBritishFailure rappel d'un échec de lecture des fichiers britanniques (journalisation).
 */
class AssetLexicons(
    private val assets: AssetManager,
    private val pack: InstalledPack? = null,
    private val languagePacks: Map<String, InstalledPack> = emptyMap(),
    private val onPackFailure: (String, Exception) -> Unit = { _, _ -> },
    private val englishVariant: EnglishVariant = EnglishVariant.US,
    private val onBritishFailure: (Exception) -> Unit = {},
) {

    /** Lexique et table des graphies britanniques, lus ensemble ; `null` si l'un des fichiers est illisible. */
    private val british: British? by lazy { britishOrNull(::loadBritish, onBritishFailure) }

    private class British(val set: LexiconSet, val spellings: SpellingVariants)

    /**
     * Ouvre les fichiers de [language] (`fr` : un par licence) et les fusionne en un [LexiconSet].
     *
     * @throws java.io.IOException si un asset est absent ou compressé.
     * @throws nextglyph.engine.lexicon.LexiconFormatException si un fichier est invalide.
     * @throws IllegalArgumentException si la langue n'a pas de lexique embarqué.
     */
    fun openSet(language: String): LexiconSet {
        return openVariant(language, englishVariant, { british?.set }) { openStandard(language) }
    }

    private fun loadBritish(): British {
        val british = LexiconLanguage.assemble(LexiconLanguage.ENGLISH, listOf(open(LexiconLanguage.BRITISH_ENGLISH_FILE.name)))
        val accepted = assets.open(LexiconLanguage.BRITISH_ACCEPTED).bufferedReader(Charsets.UTF_8).use {
            AcceptedSpellings.parse(it.lineSequence())
        }
        val spellings = assets.open(LexiconLanguage.BRITISH_SPELLINGS).bufferedReader(Charsets.UTF_8).use {
            SpellingVariants.parse(it.lineSequence())
        }
        return British(LexiconSet(british.members, british.caseless, accepted), spellings)
    }

    private fun openStandard(language: String): LexiconSet {
        val names = LexiconLanguage.files(language).map { it.name }
        if (!LexiconLanguage.isEmbedded(language)) {
            val installed = languagePacks[language] ?: throw IOException("Paquet de langue « $language » non installé.")
            return LexiconLanguage.assemble(language, names.map { loadFile(installed.file(it)) })
        }
        return preferPack(
            language,
            pack?.let { installed -> { LexiconLanguage.assemble(language, names.map { loadFile(installed.file(it)) }) } },
            { LexiconLanguage.assemble(language, names.map(::open)) },
            onPackFailure,
        )
    }

    /**
     * Ensembles de lexiques des [languages], dans l'ordre (langues actives, §10.6). Une langue de paquet sans paquet
     * installé, ou dont le paquet est illisible (signalé à [onPackFailure]), est absente du résultat.
     */
    fun openAll(languages: List<String>): Map<String, LexiconSet> =
        openAvailable(languages, languagePacks.keys, ::openSet, onPackFailure)

    /** Table des graphies de l'anglais britannique, lue dans l'APK ; `null` si l'anglais repart en américain. */
    fun britishSpellings(): SpellingVariants? = british?.spellings

    /** Ouvre le fichier d'asset [fileName]. */
    fun open(fileName: String): Lexicon =
        assets.openFd(fileName).use { descriptor ->
            // Le canal et le descripteur sont fermés après la projection ; elle reste valide.
            descriptor.createInputStream().channel.use { channel ->
                load(channel, descriptor.startOffset, descriptor.declaredLength)
            }
        }

    /** Ouvre le fichier d'asset [fileName] comme modèle de mot suivant. */
    fun openNextWord(fileName: String): NgramModel =
        assets.openFd(fileName).use { descriptor ->
            descriptor.createInputStream().channel.use { channel ->
                loadNextWord(channel, descriptor.startOffset, descriptor.declaredLength)
            }
        }

    /**
     * Modèles de mot suivant des [languages] (`fr.ngrm`, `en.ngrm`), du paquet installé s'il se charge, sinon des
     * assets ; ceux des langues de paquet viennent de leur paquet de langue. Un modèle illisible est signalé à [onFailure] et simplement absent du résultat : la prédiction du mot
     * suivant est alors désactivée pour cette langue seule.
     */
    fun openNextWords(languages: List<String>, onFailure: (String, Exception) -> Unit = { _, _ -> }): Map<String, NgramModel> {
        val models = LinkedHashMap<String, NgramModel>()
        for (language in languages) {
            if (!LexiconLanguage.isEmbedded(language) && language !in languagePacks) continue
            try {
                val name = nextWordFileName(language)
                val languagePack = languagePacks[language]
                val model = if (languagePack != null) {
                    loadNextWordFile(languagePack.file(name))
                } else {
                    preferPack(
                        language,
                        pack?.let { installed -> { loadNextWordFile(installed.file(name)) } },
                        { openNextWord(name) },
                        onPackFailure,
                    )
                }
                val spellings = if (usesBritish(language, englishVariant)) britishSpellings() else null
                models[language] = spellings?.let(model::withSpelling) ?: model
            } catch (error: Exception) {
                onFailure(language, error)
            }
        }
        return models
    }

    companion object {
        /** Vrai si [language] s'écrit à la britannique avec la variante [variant]. */
        fun usesBritish(language: String, variant: EnglishVariant): Boolean =
            language == LexiconLanguage.ENGLISH && variant == EnglishVariant.UK

        /**
         * Ouvre [british] pour l'anglais britannique, même si un paquet est installé, sinon [standard] ; [standard] aussi
         * quand [british] ne donne rien.
         */
        fun <T : Any> openVariant(language: String, variant: EnglishVariant, british: () -> T?, standard: () -> T): T =
            (if (usesBritish(language, variant)) british() else null) ?: standard()

        /** Résultat de [load], ou `null` après avoir signalé son erreur à [onFailure]. */
        fun <T : Any> britishOrNull(load: () -> T, onFailure: (Exception) -> Unit): T? =
            try {
                load()
            } catch (error: Exception) {
                onFailure(error)
                null
            }

        /**
         * Ouvre avec [open] chaque langue de [languages] qui est disponible : les langues embarquées toujours (leur échec se
         * propage), les langues de paquet seulement si leur paquet est dans [installed] (leur échec est signalé à
         * [onFailure] et la langue est ignorée). L'ordre de [languages] est conservé.
         */
        fun <T> openAvailable(
            languages: List<String>,
            installed: Set<String>,
            open: (String) -> T,
            onFailure: (String, Exception) -> Unit,
        ): Map<String, T> {
            val opened = LinkedHashMap<String, T>()
            for (language in languages) {
                if (LexiconLanguage.isEmbedded(language)) {
                    opened[language] = open(language)
                } else if (language in installed) {
                    try {
                        opened[language] = open(language)
                    } catch (error: Exception) {
                        onFailure(language, error)
                    }
                }
            }
            return opened
        }

        /** Nom de l'asset du modèle de mot suivant de [language]. */
        fun nextWordFileName(language: String): String = PackFormat.nextWordFileName(language)

        /**
         * Charge depuis [fromPack] s'il est donné ; s'il échoue, signale l'erreur à [onFailure] et charge depuis
         * [fromAssets], dont l'échec se propage.
         */
        fun <T> preferPack(language: String, fromPack: (() -> T)?, fromAssets: () -> T, onFailure: (String, Exception) -> Unit): T {
            if (fromPack != null) {
                try {
                    return fromPack()
                } catch (error: Exception) {
                    onFailure(language, error)
                }
            }
            return fromAssets()
        }

        /** Projette tout le fichier [file] (paquet de dictionnaires) et le charge comme lexique. */
        fun loadFile(file: File): Lexicon =
            RandomAccessFile(file, "r").use { load(it.channel, 0L, it.length()) }

        /** Projette tout le fichier [file] (paquet de dictionnaires) et le charge comme modèle de mot suivant. */
        fun loadNextWordFile(file: File): NgramModel =
            RandomAccessFile(file, "r").use { loadNextWord(it.channel, 0L, it.length()) }

        /** Projette [length] octets de [channel] à partir de [offset] et les charge comme modèle de mot suivant. */
        fun loadNextWord(channel: FileChannel, offset: Long, length: Long): NgramModel =
            NgramModel.load(channel.map(FileChannel.MapMode.READ_ONLY, offset, length))

        /** Projette [length] octets de [channel] à partir de [offset] et les charge comme lexique. */
        fun load(channel: FileChannel, offset: Long, length: Long): Lexicon =
            Lexicon.load(channel.map(FileChannel.MapMode.READ_ONLY, offset, length))
    }
}
