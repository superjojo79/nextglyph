package nextglyph.engine.training

/** Sort d'une touche reçue par un champ d'entraînement ou de jeu. */
enum class HardwareKeyVerdict {
    /** La touche suit son cours. */
    PASS,

    /** Elle écrirait ou modifierait le texte : elle est avalée, et l'écran le dit. */
    REFUSE,

    /** Tabulation : le focus change de vue, rien n'est écrit. */
    MOVE_FOCUS,
}

/**
 * Ce qu'un clavier matériel (Bluetooth, USB) a le droit de faire dans le champ : rien écrire, sinon il contournerait
 * la disposition à l'écran (un record en grille alphabétique se taperait en QWERTY). Le clavier à l'écran, TalkBack
 * et les applications de saisie passent par un périphérique virtuel ; la navigation, le retour et le volume restent
 * libres.
 */
object HardwareKeyboard {

    /**
     * @param virtualDevice la touche vient d'un périphérique virtuel ; `null` si son périphérique est inconnu.
     * @param system touche du système (retour, accueil, volume…).
     * @param producesCharacter la touche produit un caractère.
     * @param control `Ctrl` est enfoncée (raccourci qui peut modifier le texte).
     * @param editing touche sans caractère qui modifie pourtant le texte (effacement).
     */
    fun judge(
        virtualDevice: Boolean?,
        system: Boolean,
        tab: Boolean,
        producesCharacter: Boolean,
        control: Boolean,
        editing: Boolean,
    ): HardwareKeyVerdict = when {
        virtualDevice != false || system -> HardwareKeyVerdict.PASS
        tab -> HardwareKeyVerdict.MOVE_FOCUS
        producesCharacter || control || editing -> HardwareKeyVerdict.REFUSE
        else -> HardwareKeyVerdict.PASS
    }
}
