package nextglyph.engine.glide

import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardGeometry

/** Centres des touches d'une disposition, en unités de touche ; [apostrophe] si la disposition en a une touche. */
class GlideLayout(private val centres: Map<Char, Point>) {

    init {
        val missing = ('a'..'z').filter { it !in centres }
        require(missing.isEmpty()) { "Touches absentes de la disposition : ${missing.joinToString("")}." }
    }

    private val letters = Array(LETTERS) { centres.getValue('a' + it) }

    /** Les centres de `a` à `z`, dans cet ordre. */
    val letterCentres: List<Point> = letters.toList()

    val apostrophe: Point? = centres['\'']

    /** Centre de la lettre d'indice [index] (0 pour `a`). */
    fun centre(index: Int): Point = letters[index]

    /** Chemin idéal de [key] : les centres de ses lettres (apostrophes et traits d'union ignorés, doublons fusionnés). */
    fun path(key: String): List<Point> = keysOf(key).map { centre(it) }

    companion object {
        const val LETTERS: Int = 26

        /** Indices des touches parcourues pour [key] : lettres seules, lettres répétées fusionnées. */
        fun keysOf(key: String): List<Int> {
            val result = ArrayList<Int>()
            for (c in key) {
                if (c !in 'a'..'z') continue
                if (result.lastOrNull() != c - 'a') result += c - 'a'
            }
            return result
        }

        /**
         * Disposition des lettres affichées par [geometry], en unités de touche ([converter]), ou `null` s'il manque une
         * lettre de `a` à `z`.
         */
        fun of(geometry: KeyboardGeometry): GlideLayout? {
            val toUnits = converter(geometry)
            val centres = HashMap<Char, Point>()
            for (rect in geometry.rows.flatten()) {
                val letter = letterOf(rect.key.kind, rect.key.label) ?: continue
                centres.getOrPut(letter) { toUnits(rect.centerX, rect.centerY) }
            }
            return if (centres.size == LETTERS) GlideLayout(centres) else null
        }

        /**
         * Conversion d'un point en pixels de [geometry] en unités de touche : `x` en largeurs de touche (10 sur la largeur),
         * `y` à 1,2 par rangée, compté depuis la première rangée de lettres (celle de `a` ou `q`, la plus haute). La même
         * conversion sert au tracé et aux centres.
         */
        fun converter(geometry: KeyboardGeometry): (Float, Float) -> Point {
            val top = lettersTop(geometry)
            return { px, py ->
                Point(
                    px.toDouble() / geometry.width * COLUMNS,
                    (py.toDouble() - top + geometry.rowGap / 2.0) / (geometry.rowHeight + geometry.rowGap) * ROW_UNITS,
                )
            }
        }

        private fun letterOf(kind: KeyKind, label: String): Char? =
            label.singleOrNull()?.takeIf { kind == KeyKind.LETTER && it in 'a'..'z' }

        private fun lettersTop(geometry: KeyboardGeometry): Float = geometry.rows.flatten()
            .filter { letterOf(it.key.kind, it.key.label).let { c -> c == 'a' || c == 'q' } }
            .minOfOrNull { it.top } ?: 0f

        private const val COLUMNS = 10.0

        /** Hauteur d'une rangée en unités de touche. */
        internal const val ROW_UNITS = 1.2
    }
}
