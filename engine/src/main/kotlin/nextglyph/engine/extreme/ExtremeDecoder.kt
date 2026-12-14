package nextglyph.engine.extreme

import nextglyph.engine.adapt.DecodedTap
import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.adapt.TapDecoderConfig
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyRect
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayout
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/** Comment un tap du mode extrême a été décodé. */
enum class ExtremeDecision {
    /** Tap sur une touche de la rangée de fonctions (`?123`, `✦`, espace, `↵`, `⌫`) : elle est produite telle quelle. */
    FUNCTION_KEY,

    /** Tap dans le noyau de la case d'une lettre active : cette lettre, quelle que soit la probabilité. */
    CORE,

    /** Lettre active de meilleur score dans le diagramme de Voronoï pondéré. */
    ZONE,
}

/**
 * Résultat d'un décodage du mode extrême (tampon réutilisable, rempli par [ExtremeDecoder.decode]).
 */
class ExtremeDecoding : DecodedTap {

    override var key: Key? = null
        private set

    override var rowIndex: Int = -1
        private set

    override var keyIndex: Int = -1
        private set

    /** Manière dont la touche a été choisie (sans signification si [key] est `null`). */
    var decision: ExtremeDecision = ExtremeDecision.FUNCTION_KEY
        private set

    /** Vrai si la lettre obtenue n'est pas celle de la case touchée : le tap a été redistribué (zone d'une case inactive ou voisine). */
    var redistributed: Boolean = false
        private set

    internal fun clear() {
        key = null
        rowIndex = -1
        keyIndex = -1
        decision = ExtremeDecision.FUNCTION_KEY
        redistributed = false
    }

    internal fun set(rect: KeyRect, decision: ExtremeDecision, redistributed: Boolean) {
        key = rect.key
        rowIndex = rect.rowIndex
        keyIndex = rect.keyIndex
        this.decision = decision
        this.redistributed = redistributed
    }
}

/**
 * Zones réelles de frappe du mode extrême (§5.15, cadrage §2.5, décision D1). Les cases ne bougent jamais ; seules les
 * zones invisibles changent de propriétaire :
 *
 * 1. la rangée de fonctions est fixe : un tap y produit la touche touchée ;
 * 2. **noyau d'ancrage** : un tap dans la fraction centrale [TapDecoderConfig.coreFraction] de la case d'une lettre
 *    active donne cette lettre ;
 * 3. ailleurs dans la zone des lettres, y compris dans les cases inactives et les emplacements vides : la lettre
 *    **active** qui maximise `N(point ; centre de sa case, σ) · max(r, minPrior)^λ`, la formule de `TapDecoder`
 *    restreinte aux lettres actives. En logarithme, c'est un **diagramme de Voronoï pondéré** (diagramme de puissance) :
 *    frontières droites, place proportionnelle à la probabilité, centres fixes. À score égal, la case touchée l'emporte.
 *
 * Une seule lettre active : toute la zone des lettres la produit. Les gaussiennes sont centrées sur les cases, d'écarts
 * types `σ · largeur de la case` et `σ · hauteur de rangée` ; si l'utilisateur a un modèle spatial propre à cette
 * disposition (issue #106, `model` de [decode]), le **centre de la gaussienne** d'une lettre est décalé de son décalage
 * appris. Le noyau d'ancrage (étape 2) reste celui de la case visible, pour qu'un tap au milieu d'une lettre active la
 * donne toujours.
 *
 * Sans allocation ; non thread-safe (aucun état, mais [ExtremeDecoding] est un tampon).
 *
 * @param layout disposition du mode extrême ([ExtremeLayouts]).
 */
class ExtremeDecoder(val layout: KeyboardLayout, val config: TapDecoderConfig = TapDecoderConfig()) {

    private val zone = ExtremeZone(layout)
    private val sign = AlphabeticGrid.indexOf('\'')

