package nextglyph.engine.extreme

import nextglyph.engine.adapt.AdaptedLayout
import nextglyph.engine.adapt.AdaptiveLayoutState
import nextglyph.engine.adapt.DistributionSource
import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.predict.Prudence
import kotlin.math.sqrt

/**
 * Cœur du clavier en mode extrême (§5.15), sur le modèle d'`AdaptiveKeyboard` : relie le préfixe du mot en cours à
 * l'ensemble actif, aux poids des lettres, à l'état gelé/animé de l'image affichée et au décodeur de tap. Les touches ne
 * bougent jamais : l'image ne porte que l'opacité du fond et l'échelle du libellé ; les largeurs sont celles du repos.
 *
 * Cycle d'une frappe : l'application appelle [onPrefix] avec le préfixe du mot en cours (voir `WordPrefix`). L'ensemble
 * actif et les poids sont recalculés aussitôt, **fonction pure du préfixe, de l'état de `✦` et de la Prudence** (aucun
 * historique) : le décodeur s'en sert dès le tap suivant ; l'image cible est proposée à l'état, qui l'applique après le
 * dernier `pointerUp` (ou après une pause en saisie rapide) puis l'anime. La vue appelle [advance] à chaque image.
 *
 * Règles de l'ensemble actif (cadrage §3.12) :
 * - en mode [FreeMode.WORD] ou [FreeMode.LOCKED], sans source de distributions, sans préfixe (`null`) ou pour un préfixe
 *   inconnu : toutes les lettres sont actives, au repos, et le décodage est purement spatial (`λ` sans effet) ;
 * - **position 1** (`""`) : aucune lettre n'est désactivée ; la modulation est atténuée de moitié
 *   ([nextglyph.engine.adapt.AdaptationConfig.wordStartIntensity]) ;
 * - ensuite : le plus petit ensemble de masse `1 − ε` ([ActiveSet], ε lié à la Prudence), plus les lettres protégées
 *   ([ProtectedLetters]) ;
 * - sans aucune probabilité (le mot est fini, rien ne le prolonge) : toutes les lettres sont actives, au repos.
 *
 * Sans allocation après la construction ; non thread-safe : à utiliser depuis le fil de l'interface.
 *
 * @param layout disposition du mode extrême ([ExtremeLayouts.of]).
 */
class ExtremeKeyboard(val layout: KeyboardLayout, val config: ExtremeConfig = ExtremeConfig()) {

    private val zone = ExtremeZone(layout)
    private val decoder = ExtremeDecoder(layout, config.decoder)
    private val state = AdaptiveLayoutState(layout, config.adaptation)
    private val target = AdaptedLayout(layout)
    private val probabilities = DoubleArray(AlphabeticGrid.SIZE)
    private val order = IntArray(AlphabeticGrid.SIZE)
    private val relative = DoubleArray(AlphabeticGrid.SIZE) { 1.0 }
    private var prefix: String? = null
    private var computed = false

    /** Ensemble actif logique (celui du décodage), bit `i` = [AlphabeticGrid.CHARS]`[i]`. */
    var activeMask: Int = AlphabeticGrid.FULL_MASK
        private set

    /** Modèle spatial de la disposition (issue #106, §5.15) lu par le décodeur ; [TapSpatialModel.NONE] sans apprentissage. */
    var spatialModel: TapSpatialModel = TapSpatialModel.NONE

    /** Vrai en position 1 : le mot en cours est vide (aucune lettre n'est filtrée). */
    val isWordStart: Boolean get() = prefix?.isEmpty() == true

    /** Nombre de lettres actives. */
    val activeCount: Int get() = Integer.bitCount(activeMask)

    /** Source des distributions (`InputSession.distribution`, mélange bilingue §10.6), ou `null` : toutes les lettres actives. */
    var source: DistributionSource? = null
        private set

    /** Lettres protégées (dictionnaire personnel, contacts), ou `null`. */
    var protection: ProtectedLetters? = null
        private set

    /** État de `✦` : en dehors du mode magique, toutes les lettres sont actives. */
    var free: FreeMode = FreeMode.MAGIC
        private set

