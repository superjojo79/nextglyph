package nextglyph.engine.extreme

import nextglyph.engine.adapt.AdaptationConfig
import nextglyph.engine.adapt.ModeProfile
import nextglyph.engine.adapt.TapDecoderConfig
import nextglyph.engine.predict.Prudence

/**
 * Paramètres du mode extrême (§5.15). Le rendu reprend ceux de Calme renforcé ([AdaptationConfig.calmReinforced],
 * animation, saisie rapide) et le décodage ceux de [TapDecoderConfig] (σ, λ, plancher de `r`, noyau) : seuls ε, la
 * croissance du libellé et le débordement visuel sont propres au mode.
 *
 * Formules d'une lettre active de poids relatif `r` (`s = sqrt(r)`, `k` l'intensité : 1, ou
 * [AdaptationConfig.wordStartIntensity] en position 1) :
 *
 * ```
 * opacité    = 1 − profil.opacityStrength · k · (1 − (opacityBase + opacitySlope · s))
 * libellé    = 1 + profil.labelStrength · k · (labelGrowthBase + labelGrowthSlope · s)
 * débordement = overflow · (libellé − 1) / libellé maximal
 * ```
 *
 * Une lettre inactive n'a pas de fond (opacité 0) et un libellé à [inactiveLabelScale].
 *
 * @property adaptation réglages de l'adaptation dont le mode reprend le profil de Calme renforcé, l'animation, le
 *   plafond « faible » de débordement et le décodeur.
 * @property epsilonCautious ε de la Prudence « Prudente » : masse de probabilité que l'on accepte de désactiver. **0,01 %.**
 * @property epsilonNormal ε de la Prudence « Normale ». **0,02 %.**
 * @property epsilonBold ε de la Prudence « Audacieuse ». **0,05 %.**
 * @property labelGrowthBase croissance du libellé d'une lettre active de poids nul. **Valeur du prototype : 0,3.**
 * @property labelGrowthSlope croissance supplémentaire de la lettre la plus probable. **Valeur du prototype : 0,4.**
 * @property inactiveLabelScale échelle du libellé d'une lettre inactive. **Valeur du prototype : 0,9.**
 */
data class ExtremeConfig(
    val adaptation: AdaptationConfig = AdaptationConfig(),
    val epsilonCautious: Double = 0.0001,
    val epsilonNormal: Double = 0.0002,
    val epsilonBold: Double = 0.0005,
    val labelGrowthBase: Float = 0.3f,
    val labelGrowthSlope: Float = 0.4f,
    val inactiveLabelScale: Float = 0.9f,
) {
    init {
        require(epsilonCautious >= 0.0 && epsilonCautious <= epsilonNormal && epsilonNormal <= epsilonBold && epsilonBold < 1.0) {
            "Les ε doivent vérifier 0 ≤ prudente ≤ normale ≤ audacieuse < 1 : $epsilonCautious, $epsilonNormal, $epsilonBold."
        }
        require(labelGrowthBase >= 0f && labelGrowthBase < Float.POSITIVE_INFINITY) { "labelGrowthBase doit être positif ou nul : $labelGrowthBase." }
        require(labelGrowthSlope >= 0f && labelGrowthSlope < Float.POSITIVE_INFINITY) { "labelGrowthSlope doit être positif ou nul : $labelGrowthSlope." }
        require(inactiveLabelScale > 0f && inactiveLabelScale <= 1f) { "inactiveLabelScale doit être dans ]0, 1] : $inactiveLabelScale." }
    }

    /** Intensités d'opacité et de libellé des lettres actives : celles de Calme renforcé. */
    val profile: ModeProfile get() = adaptation.calmReinforced

    /** Décodeur de tap : σ, λ, plancher de `r` et noyau de `TapDecoder`. */
    val decoder: TapDecoderConfig get() = adaptation.decoder

    /** Débordement visuel maximal dans les cases inactives voisines, en fraction de case : le plafond de Calme renforcé (0,15). */
    val overflow: Float get() = adaptation.calmReinforcedDisplacement

    /** Croissance maximale du libellé (celle d'une lettre de poids 1 à pleine intensité), pour normaliser le débordement. */
    val maxLabelGrowth: Float get() = profile.labelStrength * (labelGrowthBase + labelGrowthSlope)

    /** ε lié à la Prudence de la validation (§5.15) : 0,01 %, 0,02 % ou 0,05 %. */
    fun epsilon(prudence: Prudence): Double = when (prudence) {
        Prudence.CAUTIOUS -> epsilonCautious
        Prudence.NORMAL -> epsilonNormal
        Prudence.BOLD -> epsilonBold
    }
}
