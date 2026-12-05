package nextglyph.tools.analysis.extreme

import nextglyph.engine.adapt.AdaptationConfig
import nextglyph.engine.adapt.AdaptedLayout
import nextglyph.engine.adapt.DistributionSource
import nextglyph.engine.adapt.KeyWeightCalculator
import nextglyph.engine.adapt.KeyWeights
import nextglyph.engine.adapt.LayoutSolver
import nextglyph.engine.adapt.TapDecoder
import nextglyph.engine.adapt.TapDecoding
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyRect
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.Distribution
import kotlin.math.hypot
import kotlin.math.sqrt

/** Cible d'un clavier : centre ([x], [y]) et dimensions ([w] × [h]) en dp. */
class Target(val x: Double, val y: Double, val w: Double, val h: Double) {
    /** Largeur effective : côté du carré de même surface. */
    val width: Double get() = effectiveWidth(w, h)

    /** Distance euclidienne au centre de [other], en dp. */
    fun distanceTo(other: Target): Double = hypot(x - other.x, y - other.y)
}

private fun lettersOf(geometry: KeyboardGeometry): Map<Char, KeyRect> = buildMap {
    for (row in geometry.rows) for (rect in row) {
        if (rect.key.kind == KeyKind.LETTER) put(rect.key.label[0], rect)
    }
}

/** Largeur effective d'une touche de [width] × [height] : côté du carré de même surface. */
fun effectiveWidth(width: Double, height: Double): Double = sqrt(width * height)

/**
 * La disposition compacte au repos (spec §5.1, `KeyboardLayouts`), pour une largeur de [WIDTH_DP] dp et des
 * rangées de [ROW_HEIGHT_DP] dp. Sert de référence « AZERTY compact au repos » (ou QWERTY) de la vitesse et du bruit.
 */
class CompactBaseline(kind: LayoutKind) {
    val layout = KeyboardLayouts.of(kind)
    val geometry: KeyboardGeometry = KeyboardGeometry.compute(layout, WIDTH_DP.toFloat(), ROW_HEIGHT_DP.toFloat())

    private val letters: Map<Char, KeyRect> = lettersOf(geometry)

    /** Cible de l'espace (la touche la plus large de la rangée du bas). */
    val space: Target = geometry.rows.flatten().first { it.key.kind == KeyKind.SPACE }.let(::targetOf)

    /** Vrai si [c] est une lettre de la disposition (l'apostrophe n'en est pas une). */
    fun hasLetter(c: Char): Boolean = c in letters

    /** Cible de la lettre [c] ; `null` si elle n'est pas dans la disposition. */
    fun target(c: Char): Target? = letters[c]?.let(::targetOf)

    /** Lettre sous le point ([x], [y]) (dp), ramené dans le clavier ; `null` si c'est une touche de fonction. */
    fun letterAt(x: Double, y: Double): Char? {
        val rect = geometry.keyAt(x.coerceIn(0.0, WIDTH_DP).toFloat(), y.coerceIn(0.0, geometry.height.toDouble()).toFloat())
        return rect?.key?.takeIf { it.kind == KeyKind.LETTER }?.label?.get(0)
    }

    companion object {
        const val WIDTH_DP: Double = 360.0
        const val ROW_HEIGHT_DP: Double = 38.0

        /** Difficulté de Fitts d'une apostrophe sur la disposition compacte, qui n'en a pas sur sa couche des lettres. */
        const val APOSTROPHE_ID: Double = 2.0

        fun targetOf(rect: KeyRect): Target = Target(rect.centerX.toDouble(), rect.centerY.toDouble(), rect.width.toDouble(), rect.height.toDouble())
    }
}

/**
 * Le mode Calme renforcé (réglage par défaut du mode normal) au régime établi : largeurs de touches du solveur
 * (`LayoutSolver`) pour les poids du préfixe (`KeyWeightCalculator`), sans animation, et décodage par le vrai
 * `TapDecoder`. Appeler [prepare] avant [target] ou [decode] : l'état n'est valable que pour le dernier préfixe.
 */
class CalmBaseline(kind: LayoutKind, config: AdaptationConfig = AdaptationConfig()) {
    private val layout = KeyboardLayouts.of(kind)
    private val calculator = KeyWeightCalculator(layout, config)
    private val solver = LayoutSolver(layout, config).also { it.keyboardWidthDp = CompactBaseline.WIDTH_DP.toFloat() }
    private val decoder = TapDecoder(layout, config.decoder)
    private val rest = KeyboardGeometry.compute(layout, CompactBaseline.WIDTH_DP.toFloat(), CompactBaseline.ROW_HEIGHT_DP.toFloat())
    private val weights = KeyWeights(layout)
    private val adapted = AdaptedLayout(layout)
    private val decoding = TapDecoding(layout)
    private var displayed: KeyboardGeometry = rest
    private var letters: Map<Char, KeyRect> = lettersOf(rest)

    /** Calcule la disposition affichée pour [prefix], dont la distribution est [distribution]. */
    fun prepare(prefix: String, distribution: Distribution, source: DistributionSource) {
        calculator.compute(prefix, distribution, source, weights)
        solver.solve(weights, adapted)
        displayed = KeyboardGeometry.compute(
            layout, CompactBaseline.WIDTH_DP.toFloat(), CompactBaseline.ROW_HEIGHT_DP.toFloat(), 0f, adapted.widthsByRow(),
        )
        letters = lettersOf(displayed)
    }

    /** Cible affichée de la lettre [c] pour le dernier préfixe ; `null` si elle n'est pas dans la disposition. */
    fun target(c: Char): Target? = letters[c]?.let(CompactBaseline.Companion::targetOf)

    /** Lettre décodée au point ([x], [y]) (dp) pour le dernier préfixe ; `null` si une touche de fonction est décodée. */
    fun decode(x: Double, y: Double): Char? {
        val px = x.coerceIn(0.0, CompactBaseline.WIDTH_DP).toFloat()
        val py = y.coerceIn(0.0, displayed.height.toDouble()).toFloat()
        if (!decoder.decode(px, py, displayed, rest, weights, decoding)) return null
        return decoding.key?.takeIf { it.kind == KeyKind.LETTER }?.label?.get(0)
    }
}
