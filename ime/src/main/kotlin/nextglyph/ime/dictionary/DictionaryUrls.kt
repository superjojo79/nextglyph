package nextglyph.ime.dictionary

import nextglyph.engine.pack.PackFormat

/**
 * URL stables des paquets de dictionnaires (issue #62, §10.7) : fichiers de la release GitHub fixe `dictionnaires`,
 * remplacés à chaque publication. Partagées par la variante `fdroid` (qui n'ouvre que le paquet dans le navigateur)
 * et la variante `play` (qui lit aussi le manifeste et sa signature).
 */
object DictionaryUrls {
    private const val BASE = "https://github.com/superjojo79/nextglyph/releases/download/dictionnaires/"

    /** Manifeste du paquet de base (`manifest.txt`). */
    const val MANIFEST = BASE + "manifest.txt"

    /** Signature du manifeste (`manifest.sig`). */
    const val SIGNATURE = BASE + "manifest.sig"

    /** Paquet de base complet (`nextglyph-dictionnaires.ngpk`). */
    const val PACK = BASE + "nextglyph-dictionnaires.ngpk"

    /** Manifeste du paquet de [language] (`es-manifest.txt`), ou du paquet de base si [language] est nul. */
    fun manifest(language: String?): String = BASE + PackFormat.manifestFileName(language)

    /** Signature du manifeste du paquet de [language] (`es-manifest.sig`), ou du paquet de base. */
    fun signature(language: String?): String = BASE + PackFormat.signatureFileName(language)

    /** Paquet complet de [language] (`nextglyph-es.ngpk`), ou le paquet de base. */
    fun pack(language: String?): String = BASE + PackFormat.packFileName(language)

    /** `true` si [url] est une URL `https` ; tout autre schéma (http, file, ftp…) est refusé par le téléchargeur. */
    fun isHttps(url: String): Boolean = url.startsWith("https://", ignoreCase = true)
}
