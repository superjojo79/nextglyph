package nextglyph.tools.analysis.extreme

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.min

/**
 * Grille alphabétique fixe du mode extrême (cadrage §2.5) et ensemble actif `V(p)` (cadrage §3.12) : la logique pure
 * vit dans le moteur ([nextglyph.engine.extreme]), partagée avec le clavier ; la simulation s'y appuie sans la dupliquer.
 */
typealias ExtremeGrid = nextglyph.engine.extreme.AlphabeticGrid

typealias ActiveSet = nextglyph.engine.extreme.ActiveSet

/**
 * Paramètres du décodage des zones de frappe : ceux de `TapDecoderConfig` (σ, λ, plancher de `r`, noyau).
 *
 * @property sigma écart type de la gaussienne, en fraction de case.
 * @property lambda exposant de la probabilité.
 * @property minPrior plancher de `r(c)` dans l'a priori.
 * @property coreFraction part centrale (largeur et hauteur) de la case d'une lettre active qui lui est garantie.
 * @property resolution échantillons par case et par axe pour mesurer l'aire des zones.
 */
data class ZoneConfig(
    val sigma: Double = 0.35,
    val lambda: Double = 0.6,
    val minPrior: Double = 0.05,
    val coreFraction: Double = 0.5,
    val resolution: Int = 8,
) {
    init {
        require(sigma > 0.0 && sigma.isFinite()) { "σ doit être strictement positif : $sigma." }
        require(lambda >= 0.0 && lambda.isFinite()) { "λ doit être positif ou nul : $lambda." }
        require(minPrior > 0.0 && minPrior <= 1.0) { "Le plancher de l'a priori doit être dans ]0 ; 1] : $minPrior." }
        require(coreFraction in 0.0..1.0) { "Le noyau doit être dans [0 ; 1] : $coreFraction." }
        require(resolution >= 1) { "La résolution doit être au moins 1 : $resolution." }
    }
}

/**
 * Zones réelles de frappe (cadrage §2.5, D1) : un tap dans le noyau de la case d'une lettre active donne cette
 * lettre ; ailleurs, la lettre active qui maximise `N(point ; centre de sa case, σ) × max(r, minPrior)^λ`, soit,
 * en logarithme, un diagramme de Voronoï pondéré (diagramme de puissance). À score égal, la case touchée l'emporte,
 * sinon la première lettre de la grille. La case de la ponctuation (`'`) ne reçoit que les taps de sa propre case.
 */
class ZoneDecoder(val config: ZoneConfig = ZoneConfig()) {

    private val sign = ExtremeGrid.indexOf('\'')

    private val inverseTwoSigmaSquared = 1.0 / (2.0 * config.sigma * config.sigma)

    /** Terme `λ · ln max(r, minPrior)` de chaque lettre active (les autres restent à 0). */
    private fun priors(mask: Int, relative: DoubleArray): DoubleArray {
        require(relative.size == ExtremeGrid.SIZE) { "Il faut ${ExtremeGrid.SIZE} poids relatifs (reçu ${relative.size})." }
        val terms = DoubleArray(ExtremeGrid.SIZE)
        for (c in 0 until ExtremeGrid.SIZE) {
            if (ExtremeGrid.isActive(mask, c)) terms[c] = config.lambda * ln(maxOf(relative[c], config.minPrior))
        }
        return terms
    }

    private fun requireMask(mask: Int) =
        require(mask != 0 && mask and ExtremeGrid.FULL_MASK.inv() == 0) {
            "L'ensemble actif doit contenir au moins une lettre de la grille."
        }

    /**
     * Lettre (index) qui reçoit le tap au point ([x], [y]) en cases ; un point hors de la grille est ramené au bord.
     *
     * @param mask ensemble actif, non vide.
     * @param relative poids relatifs `r(c)` des 27 cases.
     */
    fun owner(x: Double, y: Double, mask: Int, relative: DoubleArray): Int {
        requireMask(mask)
        return ownerWith(x, y, mask, priors(mask, relative))
    }

    private fun score(c: Int, px: Double, py: Double, priors: DoubleArray): Double {
        val dx = px - ExtremeGrid.centerX(c)
        val dy = py - ExtremeGrid.centerY(c)
        return -(dx * dx + dy * dy) * inverseTwoSigmaSquared + priors[c]
    }

