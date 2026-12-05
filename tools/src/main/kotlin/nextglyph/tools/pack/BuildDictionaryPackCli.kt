package nextglyph.tools.pack

import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.pack.PackEntry
import nextglyph.engine.pack.PackException
import nextglyph.engine.pack.PackFormat
import nextglyph.engine.pack.PackKeys
import nextglyph.engine.pack.PackManifest
import nextglyph.engine.pack.PackSpec
import nextglyph.engine.pack.PackSignature
import nextglyph.engine.pack.PackWriter
import nextglyph.engine.pack.PackStore
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.security.PrivateKey
import java.security.PublicKey
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * `buildDictionaryPack --lexicons <dossier> --notice <fichier> --out <dossier> [--version yyyyMMddHHmm] [--language <code>]` :
 * assemble le paquet de dictionnaires signé (spec §10, `docs/PUBLISHING.md`) à partir des fichiers de
 * `:tools:buildLexicons` et du `NOTICE` du dépôt, et écrit dans le dossier de sortie [PACK_NAME],
 * `manifest.txt` et `manifest.sig`.
 *
 * Avec `--language es` (ou `nl`), assemble à la place le paquet de cette langue à partir de `<dossier>/es.nglx` et
 * `es.ngrm` (`:tools:buildLanguageLexicons`) et écrit `nextglyph-es.ngpk`, `es-manifest.txt` et `es-manifest.sig`.
 *
 * La clé privée (PEM PKCS#8) est lue dans la variable d'environnement [KEY_VARIABLE]. Avant de terminer,
 * l'outil vérifie la signature avec les clés de confiance (`PackKeys.TRUSTED`) et installe à blanc le paquet produit
 * (signature, empreintes, chargement des fichiers).
 *
 * Code de sortie : 0 ; 1 en cas d'erreur d'arguments, de clé, de fichier ou de vérification.
 *
 * @param environment valeur d'une variable d'environnement.
 * @param trustedKeys clés de confiance ; l'outil échoue si aucune ne vérifie la signature produite.
 * @param clock instant courant (version par défaut).
 */
class BuildDictionaryPackCli(
    private val environment: (String) -> String? = System::getenv,
    private val trustedKeys: () -> List<PublicKey> = PackKeys::trusted,
    private val clock: () -> Instant = Instant::now,
) {

    fun run(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        val options = try {
            Options.parse(args, DateTimeFormatter.ofPattern(VERSION_PATTERN).withZone(ZoneOffset.UTC).format(clock()))
        } catch (e: IllegalArgumentException) {
            err.println(e.message)
            err.println("Usage : buildDictionaryPack --lexicons <dossier> --notice <fichier> --out <dossier> [--version yyyyMMddHHmm] [--language es|nl]")
            return EXIT_FAILURE
        }
        val pem = environment(KEY_VARIABLE)
        if (pem.isNullOrBlank()) {
            err.println("Clé de signature absente : définir la variable d'environnement $KEY_VARIABLE (PEM PKCS#8, docs/PUBLISHING.md).")
            return EXIT_FAILURE
        }
        return try {
            val key = PackSignature.privateKeyFromPem(pem)
            build(options, key, out)
            EXIT_OK
        } catch (e: IllegalArgumentException) {
            err.println(e.message)
            EXIT_FAILURE
        } catch (e: PackException) {
            err.println("Paquet refusé à la vérification : ${e.message}")
            EXIT_FAILURE
        } catch (e: IOException) {
            err.println("Lecture ou écriture impossible : ${e.message}")
            EXIT_FAILURE
        }
    }

    private fun build(options: Options, key: PrivateKey, out: PrintStream) {
        val spec = options.language?.let(PackSpec::forLanguage) ?: PackSpec.BASE
        val sources = spec.packedFiles.associateWith { name ->
            val file = if (name == PackFormat.NOTICE) options.notice else File(options.lexicons, name)
            require(file.isFile) { "Fichier introuvable : $file." }
            file
        }
        val manifest = PackManifest.create(
            options.version,
            sources.map { (name, file) -> PackEntry.of(name, file) },
        ).serialize(spec)
        val signature = PackSignature.sign(manifest, key)
        val keys = trustedKeys()
        require(PackSignature.verify(manifest, signature, keys)) {
            "La clé de signature ne correspond à aucune clé de PackKeys.TRUSTED : ajouter sa clé publique (docs/PUBLISHING.md)."
        }

        Files.createDirectories(options.out.toPath())
        val pack = File(options.out, packName(options.language))
        pack.outputStream().buffered().use { PackWriter.write(it, manifest, signature, sources, spec) }
        File(options.out, manifestName(options.language)).writeBytes(manifest)
        File(options.out, signatureName(options.language)).writeBytes(signature)

        val scratch = Files.createTempDirectory("nextglyph-pack").toFile()
        try {
            val installed = PackStore(scratch, keys, spec = spec).install(pack.inputStream().buffered())
            out.println("Paquet ${installed.version} : ${pack.length()} octets, ${spec.packedFiles.size} fichiers, vérifié par une installation à blanc.")
        } finally {
            scratch.deleteRecursively()
        }
    }

    private class Options(val lexicons: File, val notice: File, val out: File, val version: Long, val language: String?) {
        companion object {
            fun parse(args: Array<String>, defaultVersion: String): Options {
                val values = HashMap<String, String>()
                var i = 0
                while (i < args.size) {
                    val name = args[i]
                    require(name in setOf("--lexicons", "--notice", "--out", "--version", "--language")) { "Option inconnue : « $name »." }
                    require(i + 1 < args.size) { "Valeur manquante pour $name." }
                    require(values.put(name, args[i + 1]) == null) { "Option répétée : $name." }
                    i += 2
                }
                fun required(name: String) = values[name] ?: throw IllegalArgumentException("Option obligatoire manquante : $name.")
                val version = values["--version"] ?: defaultVersion
                require(VERSION_REGEX.matches(version)) { "Version invalide : « $version » (yyyyMMddHHmm attendu)." }
                val language = values["--language"]
                require(language == null || language in LexiconLanguage.OPTIONAL) {
                    "Langue de paquet invalide : « $language » (${LexiconLanguage.OPTIONAL.joinToString(", ")} attendu)."
                }
                return Options(File(required("--lexicons")), File(required("--notice")), File(required("--out")), version.toLong(), language)
            }
        }
    }

    companion object {
        const val EXIT_OK = 0
        const val EXIT_FAILURE = 1
        const val KEY_VARIABLE = "NEXTGLYPH_PACK_KEY"
        const val PACK_NAME = "nextglyph-dictionnaires" + PackFormat.EXTENSION

        /** Nom du paquet de base, ou du paquet de [language] (`nextglyph-es.ngpk`). */
        fun packName(language: String?): String = if (language == null) PACK_NAME else "nextglyph-$language${PackFormat.EXTENSION}"

        /** Nom du manifeste du paquet de base (`manifest.txt`) ou de [language] (`es-manifest.txt`). */
        fun manifestName(language: String?): String = if (language == null) PackFormat.MANIFEST else "$language-${PackFormat.MANIFEST}"

        /** Nom de la signature du manifeste du paquet de base (`manifest.sig`) ou de [language] (`es-manifest.sig`). */
        fun signatureName(language: String?): String = if (language == null) PackFormat.SIGNATURE else "$language-${PackFormat.SIGNATURE}"
        private const val VERSION_PATTERN = "yyyyMMddHHmm"
        private val VERSION_REGEX = Regex("[0-9]{12}")
    }
}
