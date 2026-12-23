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

        /** Langues dont le modèle neuronal n'est pas embarqué : il se télécharge ou s'importe à part (§5.5). */
        val NEURAL_LANGUAGES: List<String> = listOf(LexiconLanguage.SPANISH)

        /**
         * Paquet du modèle neuronal de [language] (`es-lm`). Distinct du paquet de langue : les versions antérieures du
         * clavier refusent tout paquet dont la liste de fichiers change.
         *
         * @throws IllegalArgumentException si [language] n'est pas dans [NEURAL_LANGUAGES].
         */
        fun forNeuralModel(language: String): PackSpec {
            require(language in NEURAL_LANGUAGES) { "Langue sans paquet de modèle neuronal : « $language »." }
            return PackSpec(neuralId(language), listOf(PackFormat.neuralFileName(language)))
        }

        /** Identifiant du paquet de modèle neuronal de [language]. */
        fun neuralId(language: String): String = "$language-lm"

        /** Identifiants des paquets optionnels : langues puis modèles neuronaux. */
        val OPTIONAL_IDS: List<String> = LexiconLanguage.OPTIONAL + NEURAL_LANGUAGES.map(::neuralId)

        /** Paquet optionnel d'identifiant [id] (`es`, `es-lm`). */
        fun optional(id: String): PackSpec =
            NEURAL_LANGUAGES.firstOrNull { neuralId(it) == id }?.let(::forNeuralModel) ?: forLanguage(id)

        /** Spécifications des paquets de langue, dans l'ordre de [LexiconLanguage.OPTIONAL]. */
        val LANGUAGES: List<PackSpec> = LexiconLanguage.OPTIONAL.map(::forLanguage)
    }
}
