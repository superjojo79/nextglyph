package nextglyph.tools.analysis.nc4

import nextglyph.engine.session.SessionTarget

/**
 * Champ de saisie minimal pour rejouer une phrase dans une vraie `InputSession` : texte, curseur en fin de texte et
 * région de composition, comme un `EditText` où l'on n'écrit qu'à la fin. Les mises à jour de sélection de chaque lot
 * d'édition sont gardées jusqu'à [deliver].
 */
internal class MeasureEditor : SessionTarget {

    private val buffer = StringBuilder()
    private var composeStart = -1
    private var depth = 0
    private val updates = ArrayDeque<IntArray>()

    /** Texte du champ. */
    val text: String get() = buffer.toString()

    /** Texte en composition (le mot en cours), vide s'il n'y en a pas. */
    val composing: String get() = if (composeStart < 0) "" else buffer.substring(composeStart)

    /** Longueur du texte, donc position du curseur. */
    val length: Int get() = buffer.length

    /** Vide le champ. */
    fun clear() {
        buffer.setLength(0)
        composeStart = -1
        updates.clear()
    }

    override fun textBeforeCursor(length: Int): CharSequence = buffer.substring(maxOf(0, buffer.length - length))

    override fun textAfterCursor(length: Int): CharSequence = ""

    override fun beginBatchEdit() {
        depth++
    }

    override fun endBatchEdit() {
        depth--
        if (depth == 0) updates.addLast(intArrayOf(buffer.length, composeStart, if (composeStart < 0) -1 else buffer.length))
    }

    override fun setComposingText(text: String) {
        val start = if (composeStart >= 0) composeStart else buffer.length
        buffer.setLength(start)
        buffer.append(text)
        composeStart = if (text.isEmpty()) -1 else start
    }

    override fun setComposingRegion(start: Int, end: Int) {
        composeStart = start
    }

    override fun finishComposingText() {
        composeStart = -1
    }

    override fun commitText(text: String) {
        if (composeStart >= 0) buffer.setLength(composeStart)
        buffer.append(text)
        composeStart = -1
    }

    override fun deleteBefore(length: Int) {
        buffer.setLength(maxOf(0, buffer.length - length))
        if (composeStart > buffer.length) composeStart = -1
    }

    override fun sendBackspaceKey() = deleteBefore(1)

    override fun performEditorAction(actionId: Int) = Unit

    override fun sendEnterKey() = Unit

    /** Livre les mises à jour de sélection en attente (curseur, début et fin de la composition), comme `onUpdateSelection`. */
    fun deliver(update: (cursor: Int, start: Int, end: Int) -> Unit) {
        while (updates.isNotEmpty()) {
            val (cursor, start, end) = updates.removeFirst()
            update(cursor, start, end)
        }
    }
}
