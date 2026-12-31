package nextglyph.ime

import android.content.ClipData
import android.content.Context
import android.net.Uri
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class CopiedTextTest {

    /** Élément copié qui échoue si le clavier cherche à lire autre chose que son texte. */
    private class Item(private val copied: CharSequence?) : ClipData.Item("") {
        override fun getText(): CharSequence? = copied

        override fun getUri(): Uri = throw AssertionError("L'URI ne doit pas être lue.")

        override fun coerceToText(context: Context?): CharSequence =
            throw AssertionError("Le fournisseur de l'autre application ne doit pas être ouvert.")
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le texte copie est rendu tel quel`() {
            assertThat(Item("Bonjour à tous").copiedText()).isEqualTo("Bonjour à tous")
        }

        @Test
        fun `un texte mis en forme est rendu en texte simple`() {
            assertThat(Item(StringBuilder("gras")).copiedText()).isEqualTo("gras")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un contenu sans texte ne donne rien et n'ouvre pas son URI`() {
            assertThat(Item(null).copiedText()).isNull()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un texte vide reste vide`() {
            assertThat(Item("").copiedText()).isEmpty()
        }
    }
}