    private fun ownerWith(x: Double, y: Double, mask: Int, priors: DoubleArray): Int {
        val px = x.coerceIn(0.0, ExtremeGrid.COLUMNS.toDouble())
        val py = y.coerceIn(0.0, ExtremeGrid.ROWS.toDouble())
        val touched = min(py.toInt(), ExtremeGrid.ROWS - 1) * ExtremeGrid.COLUMNS + min(px.toInt(), ExtremeGrid.COLUMNS - 1)
        val touchedActive = ExtremeGrid.isActive(mask, touched)
        val half = config.coreFraction / 2.0
        if (touchedActive && half > 0.0 && abs(px - ExtremeGrid.centerX(touched)) <= half && abs(py - ExtremeGrid.centerY(touched)) <= half) {
            return touched
        }
        var best = -1
        var bestScore = Double.NEGATIVE_INFINITY
        val skipSign = touched != sign && mask != 1 shl sign
        for (c in 0 until ExtremeGrid.SIZE) {
            if (!ExtremeGrid.isActive(mask, c) || (skipSign && c == sign)) continue
            val s = score(c, px, py, priors)
            if (s > bestScore) {
                bestScore = s
                best = c
            }
        }
        // À score égal, la case sous le doigt l'emporte (comme `TapDecoder`).
        return if (touchedActive && score(touched, px, py, priors) >= bestScore) touched else best
    }

    /** Tables des points d'échantillonnage (construites à la première mesure d'aire). */
    private class Samples(val count: Int, val scores: DoubleArray, val core: IntArray, val touched: IntArray)

    private val samples: Samples by lazy {
        val r = config.resolution
        val count = ExtremeGrid.COLUMNS * r * ExtremeGrid.ROWS * r
        val scores = DoubleArray(count * ExtremeGrid.SIZE)
        val core = IntArray(count) { -1 }
        val touched = IntArray(count)
        val half = config.coreFraction / 2.0
        var p = 0
        for (iy in 0 until ExtremeGrid.ROWS * r) {
            for (ix in 0 until ExtremeGrid.COLUMNS * r) {
                val x = (ix + 0.5) / r
                val y = (iy + 0.5) / r
                val t = min(y.toInt(), ExtremeGrid.ROWS - 1) * ExtremeGrid.COLUMNS + min(x.toInt(), ExtremeGrid.COLUMNS - 1)
                touched[p] = t
                if (half > 0.0 && abs(x - ExtremeGrid.centerX(t)) <= half && abs(y - ExtremeGrid.centerY(t)) <= half) core[p] = t
                for (c in 0 until ExtremeGrid.SIZE) {
                    val dx = x - ExtremeGrid.centerX(c)
                    val dy = y - ExtremeGrid.centerY(c)
                    scores[p * ExtremeGrid.SIZE + c] = -(dx * dx + dy * dy) * inverseTwoSigmaSquared
                }
                p++
            }
        }
        Samples(count, scores, core, touched)
    }

    /** Aire de la zone de chaque lettre, en cases (0 pour une lettre inactive) ; la somme vaut [ExtremeGrid.SIZE]. */
    fun areas(mask: Int, relative: DoubleArray): DoubleArray {
        requireMask(mask)
        val terms = priors(mask, relative)
        val active = (0 until ExtremeGrid.SIZE).filter { ExtremeGrid.isActive(mask, it) }.toIntArray()
        val table = samples
        val counts = IntArray(ExtremeGrid.SIZE)
        for (p in 0 until table.count) {
            val fixed = table.core[p]
            if (fixed >= 0 && ExtremeGrid.isActive(mask, fixed)) {
                counts[fixed]++
                continue
            }
            val base = p * ExtremeGrid.SIZE
            var best = -1
            var bestScore = Double.NEGATIVE_INFINITY
            val skipSign = table.touched[p] != sign && mask != 1 shl sign
            for (c in active) {
                if (skipSign && c == sign) continue
                val s = table.scores[base + c] + terms[c]
                if (s > bestScore) {
                    bestScore = s
                    best = c
                }
            }
            val t = table.touched[p]
            if (ExtremeGrid.isActive(mask, t) && table.scores[base + t] + terms[t] >= bestScore) best = t
            counts[best]++
        }
        val r = config.resolution
        return DoubleArray(ExtremeGrid.SIZE) { counts[it].toDouble() / (r * r) }
    }
}
