package nextglyph.engine.extreme

import nextglyph.engine.profile.InputProfile
import nextglyph.engine.profile.ProfileLayout
import nextglyph.engine.profile.ProfileType
import nextglyph.engine.profile.ShortcutBar

/**
 * Où le mode extrême s'applique (§5.15) : seulement dans les champs de prose (texte libre), en portrait et sans
 * TalkBack. Partout ailleurs (mot de passe, code PIN, pavés, e-mail, URL, nom de personne, champs sans suggestions
 * ni validation par espace, paysage, TalkBack actif), le clavier reste le clavier normal.
 */
object ExtremeActivation {

    /**
     * Le champ de profil [profile] est de la prose : profil Texte à disposition compacte, avec suggestions,
     * validation par espace et adaptation, sans barre de raccourcis. L'incognito en fait partie (le mode n'écrit rien).
     */
    fun isProse(profile: InputProfile): Boolean =
        profile.type == ProfileType.TEXT &&
            profile.layout == ProfileLayout.COMPACT &&
            profile.readsText &&
            profile.suggestions &&
            profile.autocommit &&
            profile.adaptation &&
            profile.shortcutBar == ShortcutBar.NONE

    /**
     * Le mode extrême est effectivement actif : le champ le permet ([fieldAllowed], voir [isProse]), l'écran est en
     * portrait et TalkBack ([touchExploration]) est inactif.
     */
    fun isActive(fieldAllowed: Boolean, portrait: Boolean, touchExploration: Boolean): Boolean =
        fieldAllowed && portrait && !touchExploration
}
