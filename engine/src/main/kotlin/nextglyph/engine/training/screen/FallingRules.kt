package nextglyph.engine.training.screen

import nextglyph.engine.training.game.GameState

/** Décisions de l'écran « Mots qui tombent » (spec §5.19). */
object FallingRules {

    /** Ni chute quand les animations du système sont coupées, ni sous TalkBack. */
    fun canFall(animationsEnabled: Boolean, touchExploration: Boolean): Boolean = animationsEnabled && !touchExploration

    /** Une partie commencée ne change pas de mode ; une chute arrêtée faute de place ([cramped]) reste arrêtée. */
    fun modeChanged(falling: Boolean, cramped: Boolean, canFall: Boolean): Boolean =
        if (falling) !canFall else !cramped && canFall

    /** La place n'est mesurée qu'une fois le clavier installé : en jeu, ou [settleMs] après le début du décompte. */
    fun settled(state: GameState, countdownMs: Int, fullCountdownMs: Int, settleMs: Int): Boolean =
        state == GameState.RUNNING || (state == GameState.COUNTDOWN && countdownMs <= fullCountdownMs - settleMs)

    /** Vrai s'il faut dire que le clavier est masqué : sans message, le jeu attendrait en silence. */
    fun tellsHiddenKeyboard(resumed: Boolean, keyboardShown: Boolean, state: GameState): Boolean =
        resumed && !keyboardShown && state != GameState.PAUSED && state != GameState.OVER

    /** En paysage, les deux boutons d'une chute sont côte à côte, tant que le texte n'est pas trop agrandi. */
    fun pairsButtons(landscape: Boolean, falling: Boolean, fontScale: Float, maxFontScale: Float): Boolean =
        landscape && falling && fontScale <= maxFontScale
}
