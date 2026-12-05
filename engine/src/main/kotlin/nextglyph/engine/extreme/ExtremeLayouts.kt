package nextglyph.engine.extreme

import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyRow
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind

/**
 * Dispositions du mode extrême (§5.15) : trois rangées de lettres (la zone des lettres, où les zones de frappe sont
 * redistribuées) puis une quatrième rangée de fonctions fixe : `?123`, `✦`, espace, `↵`, `⌫` (1,3 + 1,2 + 4,5 + 1,3 + 1,7 = 10 u).
 *
 * - [ExtremeLayoutKind.ALPHABETIC] : `abcdefghi` / `jklmnopqr` / `stuvwxyz'`, neuf cases de 10/9 u.
 * - [ExtremeLayoutKind.CLASSIC] : les lettres de la disposition AZERTY ou QWERTY de l'utilisateur, **à leur place**
 *   (même largeur, même retrait que dans [KeyboardLayouts]) ; les touches de fonction de la rangée de l'espace
 *   passent sur la quatrième rangée, l'apostrophe ferme la rangée 3, et un emplacement vide ([KeyKind.EMPTY]) complète
 *   les rangées plus courtes que 10 u.
 *
 * La case de l'apostrophe est la touche de ponctuation dynamique ([KeyKind.CONTEXT_SIGN]) : son signe suit le mot en
 * cours et son appui long donne les signes courants. Chaque disposition contient exactement une fois les 27 caractères de [AlphabeticGrid.CHARS].
 */
object ExtremeLayouts {

    /** Rangées de lettres. */
    const val LETTER_ROWS: Int = 3

    /** Nombre total de rangées (lettres et fonctions). */
    const val ROWS: Int = 4

    /** Index de la rangée de fonctions. */
    const val FUNCTION_ROW: Int = LETTER_ROWS

    /** Libellé de `✦` en mode magique. */
    const val FREE_LABEL: String = "✦"

    /** Libellé de `✦` quand toutes les lettres sont libres (un mot ou verrouillé). */
    const val FREE_ACTIVE_LABEL: String = "✧"

    private const val APOSTROPHE = '\''
    private const val ROW_ALPHABETIC = 10f / AlphabeticGrid.COLUMNS

    /** Disposition [kind], pour la disposition de lettres [base] de l'utilisateur (sans effet sur l'alphabétique, sauf le [KeyboardLayout.kind]). */
    fun of(kind: ExtremeLayoutKind, base: LayoutKind): KeyboardLayout = when (kind) {
        ExtremeLayoutKind.ALPHABETIC -> alphabetic(base)
        ExtremeLayoutKind.CLASSIC -> classic(base)
    }

    private fun functionRow(): KeyRow = KeyRow(
        listOf(
            Key(KeyKind.SYMBOLS, "?123", 1.3f),
            Key(KeyKind.FREE, FREE_LABEL, 1.2f),
            Key(KeyKind.SPACE, "", 4.5f),
            Key(KeyKind.ENTER, "↵", 1.3f),
            Key(KeyKind.BACKSPACE, "⌫", 1.7f),
        ),
    )

    private fun alphabetic(base: LayoutKind): KeyboardLayout {
        val rows = AlphabeticGrid.CHARS.chunked(AlphabeticGrid.COLUMNS).map { chars ->
            KeyRow(chars.map { if (it == APOSTROPHE) Key.contextSign(ROW_ALPHABETIC) else Key.letter(it, ROW_ALPHABETIC) })
        }
        return KeyboardLayout(base, rows + functionRow())
    }

    private fun classic(base: LayoutKind): KeyboardLayout {
        val source = KeyboardLayouts.of(base)
        val rows = (0 until LETTER_ROWS).map { r ->
            val row = source.rows[r]
            var inset = row.leadingInset
            val keys = ArrayList<Key>()
            for (key in row.keys) {
                when {
                    key.kind == KeyKind.LETTER -> keys += key
                    // Touche de fonction avant les lettres (`?123` du clavier à trois rangées) : la place reste vide.
                    keys.isEmpty() -> inset += key.restWidth
                }
            }
            if (r == LETTER_ROWS - 1) keys += Key.contextSign(keys.last().restWidth)
            val free = KeyboardLayout.ROW_UNITS - inset - keys.sumOf { it.restWidth.toDouble() }.toFloat()
            if (free > KeyboardLayout.ROW_TOLERANCE) keys += Key.empty(free)
            KeyRow(keys, inset)
        }
        return KeyboardLayout(base, rows + functionRow())
    }

    /**
     * Vérifie que [layout] est une disposition du mode extrême : quatre rangées, les 27 caractères une seule fois dans
     * les trois premières, une touche `✦` dans la dernière.
     * @throws IllegalArgumentException sinon.
     */
    internal fun requireExtreme(layout: KeyboardLayout) {
        require(layout.rows.size == ROWS) { "Une disposition extrême a $ROWS rangées (reçu ${layout.rows.size})." }
        val chars = layout.rows.take(LETTER_ROWS).flatMap { it.keys }.filter { it.kind != KeyKind.EMPTY }.map { it.label }
        require(chars.sorted() == AlphabeticGrid.CHARS.map { it.toString() }.sorted()) {
            "Les trois premières rangées doivent porter les ${AlphabeticGrid.SIZE} caractères de la grille, une fois chacun : $chars."
        }
        require(layout.rows[FUNCTION_ROW].keys.any { it.kind == KeyKind.FREE }) { "La rangée de fonctions doit porter la touche ✦." }
    }
}

/**
 * Index à plat des touches de la zone des lettres d'une disposition extrême (rangées 0 à 2, emplacements vides compris),
 * précalculé une fois pour éviter toute allocation à chaque frappe.
 */
internal class ExtremeZone(val layout: KeyboardLayout) {

    init {
        ExtremeLayouts.requireExtreme(layout)
    }

    /** Nombre de touches à plat dans la zone (les emplacements vides en font partie). */
    val size: Int = layout.rows.take(ExtremeLayouts.LETTER_ROWS).sumOf { it.keys.size }

    /** Rangée de chaque touche de la zone. */
    val row: IntArray = IntArray(size)

    /** Index de chaque touche dans sa rangée. */
    val keyIndex: IntArray = IntArray(size)

    /** Index de la touche dans [AlphabeticGrid.CHARS], ou -1 pour un emplacement vide. */
    val grid: IntArray = IntArray(size) { -1 }

    /** Index à plat de la touche de chaque case de la grille. */
    val flatOfGrid: IntArray = IntArray(AlphabeticGrid.SIZE)

    /** Début de chaque rangée dans l'index à plat. */
    private val rowStart: IntArray = IntArray(ExtremeLayouts.LETTER_ROWS + 1)

    init {
        var flat = 0
        for (r in 0 until ExtremeLayouts.LETTER_ROWS) {
            rowStart[r] = flat
            for ((k, key) in layout.rows[r].keys.withIndex()) {
                row[flat] = r
                keyIndex[flat] = k
                if (key.kind != KeyKind.EMPTY) {
                    grid[flat] = AlphabeticGrid.indexOf(key.label[0])
                    flatOfGrid[grid[flat]] = flat
                }
                flat++
            }
        }
        rowStart[ExtremeLayouts.LETTER_ROWS] = flat
    }

    /** Index à plat de la touche [key] de la rangée [row] (rangée de lettres). */
    fun flat(row: Int, key: Int): Int = rowStart[row] + key
}