    /** Prudence de la validation, qui fixe ε. */
    var prudence: Prudence = Prudence.NORMAL
        private set

    /** Image à dessiner (opacité du fond et échelle du libellé de chaque touche ; largeurs au repos). */
    val frame: AdaptedLayout get() = state.frame

    /** Nombre de pointeurs posés (l'image est gelée s'il est positif). */
    val pointersDown: Int get() = state.pointersDown

    /** Vrai pendant une animation. */
    val isAnimating: Boolean get() = state.isAnimating

    /** Vrai si une image attend d'être appliquée. */
    val hasPendingUpdate: Boolean get() = state.hasPendingUpdate

    /** Date à partir de laquelle l'image en attente peut être appliquée ([Long.MIN_VALUE] sans attente). */
    val nextUpdateTimeMs: Long get() = state.nextUpdateTimeMs

    /** Nombre de touches à plat de la zone des lettres (emplacements vides compris), pour [zoneKey] et les suivantes. */
    val zoneSize: Int get() = zone.size

    /** Rangée de la touche à plat [i] de la zone des lettres. */
    fun zoneRow(i: Int): Int = zone.row[i]

    /** Index dans sa rangée de la touche à plat [i]. */
    fun zoneKeyIndex(i: Int): Int = zone.keyIndex[i]

    /** Touche à plat [i] de la zone des lettres. */
    fun zoneKey(i: Int): Key = layout.rows[zone.row[i]].keys[zone.keyIndex[i]]

    /** Vrai si la touche à plat [i] est une lettre active (faux pour une lettre inactive ou un emplacement vide). */
    fun isZoneActive(i: Int): Boolean = zone.grid[i] >= 0 && AlphabeticGrid.isActive(activeMask, zone.grid[i])

    /** Vrai si la lettre de la case [row], [key] est active (faux si ce n'est pas une lettre de la zone). */
    fun isActive(row: Int, key: Int): Boolean = row < ExtremeLayouts.LETTER_ROWS && isZoneActive(zone.flat(row, key))

    /**
     * Débordement visuel de la case [row], [key] dans ses voisines inactives, en fraction de case : au plus
     * [ExtremeConfig.overflow] (0,15) pour la lettre qui a le plus grandi, proportionnel à la croissance de son libellé
     * affiché, 0 pour une touche qui ne grandit pas.
     */
    fun overflow(row: Int, key: Int): Float {
        val growth = config.maxLabelGrowth
        if (growth <= 0f) return 0f
        return config.overflow * ((frame.labelScale(row, key) - 1f) / growth).coerceIn(0f, 1f)
    }

    /** Installe (ou retire) la source des distributions et recalcule à [nowMs] ; à rappeler quand elle change de contenu (nouvel état de langue). */
    fun setSource(source: DistributionSource?, nowMs: Long) {
        this.source = source
        invalidate(nowMs)
    }

    /** Installe (ou retire) les lettres protégées et recalcule à [nowMs]. */
    fun setProtection(protection: ProtectedLetters?, nowMs: Long) {
        this.protection = protection
        invalidate(nowMs)
    }

    /** Nouvel état de `✦` ; sans effet s'il n'a pas changé. */
    fun setFree(free: FreeMode, nowMs: Long) {
        if (this.free == free) return
        this.free = free
        invalidate(nowMs)
    }

    /** Nouvelle Prudence (ε) ; sans effet si elle n'a pas changé. */
    fun setPrudence(prudence: Prudence, nowMs: Long) {
        if (this.prudence == prudence) return
        this.prudence = prudence
        invalidate(nowMs)
    }

    /**
     * Le mot en cours a un nouveau préfixe (`""` au début d'un mot, `null` si ce n'est pas un mot). Sans effet si ni le
     * préfixe ni le contexte n'ont changé depuis le dernier appel.
     */
    fun onPrefix(prefix: String?, nowMs: Long) {
        if (computed && prefix == this.prefix) return
        this.prefix = prefix
        invalidate(nowMs)
    }

    /** Nouveau champ : toutes les lettres actives, au repos, immédiatement ; préfixe oublié et `✦` remis en mode magique. */
    fun reset() {
        prefix = null
        free = FreeMode.MAGIC
        activeMask = AlphabeticGrid.FULL_MASK
        relative.fill(1.0)
        state.reset()
        computed = true
    }