    /**
     * Décode le tap au point `(x, y)` (pixels, repère de [geometry]) et écrit le résultat dans [out].
     *
     * @param mask lettres actives (bit `i` = [AlphabeticGrid.CHARS]`[i]`) ; 0, ou un bit hors de la grille, n'est pas
     *   un ensemble valide.
     * @param relative poids relatifs `r(c)` des 27 cases, dans l'ordre de [AlphabeticGrid.CHARS].
     * @param model décalages appris des lettres `a`–`z` pour cette disposition ; l'apostrophe n'est jamais décalée.
     * @return faux si le point est hors du clavier (alors `out.key == null`).
     * @throws IllegalArgumentException si [geometry] ne porte pas sur [layout], si [mask] est invalide ou si [relative] n'a pas 27 cases.
     */
    fun decode(
        x: Float,
        y: Float,
        geometry: KeyboardGeometry,
        mask: Int,
        relative: DoubleArray,
        out: ExtremeDecoding,
        model: TapSpatialModel = TapSpatialModel.NONE,
    ): Boolean {
        require(geometry.layout === layout) { "La géométrie doit porter sur la disposition du décodeur." }
        require(mask != 0 && mask and AlphabeticGrid.FULL_MASK.inv() == 0) { "L'ensemble actif doit contenir au moins une lettre de la grille." }
        require(relative.size == AlphabeticGrid.SIZE) { "Il faut ${AlphabeticGrid.SIZE} poids relatifs (reçu ${relative.size})." }
        out.clear()

        val base = geometry.keyAt(x, y) ?: return false
        if (base.rowIndex >= ExtremeLayouts.LETTER_ROWS) {
            out.set(base, ExtremeDecision.FUNCTION_KEY, redistributed = false)
            return true
        }
        val touched = zone.flat(base.rowIndex, base.keyIndex)
        val touchedGrid = zone.grid[touched]
        val touchedActive = touchedGrid >= 0 && AlphabeticGrid.isActive(mask, touchedGrid)

        val core = config.coreFraction
        if (touchedActive && core > 0f && abs(x - base.centerX) <= core * base.width / 2 && abs(y - base.centerY) <= core * base.height / 2) {
            out.set(base, ExtremeDecision.CORE, redistributed = false)
            return true
        }

        // La touche de ponctuation dynamique ne prend rien à ses voisines : un tap hors de sa case n'écrit jamais un signe.
        val skipSign = touchedGrid != sign && mask != 1 shl sign
        var best = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (i in 0 until zone.size) {
            val g = zone.grid[i]
            if (g < 0 || !AlphabeticGrid.isActive(mask, g) || (skipSign && g == sign)) continue
            val s = score(i, g, x, y, geometry, relative, model)
            if (s > bestScore) {
                bestScore = s
                best = i
            }
        }
        // À score égal, la case sous le doigt l'emporte (comme `TapDecoder`).
        if (touchedActive && score(touched, touchedGrid, x, y, geometry, relative, model) >= bestScore) best = touched
        out.set(geometry.rows[zone.row[best]][zone.keyIndex[best]], ExtremeDecision.ZONE, redistributed = best != touched)
        return true
    }

    /** Logarithme de `N(point ; centre décalé, σ) · max(r, minPrior)^λ` de la touche à plat [flat], de case [grid]. */
    private fun score(flat: Int, grid: Int, x: Float, y: Float, geometry: KeyboardGeometry, relative: DoubleArray, model: TapSpatialModel): Double {
        val rect = geometry.rows[zone.row[flat]][zone.keyIndex[flat]]
        val letter = AlphabeticGrid.CHARS[grid]
        val shiftX = if (letter in 'a'..'z') model.offsetX(letter) * rect.width else 0f
        val shiftY = if (letter in 'a'..'z') model.offsetY(letter) * rect.height else 0f
        val sigma = config.sigma.toDouble()
        val sx = sigma * rect.width
        val sy = sigma * geometry.rowHeight
        val dx = (x - rect.centerX - shiftX) / sx
        val dy = (y - rect.centerY - shiftY) / sy
        val prior = max(relative[grid], config.minPrior.toDouble())
        return -(dx * dx + dy * dy) / 2 - ln(sx * sy) + config.lambda * ln(prior)
    }
}
