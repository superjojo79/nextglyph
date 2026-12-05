package nextglyph.engine.pack

import nextglyph.engine.lexicon.LexiconLanguage

/**
 * Contenu attendu d'un paquet `.ngpk` : le paquet de base (français et anglais, [BASE]) ou le paquet d'une
 * langue optionnelle ([forLanguage] : espagnol, néerlandais). Un paquet n'est accepté que par le magasin
 * qui a la même spécification : un paquet de langue ne peut pas remplacer le paquet de base, ni l'inverse.
 *
 * @property id identifiant stable (`base`, `es`...), repris dans les noms de dossier et de fichier.
 * @property dataFiles fichiers de données (lexiques `.nglx` puis modèles de mot suivant `.ngrm`).
 */
class PackSpec private constructor(val id: String, val dataFiles: List<String>) {

    /** Fichiers que le manifeste liste, dans l'ordre du manifeste et de l'archive : les données puis [PackFormat.NOTICE]. */
    val packedFiles: List<String> = dataFiles + PackFormat.NOTICE

    override fun equals(other: Any?): Boolean = other is PackSpec && other.id == id && other.dataFiles == dataFiles

    override fun hashCode(): Int = 31 * id.hashCode() + dataFiles.hashCode()

    override fun toString(): String = "PackSpec($id)"

    companion object {
        /** Paquet de base : lexiques et modèles du français et de l'anglais. */
        val BASE: PackSpec = PackSpec("base", PackFormat.DATA_FILES)

        /**
         * Paquet de la langue optionnelle [language] : son lexique et son modèle de mot suivant.
         *
         * @throws IllegalArgumentException si [language] n'est pas dans [LexiconLanguage.OPTIONAL].
         */
        fun forLanguage(language: String): PackSpec {
            require(language in LexiconLanguage.OPTIONAL) { "Langue sans paquet de langue : « $language »." }
            return PackSpec(language, LexiconLanguage.files(language).map { it.name } + PackFormat.nextWordFileName(language))
        }

        /** Spécifications des paquets de langue, dans l'ordre de [LexiconLanguage.OPTIONAL]. */
        val LANGUAGES: List<PackSpec> = LexiconLanguage.OPTIONAL.map(::forLanguage)
    }
}
