package nextglyph.tools.wordlists

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

/** Accès aux archives téléchargées par `fetchData` (zip, bz2, tar.gz). */
object Archives {

    /** Lit, ligne à ligne (UTF-8), la première entrée du zip dont le nom satisfait [matcher]. */
    fun <T> withZipEntryLines(zip: Path, matcher: (String) -> Boolean, block: (Sequence<String>) -> T): T =
        ZipFile(zip.toFile()).use { file ->
            val entry = file.entries().asSequence().firstOrNull { !it.isDirectory && matcher(it.name) }
                ?: throw WordListException("Aucune entrée attendue dans ${zip.fileName}")
            BufferedReader(InputStreamReader(file.getInputStream(entry), Charsets.UTF_8)).use { block(it.lineSequence()) }
        }

    fun <T> withBzip2Lines(file: Path, block: (Sequence<String>) -> T): T =
        BufferedReader(
            InputStreamReader(BZip2CompressorInputStream(BufferedInputStream(Files.newInputStream(file))), Charsets.UTF_8),
        ).use { block(it.lineSequence()) }

    /** Entrées de fichiers ordinaires d'un `.tar.gz` dont le nom satisfait [matcher], avec leur contenu. */
    fun readTarGz(file: Path, matcher: (String) -> Boolean): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        TarArchiveInputStream(GZIPInputStream(BufferedInputStream(Files.newInputStream(file)))).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                if (entry.isFile && matcher(entry.name)) result[entry.name] = tar.readAllBytes()
            }
        }
        return result
    }
}

/** Fréquences par million de Lexique 4.10 (sous-titres de films), par forme en minuscules. */
data class LexiqueFrequencies(val perMillion: Map<String, Double>, val malformedRows: Int, val zeroFrequencyRows: Int)

object LexiqueReader {

    private const val FORM_COLUMN = "1_Mot"
    private const val FREQUENCY_COLUMN = "11_FreqOrtho"

    /**
     * La fréquence de la forme (`11_FreqOrtho`, par million de mots) est répétée sur chaque
     * ligne de la forme (une par lemme et catégorie) ; on garde le maximum. Une ligne trop
     * courte ou à fréquence illisible est comptée comme mal formée ; une fréquence nulle ou
     * négative est ignorée (comptée à part).
     */
    fun read(lines: Sequence<String>): LexiqueFrequencies {
        val iterator = lines.iterator()
        if (!iterator.hasNext()) throw WordListException("Lexique vide : en-tête absent")
        val header = iterator.next().split('\t').map { it.trim().removePrefix("﻿") }
        val formIndex = header.indexOf(FORM_COLUMN)
        val frequencyIndex = header.indexOf(FREQUENCY_COLUMN)
        if (formIndex < 0 || frequencyIndex < 0) {
            throw WordListException("Lexique : colonnes $FORM_COLUMN et $FREQUENCY_COLUMN attendues dans l'en-tête")
        }
        val needed = maxOf(formIndex, frequencyIndex) + 1
        val result = HashMap<String, Double>()
        var malformed = 0
        var zero = 0
        for (line in iterator) {
            if (line.isBlank()) continue
            val columns = line.split('\t')
            val form = columns.getOrNull(formIndex)?.trim().orEmpty()
            val frequency = columns.getOrNull(frequencyIndex)?.trim()?.toDoubleOrNull()
            when {
                columns.size < needed || form.isEmpty() || frequency == null || frequency.isNaN() -> malformed++
                frequency <= 0.0 -> zero++
                else -> result.merge(canonicalApostrophes(form).lowercase(Locale.ROOT), frequency, ::maxOf)
            }
        }
        return LexiqueFrequencies(result, malformed, zero)
    }
}

/** Formes fléchies du « lexique des formes fléchies » de Dicollecte (MPL-2.0). */
data class DicollecteForms(val forms: Set<String>, val malformedRows: Int)

object DicollecteReader {

    private const val FORM_COLUMN = "Flexion"

    /**
     * Le fichier commence par un préambule (licence, statistiques de corpus), puis une ligne
     * d'en-tête `id<TAB>fid<TAB>Flexion...`, puis une ligne par (forme, lemme, étiquettes).
     */
    fun read(lines: Sequence<String>): DicollecteForms {
        val iterator = lines.iterator()
        var formIndex = -1
        while (iterator.hasNext() && formIndex < 0) {
            val line = iterator.next()
            if (line.startsWith("id\t")) formIndex = line.split('\t').indexOf(FORM_COLUMN)
        }
        if (formIndex < 0) throw WordListException("Lexique Dicollecte : en-tête avec colonne $FORM_COLUMN introuvable")
        val forms = LinkedHashSet<String>()
        var malformed = 0
        for (line in iterator) {
            if (line.isBlank()) continue
            val form = line.split('\t').getOrNull(formIndex)?.trim().orEmpty()
            if (form.isEmpty()) malformed++ else forms += canonicalApostrophes(form)
        }
        return DicollecteForms(forms, malformed)
    }
}

enum class ScowlCategory { WORD, CONTRACTION, ABBREVIATION }

/** Orthographe d'une liste SCOWL : commune (`english-*`), américaine, britannique, britannique en `-ize` (`british_z-*`) ou variante britannique courante (`british_variant_1-*`). */
enum class ScowlDialect { COMMON, AMERICAN, BRITISH, BRITISH_Z, BRITISH_VARIANT }

data class ScowlEntry(val form: String, val level: Int, val category: ScowlCategory, val dialect: ScowlDialect = ScowlDialect.COMMON)

