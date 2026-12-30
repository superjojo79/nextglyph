package nextglyph.tools.analysis.nc4

import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.profile.AndroidInputConstants
import nextglyph.engine.profile.InputProfileResolver
import nextglyph.engine.session.InputSession
import nextglyph.engine.session.SessionField
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class MeasureEditorTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `le texte en composition est remplacé puis validé`() {
            val editor = MeasureEditor()
            editor.commitText("le ")
            editor.setComposingText("ch")
            editor.setComposingText("chat")

            assertThat(editor.text).isEqualTo("le chat")
            assertThat(editor.composing).isEqualTo("chat")
            assertThat(editor.length).isEqualTo(7)

            editor.commitText("chien ")

            assertThat(editor.text).isEqualTo("le chien ")
            assertThat(editor.composing).isEmpty()
        }

        @Test
        fun `une région de composition reprend un mot déjà écrit, sa fin le garde`() {
            val editor = MeasureEditor()
            editor.commitText("le chat")

            editor.setComposingRegion(3, 7)
            assertThat(editor.composing).isEqualTo("chat")

            editor.finishComposingText()
            editor.commitText("s")

            assertThat(editor.text).isEqualTo("le chats")
        }

        @Test
        fun `les mises à jour livrées à la session gardent le mot en cours`() {
            val editor = MeasureEditor()
            val session = InputSession(editor)
            session.onStartInput(
                SessionField(InputProfileResolver.resolve(AndroidInputConstants.TYPE_CLASS_TEXT, 0, null), EnterBehavior.EnterKey),
                0,
                0,
            )
            val keys = KeyboardLayouts.AZERTY.rows.flatMap { it.keys }.filter { it.kind == KeyKind.LETTER }.associateBy { it.label.lowercase() }

            val deliver = { editor.deliver { cursor, start, end -> session.onSelectionUpdate(cursor, cursor, start, end) } }

            for (letter in listOf("l", "a")) {
                session.onKey(keys.getValue(letter))
                deliver()
            }
            session.onSpace()
            deliver()

            assertThat(editor.text.lowercase()).isEqualTo("la ")
            assertThat(editor.composing).isEmpty()
        }

        @Test
        fun `chaque lot d'édition donne une mise à jour, même imbriqué, livrée une seule fois`() {
            val editor = MeasureEditor()
            editor.beginBatchEdit()
            editor.beginBatchEdit()
            editor.commitText("le ")
            editor.endBatchEdit()
            editor.setComposingText("ch")
            editor.endBatchEdit()
            editor.beginBatchEdit()
            editor.commitText("chat ")
            editor.endBatchEdit()

            assertThat(updates(editor)).containsExactly(listOf(5, 3, 5), listOf(8, -1, -1))
            assertThat(updates(editor)).isEmpty()
        }
    }

    private fun updates(editor: MeasureEditor): List<List<Int>> {
        val result = ArrayList<List<Int>>()
        editor.deliver { cursor, start, end -> result.add(listOf(cursor, start, end)) }
        return result
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `vider le champ oublie les mises à jour en attente`() {
            val editor = MeasureEditor()
            editor.beginBatchEdit()
            editor.commitText("ab")
            editor.endBatchEdit()

            editor.clear()

            assertThat(updates(editor)).isEmpty()
        }

        @Test
        fun `effacer au-delà du début vide le champ sans erreur`() {
            val editor = MeasureEditor()
            editor.commitText("ab")

            editor.deleteBefore(10)

            assertThat(editor.text).isEmpty()
            assertThat(editor.length).isZero()
        }

        @Test
        fun `effacer avant la région de composition l'abandonne`() {
            val editor = MeasureEditor()
            editor.commitText("ab ")
            editor.setComposingText("cd")

            editor.deleteBefore(3)

            assertThat(editor.text).isEqualTo("ab")
            assertThat(editor.composing).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `effacer jusqu'au début de la composition garde sa position`() {
            val editor = MeasureEditor()
            editor.commitText("ab ")
            editor.setComposingText("cd")

            editor.beginBatchEdit()
            editor.deleteBefore(2)
            editor.endBatchEdit()

            assertThat(updates(editor)).containsExactly(listOf(3, 3, 3))
        }

        @Test
        fun `une composition vide n'ouvre pas de région`() {
            val editor = MeasureEditor()
            editor.commitText("a")
            editor.setComposingText("b")

            editor.setComposingText("")
            editor.commitText("c")

            assertThat(editor.text).isEqualTo("ac")
            assertThat(editor.composing).isEmpty()
        }

        @Test
        fun `effacer à l'intérieur de la composition la garde`() {
            val editor = MeasureEditor()
            editor.commitText("ab ")
            editor.setComposingText("cd")

            editor.deleteBefore(1)

            assertThat(editor.composing).isEqualTo("c")
        }

        @Test
        fun `un texte validé remplace une composition au début du champ`() {
            val editor = MeasureEditor()
            editor.setComposingText("ab")

            editor.commitText("x ")

            assertThat(editor.text).isEqualTo("x ")
        }

        @Test
        fun `vider la composition annonce qu'il n'y en a plus`() {
            val editor = MeasureEditor()
            editor.beginBatchEdit()
            editor.commitText("a")
            editor.setComposingText("b")
            editor.setComposingText("")
            editor.endBatchEdit()

            assertThat(updates(editor)).containsExactly(listOf(1, -1, -1))
        }

        @Test
        fun `le texte avant le curseur est borné par la longueur et il n'y a rien après`() {
            val editor = MeasureEditor()
            editor.commitText("chat")

            assertThat(editor.textBeforeCursor(2).toString()).isEqualTo("at")
            assertThat(editor.textBeforeCursor(50).toString()).isEqualTo("chat")
            assertThat(editor.textAfterCursor(5).toString()).isEmpty()
        }

        @Test
        fun `la touche retour arrière efface un caractère et vider remet à zéro`() {
            val editor = MeasureEditor()
            editor.commitText("ab")
            editor.sendBackspaceKey()
            assertThat(editor.text).isEqualTo("a")

            editor.setComposingText("z")
            editor.clear()

            assertThat(editor.text).isEmpty()
            assertThat(editor.composing).isEmpty()
        }
    }
}
