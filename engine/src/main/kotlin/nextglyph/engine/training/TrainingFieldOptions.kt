package nextglyph.engine.training

import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.profile.InputProfile

/** Disposition travaillée pendant l'entraînement (issue #107). */
enum class TrainingDisposition(val storedName: String, val extremeKind: ExtremeLayoutKind?) {
    /** Clavier normal AZERTY ou QWERTY. */
    NORMAL("normal", null),

    /** Mode extrême, lettres à leur place (§5.15). */
    EXTREME_CLASSIC("extreme_classic", ExtremeLayoutKind.CLASSIC),

    /** Mode extrême, grille alphabétique (§5.15). */
    EXTREME_ALPHABETIC("extreme_alphabetic", ExtremeLayoutKind.ALPHABETIC),
    ;

    /**
     * Vrai si le clavier affiche bien cette disposition : [displayed] est la disposition extrême à l'écran, `null`
     * pour le clavier normal. TalkBack ou le paysage font revenir le clavier normal (§5.15) : la frappe ne doit alors
     * pas être comptée pour le mode extrême.
     */
    fun isShownBy(displayed: ExtremeLayoutKind?): Boolean = displayed == extremeKind

    companion object {
        fun of(storedName: String?): TrainingDisposition? = entries.firstOrNull { it.storedName == storedName }
    }
}

/**
 * Options privées d'un champ d'entraînement ou de jeu (`EditorInfo.privateImeOptions`, issues #107 à #110) : la
 * disposition et la langue que le clavier force **dans ce seul champ**, sans modifier les réglages, et le droit ou non
 * de publier les frappes pour la calibration.
 *
 * @property language code de la langue à verrouiller (`fr`, `en`, `es`, `nl`).
 * @property calibrate vrai pour l'entraînement ; **faux pour les jeux**, dont la frappe sous pression n'alimente
 *   jamais le modèle.
 */
data class TrainingFieldOptions(val disposition: TrainingDisposition, val language: String, val calibrate: Boolean) {

    init {
        require(LANGUAGE.matches(language)) { "Code de langue invalide : « $language »." }
    }

    /** Faux quand la langue de la séance a été retirée des réglages : la séance doit alors s'arrêter. */
    fun isOffered(activeLanguages: List<String>): Boolean = language in activeLanguages

    /** Valeur à donner à `privateImeOptions`. */
    fun encode(): String =
        "$PREFIX;$DISPOSITION=${disposition.storedName};$LANGUAGE_KEY=$language;$CALIBRATION=${if (calibrate) ON else OFF}"

    companion object {
        private const val PREFIX = "nextglyph.training:v1"
        private const val DISPOSITION = "disposition"
        private const val LANGUAGE_KEY = "language"
        private const val CALIBRATION = "calibration"
        private const val ON = "on"
        private const val OFF = "off"
        private val LANGUAGE = Regex("[a-z]{2,3}")

        /**
         * Lit [privateImeOptions] d'un champ du paquet [fieldPackage]. `null` (champ ordinaire) si le champ
         * n'appartient pas à l'application [ownPackage] — aucune autre application ne peut rien déclencher — ou si la
         * valeur n'est pas exactement celle d'[encode].
         */
        fun parse(privateImeOptions: String?, fieldPackage: String?, ownPackage: String): TrainingFieldOptions? {
            if (ownPackage.isEmpty() || fieldPackage != ownPackage) return null
            val parts = privateImeOptions?.split(';') ?: return null
            if (parts.size != 4 || parts[0] != PREFIX) return null
            val disposition = TrainingDisposition.of(value(parts[1], DISPOSITION)) ?: return null
            val language = value(parts[2], LANGUAGE_KEY)?.takeIf { LANGUAGE.matches(it) } ?: return null
            val calibrate = when (value(parts[3], CALIBRATION)) {
                ON -> true
                OFF -> false
                else -> return null
            }
            return TrainingFieldOptions(disposition, language, calibrate)
        }

        /**
         * Décision du service pour un champ qui s'ouvre : les options ne valent que si le champ est du paquet
         * [ownPackage] **et** que l'application qui l'affiche a l'identité Unix [ownUid] ([callerUid], `null` sans
         * liaison). Le nom de paquet est déclaré par l'appelant ; l'identité Unix, elle, vient du système.
         */
        fun accept(privateImeOptions: String?, fieldPackage: String?, callerUid: Int?, ownPackage: String, ownUid: Int): TrainingFieldOptions? =
            if (callerUid == ownUid) parse(privateImeOptions, fieldPackage, ownPackage) else null

        private fun value(part: String, key: String): String? = if (part.startsWith("$key=")) part.substring(key.length + 1) else null
    }
}

/**
 * Profil de la session dans un champ d'entraînement : la frappe est celle du vrai clavier (adaptation, filtrage du
 * mode extrême), mais **rien n'est corrigé, complété ni proposé** (la mesure serait faussée) et **rien n'est appris ni
 * compté** (dictionnaire, refus, signes, modèle spatial, statistiques, carte de frappe : tout est fermé par
 * l'incognito). La disposition, elle, se choisit avec le profil d'origine.
 */
fun InputProfile.forTraining(): InputProfile =
    copy(suggestions = false, autocommit = false, learning = false, incognito = true, contactsPriority = false)