    fun pointerDown(nowMs: Long) = state.pointerDown(nowMs)

    fun pointerUp(nowMs: Long) = state.pointerUp(nowMs)

    fun cancelPointers(nowMs: Long) = state.cancelPointers(nowMs)

    /**
     * Fait avancer l'état à [nowMs] ; vrai s'il faut le rappeler plus tard (animation en cours ou image en attente).
     * [animatorDurationScale] : échelle de durée des animations système (§13).
     */
    fun advance(nowMs: Long, animatorDurationScale: Float): Boolean = state.advance(nowMs, animatorDurationScale)

    /**
     * Décode le tap en `(x, y)` : lettre active de la zone de frappe touchée, ou touche de fonction ([ExtremeDecoder]).
     * L'état logique du préfixe courant est toujours utilisé, même si l'image affichée est gelée ou en retard.
     *
     * @param geometry géométrie au repos de [layout] (les touches ne bougent pas).
     * @return faux si le point est hors du clavier.
     */
    fun decode(x: Float, y: Float, geometry: KeyboardGeometry, out: ExtremeDecoding): Boolean =
        decoder.decode(x, y, geometry, activeMask, relative, out, spatialModel)

    private fun invalidate(nowMs: Long) {
        computed = false
        refresh(nowMs)
    }

    private fun refresh(nowMs: Long) {
        if (computed) return
        computed = true
        var modulate = false
        var intensity = 0f
        activeMask = AlphabeticGrid.FULL_MASK
        relative.fill(1.0)
        val source = source
        val prefix = prefix
        if (free == FreeMode.MAGIC && source != null && prefix != null) {
            val distribution = source.distribution(prefix)
            if (!distribution.isUnknownPrefix) {
                ActiveSet.probabilities(distribution, probabilities)
                val top = probabilities.max()
                if (top > 0.0) {
                    for (g in 0 until AlphabeticGrid.SIZE) relative[g] = probabilities[g] / top
                    modulate = true
                    if (prefix.isEmpty()) {
                        intensity = config.adaptation.wordStartIntensity
                    } else {
                        intensity = 1f
                        val mask = ActiveSet.mask(probabilities, config.epsilon(prudence), order) or (protection?.mask(prefix) ?: 0)
                        // La touche de ponctuation dynamique (case de l'apostrophe) n'est jamais désactivée.
                        if (mask != 0) activeMask = (mask or SIGN_BIT) and AlphabeticGrid.FULL_MASK
                    }
                }
            }
        }
        fill(target, modulate, intensity)
        state.submit(target, nowMs)
    }

    private companion object {
        val SIGN_INDEX = AlphabeticGrid.indexOf('\'')
        val SIGN_BIT = 1 shl SIGN_INDEX
    }

    /** Image cible : fond et libellé des lettres actives selon `r`, fond nul et libellé réduit des inactives, repos ailleurs. */
    private fun fill(out: AdaptedLayout, modulate: Boolean, intensity: Float) {
        out.setRest()
        if (!modulate && activeMask == AlphabeticGrid.FULL_MASK) return
        val profile = config.profile
        val adaptation = config.adaptation
        for (i in 0 until zone.size) {
            val g = zone.grid[i]
            // La touche de ponctuation dynamique garde son aspect de repos.
            if (g < 0 || g == SIGN_INDEX) continue
            // Les rangées de lettres viennent en premier : l'index à plat de la zone est celui de l'image.
            if (!AlphabeticGrid.isActive(activeMask, g)) {
                out.opacities[i] = 0f
                out.labelScales[i] = config.inactiveLabelScale
            } else if (modulate) {
                val s = sqrt(relative[g]).toFloat()
                val base = adaptation.opacityBase + adaptation.opacitySlope * s
                val opacity = 1f - profile.opacityStrength * intensity * (1f - base)
                out.opacities[i] = opacity
                out.labelScales[i] = 1f + profile.labelStrength * intensity * (config.labelGrowthBase + config.labelGrowthSlope * s)
            }
        }
    }
}
