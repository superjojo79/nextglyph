package nextglyph.engine.lexicon

/**
 * Variante de l'anglais (réglage « Variante anglaise », issue #81). La langue reste `en` partout (score de langue,
 * dictionnaire personnel, indicateur, modèles) : seul le fichier de lexique change.
 *
 * @property code valeur enregistrée dans les préférences.
 */
enum class EnglishVariant(val code: String) {
    US("us"),
    UK("uk"),
    ;

    companion object {
        /** Régions dont l'anglais s'écrit à la britannique. */
        private val BRITISH_REGIONS = setOf("GB", "IE", "AU", "NZ", "ZA", "IN")

        /** Variante enregistrée sous [code], ou `null` si le réglage n'a pas été choisi (ou est illisible). */
        fun fromCode(code: String?): EnglishVariant? = entries.firstOrNull { it.code == code }

        /**
         * Variante par défaut d'après les locales du système, par ordre de préférence (`en-GB`, `fr_BE`) : la région
         * de la première locale anglaise, sinon l'américain.
         */
        fun fromLocales(localeTags: List<String>): EnglishVariant {
            val english = localeTags.map { it.split('-', '_') }.firstOrNull { it.first().equals("en", ignoreCase = true) }
            // La région suit la langue, éventuellement après l'écriture (`en-Latn-GB`).
            val british = english.orEmpty().drop(1).any { it.uppercase(java.util.Locale.ROOT) in BRITISH_REGIONS }
            return if (british) UK else US
        }
    }
}
