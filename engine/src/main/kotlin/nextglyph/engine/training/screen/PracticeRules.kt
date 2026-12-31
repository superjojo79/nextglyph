package nextglyph.engine.training.screen

/** Pourquoi la disposition choisie ne peut pas être travaillée maintenant (spec §5.15, §5.17). */
enum class ExtremeBlock { TALKBACK, LANDSCAPE }

/** Décisions communes aux écrans d'entraînement et de jeux ; l'écran n'en tire que ses textes. */
object PracticeRules {

    /** Le mode extrême ([extreme]) n'existe qu'en portrait et sans TalkBack ; TalkBack est dit en premier. */
    fun extremeBlock(extreme: Boolean, touchExploration: Boolean, landscape: Boolean): ExtremeBlock? = when {
        !extreme -> null
        touchExploration -> ExtremeBlock.TALKBACK
        landscape -> ExtremeBlock.LANDSCAPE
        else -> null
    }
}
