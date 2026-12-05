package nextglyph.engine.extreme

/**
 * Grille alphabétique fixe du mode extrême (§5.15, cadrage §2.5) : 3 rangées de 9 cases (`abcdefghi` / `jklmnopqr` /
 * `stuvwxyz'`), chaque lettre gardant toujours sa case. Les coordonnées « en cases » ont pour origine le coin
 * haut gauche de la grille : le centre de la case de la lettre d'index `i` est `(colonne + 0,5 ; rangée + 0,5)`.
 *
 * Les 27 caractères et leur ordre ([CHARS]) sont aussi ceux des masques de lettres actives : le bit `i` d'un masque
 * est le caractère d'index `i`, quelle que soit la disposition affichée (alphabétique ou classique).
 *
 * Utilisée par la simulation `:tools:analyzeExtreme` (X1), qui y mesure l'aire des zones de frappe.
 */
object AlphabeticGrid {
    const val COLUMNS: Int = 9
    const val ROWS: Int = 3
    const val SIZE: Int = COLUMNS * ROWS

    /** Les 27 caractères de la grille, dans l'ordre des cases (rangée par rangée). */
    const val CHARS: String = "abcdefghijklmnopqrstuvwxyz'"

    /** Largeur et hauteur d'une case, en dp (écran de 360 dp, cadrage §2.2). */
    const val CELL_WIDTH_DP: Double = 40.0
    const val CELL_HEIGHT_DP: Double = 38.0

    /** Ensemble actif où les 27 lettres le sont (masque de bits, bit `i` = lettre d'index `i`). */
    const val FULL_MASK: Int = (1 shl SIZE) - 1

    /** Index de [c] dans la grille, ou -1 si [c] n'est pas une case (trait d'union, chiffre...). */
    fun indexOf(c: Char): Int = CHARS.indexOf(c)

    fun column(index: Int): Int = index % COLUMNS

    fun row(index: Int): Int = index / COLUMNS

    /** Abscisse du centre de la case [index], en cases. */
    fun centerX(index: Int): Double = column(index) + 0.5

    /** Ordonnée du centre de la case [index], en cases. */
    fun centerY(index: Int): Double = row(index) + 0.5

    fun isActive(mask: Int, index: Int): Boolean = mask and (1 shl index) != 0
}
