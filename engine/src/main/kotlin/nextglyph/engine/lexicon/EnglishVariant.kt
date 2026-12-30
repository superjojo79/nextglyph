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
        /** Régions dont l'anglais s'écrit à l'américaine : États-Unis et territoires, Canada, Philippines. */
        private val AMERICAN_REGIONS = setOf("US", "AS", "GU", "MP", "PR", "UM", "VI", "CA", "PH")

        /** Variante enregistrée sous [code], ou `null` si le réglage n'a pas été choisi (ou est illisible). */
        fun fromCode(code: String?): EnglishVariant? = entries.firstOrNull { it.code == code }

        /**
         * Variante par défaut d'après les locales du système, par ordre de préférence (`en-GB`, `fr_BE`) : celle de la
         * région de la première locale anglaise. Américaine sans locale anglaise, sans région, ou pour une région
         * d'[AMERICAN_REGIONS] ; britannique pour toute autre région (`en-001`, `en-150`, `en-BE`).
         */
        fun fromLocales(localeTags: List<String>): EnglishVariant {
            val english = localeTags.map { it.split('-', '_') }.firstOrNull { it.first().equals("en", ignoreCase = true) }
            // La région (2 lettres ou 3 chiffres) suit la langue, éventuellement après l'écriture (`en-Latn-GB`) ; les
            // extensions (`-u-`) commencent par un singleton.
            val region = english.orEmpty().drop(1).takeWhile { it.length > 1 }
                .firstOrNull { it.length == 2 || (it.length == 3 && it.all(Char::isDigit)) }
                ?.uppercase(java.util.Locale.ROOT)
            return if (region == null || region in AMERICAN_REGIONS) US else UK
        }
    }
}
