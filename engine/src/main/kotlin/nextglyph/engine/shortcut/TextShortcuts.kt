package nextglyph.engine.shortcut

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale

/**
 * Raccourcis texte définis par l'utilisateur (issue #34) : une abréviation (« @@ », « adr ») que la barre propose de
 * remplacer par un texte complet (e-mail, adresse, formule de politesse).
 *
 * Ce ne sont pas des données apprises : l'utilisateur les saisit lui-même, ils ne dépendent d'aucune frappe passée et
 * ne mémorisent ni séquence ni horodatage. Ils vivent dans leur propre fichier, hors de [nextglyph.engine.learn.LearnedData],
 * pour que « Effacer les données apprises » ne les supprime pas.
 *
 * **Abréviation** : 1 à [MAX_ABBREVIATION] caractères, sans espace ni retour à la ligne ; comparée sans tenir compte de la casse.
 * **Texte** : 1 à [MAX_EXPANSION] caractères, retours à la ligne admis. Au plus [MAX_ENTRIES] raccourcis.
 *
 * Non thread-safe.
 */
class TextShortcuts {

    /** Un raccourci : [abbreviation] telle que saisie, [expansion] son texte complet. */
    data class Shortcut(val abbreviation: String, val expansion: String)

    /** Raccourci reconnu juste avant le curseur ; [typed] est l'abréviation telle qu'elle est écrite dans le champ. */
    data class Match(val typed: String, val expansion: String)

    // Clé : abréviation en minuscules ; l'ordre est celui de l'ajout.
    private val entries = LinkedHashMap<String, Shortcut>()

    /** Change à chaque modification. */
    var revision: Long = 0L
        private set

    val size: Int get() = entries.size

    val isEmpty: Boolean get() = entries.isEmpty()

    /** Les raccourcis, triés par abréviation. */
    fun all(): List<Shortcut> = entries.values.sortedBy { it.abbreviation.lowercase(Locale.ROOT) }

    /**
     * Ajoute ou remplace le raccourci [abbreviation] → [expansion].
     *
     * @return `false` (rien n'est modifié) si l'abréviation ou le texte est invalide, ou si la liste est pleine.
     */
    fun put(abbreviation: String, expansion: String): Boolean {
        val abbr = abbreviation.trim()
        if (!validAbbreviation(abbr) || !validExpansion(expansion)) return false
        val key = key(abbr)
        if (key !in entries && entries.size >= MAX_ENTRIES) return false
        entries[key] = Shortcut(abbr, expansion)
        revision++
        return true
    }

    /** Retire le raccourci [abbreviation] (insensible à la casse). Faux s'il n'existait pas. */
    fun remove(abbreviation: String): Boolean {
        if (entries.remove(key(abbreviation.trim())) == null) return false
        revision++
        return true
    }

    /** Retire tous les raccourcis. */
    fun clear() {
        if (entries.isEmpty()) return
        entries.clear()
        revision++
    }

    /**
     * Le raccourci dont l'abréviation termine [before] (texte qui précède le curseur), ou `null`. L'abréviation doit
     * commencer le texte ou suivre une espace : c'est le dernier mot, au sens des espaces, qui est comparé.
     */
    fun match(before: CharSequence?): Match? {
        if (before.isNullOrEmpty() || entries.isEmpty()) return null
        var start = before.length
        while (start > 0 && !before[start - 1].isWhitespace()) {
            start--
            if (before.length - start > MAX_ABBREVIATION) return null
        }
        if (start == before.length) return null
        val typed = before.substring(start)
        val shortcut = entries[key(typed)] ?: return null
        return Match(typed, shortcut.expansion)
    }

    /** Écrit les raccourcis dans [out] (sans le fermer), au format décrit dans [import]. */
    fun export(out: OutputStream) {
        val text = buildString {
            append(HEADER_PREFIX).append(VERSION).append('\n')
            append("# abréviation<TAB>texte (\\n = retour à la ligne, \\\\ = barre oblique inverse, \\t = tabulation)\n")
            for (shortcut in all()) {
                append(shortcut.abbreviation).append('\t').append(escape(shortcut.expansion)).append('\n')
            }
        }
        out.write(text.toByteArray(Charsets.UTF_8))
        out.flush()
    }

    /**
     * Importe les raccourcis lus dans [input] (sans le fermer) : TSV en UTF-8, une ligne `abréviation<TAB>texte` ; `\n`,
     * `\t` et `\\` dans le texte valent un retour à la ligne, une tabulation et une barre oblique inverse. Lignes vides
     * et commentaires (`#`) ignorés ; une ligne invalide est comptée dans [Report.skipped] sans arrêter la lecture ; une
     * abréviation déjà présente est remplacée. Un en-tête de version inconnue refuse tout le fichier. Ne lève jamais d'exception.
     */
    fun import(input: InputStream): Report {
        val bytes = try {
            readAtMost(input, MAX_IMPORT_BYTES + 1)
        } catch (e: IOException) {
            return Report(0, 0, unsupportedVersion = false, unreadable = true)
        }
        val text = String(bytes, 0, minOf(bytes.size, MAX_IMPORT_BYTES), Charsets.UTF_8).removePrefix(BOM.toString())
        var imported = 0
        var skipped = 0
        for ((index, raw) in text.split('\n').withIndex()) {
            val line = raw.removeSuffix("\r")
            if (line.isBlank()) continue
            if (line.startsWith("#")) {
                if (index == 0 && line.startsWith(HEADER_PREFIX) && line.removePrefix(HEADER_PREFIX).trim() != VERSION.toString()) {
                    return Report(0, 0, unsupportedVersion = true, unreadable = false)
                }
                continue
            }
            val columns = line.split('\t', limit = 2)
            if (columns.size != 2 || !put(columns[0], unescape(columns[1]))) skipped++ else imported++
        }
        return Report(imported, skipped, unsupportedVersion = false, unreadable = false)
    }

    /** Compte rendu d'une importation : lignes prises, lignes ignorées (jamais leur contenu). */
    class Report(val imported: Int, val skipped: Int, val unsupportedVersion: Boolean, val unreadable: Boolean) {
        val isClean: Boolean get() = skipped == 0 && !unsupportedVersion && !unreadable
    }

    companion object {
        const val MAX_ABBREVIATION: Int = 12
        const val MAX_EXPANSION: Int = 500
        const val MAX_ENTRIES: Int = 100
        const val VERSION: Int = 1
        const val MAX_IMPORT_BYTES: Int = 256 * 1024

        private const val HEADER_PREFIX = "# Nextglyph raccourcis texte v"
        private const val BOM = '﻿'

        fun validAbbreviation(value: String): Boolean =
            value.length in 1..MAX_ABBREVIATION && value.none { it.isWhitespace() || it.isISOControl() }

        fun validExpansion(value: String): Boolean =
            value.length in 1..MAX_EXPANSION && value.isNotBlank() && value.none { it.isISOControl() && it != '\n' && it != '\t' }

        private fun key(abbreviation: String): String = abbreviation.lowercase(Locale.ROOT)

        private fun escape(text: String): String =
            text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")

        private fun unescape(text: String): String {
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '\\' && i + 1 < text.length) {
                    when (text[i + 1]) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        '\\' -> out.append('\\')
                        else -> out.append(c).append(text[i + 1])
                    }
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }

        private fun readAtMost(input: InputStream, limit: Int): ByteArray {
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (buffer.size() < limit) {
                val n = input.read(chunk, 0, minOf(chunk.size, limit - buffer.size()))
                if (n < 0) break
                buffer.write(chunk, 0, n)
            }
            return buffer.toByteArray()
        }
    }
}