/** [skippedAboveLevel] ne compte pas les listes britanniques (statistiques de `en` inchangées). */
data class ScowlWords(val entries: List<ScowlEntry>, val skippedAboveLevel: Int, val files: Int)

/**
 * Listes SCOWL 2020.12.07 déjà développées (`final/american-words.50`, `final/english-upper.60`...) :
 * le suffixe numérique est le niveau (10 très courant... 95 rare).
 */
object ScowlReader {

    private val FILE_NAME = Regex("(?:^|/)final/(english|american|british|british_z|british_variant_1)-(words|upper|proper-names|contractions|abbreviations)\\.(\\d+)$")

    fun isScowlFile(name: String): Boolean = FILE_NAME.containsMatchIn(name)

    /** Les formes de niveau supérieur à [maxLevel] sont ignorées (comptées). Encodage ISO-8859-1. */
    fun read(files: Map<String, ByteArray>, maxLevel: Int): ScowlWords {
        val entries = ArrayList<ScowlEntry>()
        var skipped = 0
        var used = 0
        for ((name, bytes) in files.entries.sortedBy { it.key }) {
            val match = FILE_NAME.find(name) ?: continue
            used++
            val level = match.groupValues[3].toInt()
            val dialect = when (match.groupValues[1]) {
                "american" -> ScowlDialect.AMERICAN
                "british" -> ScowlDialect.BRITISH
                "british_z" -> ScowlDialect.BRITISH_Z
                "british_variant_1" -> ScowlDialect.BRITISH_VARIANT
                else -> ScowlDialect.COMMON
            }
            val category = when (match.groupValues[2]) {
                "contractions" -> ScowlCategory.CONTRACTION
                "abbreviations" -> ScowlCategory.ABBREVIATION
                else -> ScowlCategory.WORD
            }
            for (raw in String(bytes, Charsets.ISO_8859_1).lineSequence()) {
                val form = raw.trim()
                if (form.isEmpty()) continue
                if (level <= maxLevel) {
                    entries += ScowlEntry(canonicalApostrophes(form), level, category, dialect)
                } else if (dialect == ScowlDialect.COMMON || dialect == ScowlDialect.AMERICAN) {
                    skipped++
                }
            }
        }
        if (used == 0) throw WordListException("Aucune liste SCOWL (final/english-words.NN...) dans l'archive")
        return ScowlWords(entries, skipped, used)
    }
}

/** Sources du vocabulaire espagnol : fichiers de lemmes avec drapeaux et fichier d'affixes de RLA-ES. */
data class RlaEsSource(val affixes: String, val entries: List<String>, val files: Int)

/**
 * Archive `.tar.gz` du dépôt RLA-ES (`sbosio/rla-es`, licence au choix GPL/LGPL/MPL, ici MPL) : le fichier
 * d'affixes `ortografia/afijos/afijos.txt` et les listes de lemmes des dossiers `ortografia/palabras/RAE` et `noRAE`
 * (génériques et par pays, sous `l10n`) et les fichiers `toponimos-*.txt` de `toponimos`, comme `herramientas/make_dict.sh`
 * les assemble pour le dictionnaire général. Les fichiers `.old` et les notices sont ignorés.
 */
object RlaEsReader {

    private val AFFIXES = Regex("(?:^|/)ortografia/afijos/afijos\\.txt$")
    private val WORDS = Regex(
        "(?:^|/)ortografia/palabras/(?:(?:RAE|noRAE)/(?:l10n/[^/]+/)?[^/]+|toponimos/(?:l10n/[^/]+/)?toponimos-[^/]+)\\.txt$",
    )

    fun isRlaEsFile(name: String): Boolean = AFFIXES.containsMatchIn(name) || WORDS.containsMatchIn(name)

    /** @throws WordListException si le fichier d'affixes ou toute liste de lemmes manque. */
    fun read(files: Map<String, ByteArray>): RlaEsSource {
        val affixes = files.entries.firstOrNull { AFFIXES.containsMatchIn(it.key) }
            ?: throw WordListException("RLA-ES : fichier d'affixes ortografia/afijos/afijos.txt absent de l'archive")
        val entries = ArrayList<String>()
        var used = 0
        for ((name, bytes) in files.entries.sortedBy { it.key }) {
            if (!WORDS.containsMatchIn(name)) continue
            used++
            for (raw in String(bytes, Charsets.UTF_8).lineSequence()) {
                val line = stripComment(raw)
                if (line.isNotEmpty()) entries += line
            }
        }
        if (used == 0) throw WordListException("RLA-ES : aucune liste de lemmes (ortografia/palabras/...) dans l'archive")
        return RlaEsSource(String(affixes.value, Charsets.UTF_8), entries, used)
    }

    /** Retire un commentaire (`#` en début de ligne ou après un blanc) et les blancs de bord. */
    internal fun stripComment(line: String): String {
        val trimmed = line.trim().removePrefix("\uFEFF")
        if (trimmed.startsWith("#")) return ""
        val hash = Regex("\\s#").find(trimmed)
        return (if (hash == null) trimmed else trimmed.substring(0, hash.range.first)).trim()
    }
}

/** Liste de mots en clair, un par ligne (OpenTaal : néerlandais, BSD 3-Clause). */
object PlainWordListReader {

    data class Result(val words: List<String>, val blankLines: Int)

    fun read(lines: Sequence<String>): Result {
        val words = ArrayList<String>()
        var blank = 0
        for (raw in lines) {
            val word = canonicalApostrophes(raw.trim().removePrefix("\uFEFF"))
            if (word.isEmpty()) blank++ else words += word
        }
        return Result(words, blank)
    }
}
