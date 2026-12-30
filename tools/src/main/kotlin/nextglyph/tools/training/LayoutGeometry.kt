package nextglyph.tools.training

import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import java.util.TreeSet

/**
 * Géométrie des grilles de lettres, tirée du moteur et jamais recopiée : les rectangles des touches
 * viennent de [KeyboardLayouts] (AZERTY, QWERTY) et de [ExtremeLayouts] (grille alphabétique du mode
 * extrême), en unités de largeur de touche (`restWidth`).
 */
object LayoutGeometry {

    /** Tolérance sur les positions (les largeurs sont des flottants, en unités). */
    const val EPSILON: Double = 1e-4

    /** Une touche lettre et son rectangle `[start, end[` en abscisse, dans la rangée [row]. */
    data class PlacedKey(val letter: Char, val row: Int, val start: Double, val end: Double)

    /**
     * Touches lettre `a`-`z` des trois premières rangées (la rangée de fonctions du mode extrême et
     * la case d'apostrophe n'en font pas partie : la couverture ne porte que sur les lettres).
     */
    fun letterKeys(layout: KeyboardLayout): List<PlacedKey> {
        val placed = ArrayList<PlacedKey>()
        val letterRows = layout.rows.take(ExtremeLayouts.LETTER_ROWS)
        for ((row, keyRow) in letterRows.withIndex()) {
            var x = keyRow.leadingInset.toDouble()
            for (key in keyRow.keys) {
                val width = key.restWidth.toDouble()
                if (key.kind == KeyKind.LETTER && key.label.length == 1 && key.label[0] in 'a'..'z') {
                    placed += PlacedKey(key.label[0], row, x, x + width)
                }
                x += width
            }
        }
        return placed
    }

    /**
     * Paires de lettres voisines (non ordonnées, triées, sans doublon) : deux touches lettres sont
     * voisines si elles sont jointives dans la même rangée, ou si elles sont dans deux rangées
     * adjacentes et que leurs rectangles se recouvrent de façon strictement positive (un simple
     * contact d'angle ne compte pas). La même règle s'applique aux trois grilles.
     */
    fun neighborPairs(layout: KeyboardLayout): List<Pair<Char, Char>> {
        val keys = letterKeys(layout)
        val pairs = TreeSet<String>()
        for (i in keys.indices) {
            for (j in i + 1 until keys.size) {
                val a = keys[i]
                val b = keys[j]
                if (a.row == b.row) {
                    if (Math.abs(a.end - b.start) < EPSILON || Math.abs(b.end - a.start) < EPSILON) {
                        pairs += pairKey(a.letter, b.letter)
                    }
                } else if (Math.abs(a.row - b.row) == 1) {
                    val overlap = minOf(a.end, b.end) - maxOf(a.start, b.start)
                    if (overlap > EPSILON) pairs += pairKey(a.letter, b.letter)
                }
            }
        }
        return pairs.map { Pair(it[0], it[1]) }
    }

    /** Clé de tri d'une paire : les deux lettres en ordre alphabétique. */
    private fun pairKey(a: Char, b: Char): String = if (a < b) "$a$b" else "$b$a"
}

/** Une grille nommée, avec ses paires de lettres voisines. */
data class NamedGrid(val name: String, val pairs: List<Pair<Char, Char>>)

/** Les trois grilles servies par la sélection : AZERTY, QWERTY et alphabétique du mode extrême. */
object TrainingGrids {

    const val AZERTY: String = "azerty"
    const val QWERTY: String = "qwerty"
    const val ALPHABETIC: String = "alphabetique"

    fun all(): List<NamedGrid> = listOf(
        NamedGrid(AZERTY, LayoutGeometry.neighborPairs(KeyboardLayouts.AZERTY)),
        NamedGrid(QWERTY, LayoutGeometry.neighborPairs(KeyboardLayouts.QWERTY)),
        NamedGrid(ALPHABETIC, LayoutGeometry.neighborPairs(ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY))),
    )
}
