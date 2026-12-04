package nextglyph.engine.session

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.Predictor
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfileResolver
import nextglyph.engine.shortcut.TextShortcuts
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class InputSessionTextShortcutsTest {

    private val french = listOf("bonjour" to 2000L, "adresse" to 500L, "adroit" to 100L, "merci" to 900L, "mon" to 3000L, "mail" to 1500L)

    private fun predictor() = Predictor(linkedMapOf("fr" to LexiconSet(LexiconFixtures.lexicon(french, "fr"))), KeyboardLayouts.AZERTY)

    private fun field(inputType: Int = C.TYPE_CLASS_TEXT) = SessionField(InputProfileResolver.resolve(inputType, 0, null))

    private class Setup(val editor: FakeEditor, val session: InputSession)

    private fun setup(
        initial: String = "",
        field: SessionField = field(),
        shortcuts: TextShortcuts? = TextShortcuts().also {
            it.put("@@", "jean@exemple.fr")
            it.put("adr", "1 rue de la Paix\n75002 Paris")
        },
    ): Setup {
        val editor = FakeEditor(initial)
        val session = InputSession(editor)
        session.setPredictor(predictor(), "fr")
        session.textShortcuts = shortcuts
        session.onStartInput(field, initial.length, initial.length)
        return Setup(editor, session)
    }

    private fun Setup.type(text: String) {
        for (c in text) {
            when {
                c == ' ' -> session.onSpace()
                c.isLetter() -> session.onLetter(c.lowercase(), upper = c.isUpperCase())
                else -> session.onCharacter(c.toString())
            }
            editor.deliver(session)
        }
    }

    private fun Setup.pick() {
        session.onBarItem(0)
        editor.deliver(session)
    }

    private fun Setup.backspace() {
        session.onBackspace()
        editor.deliver(session)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `une abréviation de symboles est proposée dans la barre sans rien remplacer`() {
            val s = setup()

            s.type("Mon mail @@")

            assertThat(s.editor.toString()).isEqualTo("Mon mail @@")
            assertThat(s.session.state.bar.mode).isEqualTo(BarMode.SHORTCUTS)
            assertThat(s.session.state.bar.items.map { it?.text }).containsExactly("jean@exemple.fr")
        }

        @Test
        fun `un tap sur la proposition remplace l'abréviation par le texte`() {
            val s = setup()
            s.type("Mon mail @@")

            s.pick()

            assertThat(s.editor.toString()).isEqualTo("Mon mail jean@exemple.fr")
        }

        @Test
        fun `une abréviation en lettres, en cours de composition, est remplacée`() {
            val s = setup()
            s.type("adr")

            s.pick()

            assertThat(s.editor.toString()).isEqualTo("1 rue de la Paix\n75002 Paris")
            assertThat(s.editor.composeStart).isEqualTo(-1)
        }

        @Test
        fun `la proposition affiche le texte sur une seule ligne`() {
            val s = setup()

            s.type("adr")

            assertThat(s.session.state.bar.items.single()?.text).isEqualTo("1 rue de la Paix 75002 Paris")
        }

        @Test
        fun `la casse de l'abréviation tapée est sans effet`() {
            val s = setup()

            s.type("Adr")
            s.pick()

            assertThat(s.editor.toString()).isEqualTo("1 rue de la Paix\n75002 Paris")
        }

        @Test
        fun `la touche espace garde l'abréviation tapée sans la remplacer`() {
            val s = setup()
            s.type("@@ ")

            assertThat(s.editor.toString()).isEqualTo("@@ ")
        }

        @Test
        fun `effacer juste après le remplacement rend l'abréviation tapée`() {
            val s = setup()
            s.type("Mon mail @@")
            s.pick()

            s.backspace()

            assertThat(s.editor.toString()).isEqualTo("Mon mail @@")
        }

        @Test
        fun `la proposition revient après l'annulation`() {
            val s = setup()
            s.type("@@")
            s.pick()
            s.backspace()

            assertThat(s.session.state.bar.mode).isEqualTo(BarMode.SHORTCUTS)
        }

        @Test
        fun `fonctionne dans un champ e-mail, où la barre propose déjà des raccourcis`() {
            val s = setup(field = field(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
            s.type("@@")

            assertThat(s.session.state.bar.items.map { it?.text }).containsExactly("jean@exemple.fr")
            s.pick()
            assertThat(s.editor.toString()).isEqualTo("jean@exemple.fr")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans raccourcis, la barre ne propose rien de tel`() {
            val s = setup(shortcuts = null)

            s.type("adr")

            assertThat(s.session.state.bar.items.map { it?.text }).doesNotContain("1 rue de la Paix 75002 Paris")
        }

        @Test
        fun `dans un mot de passe, rien n'est proposé ni remplacé`() {
            val s = setup(field = field(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_PASSWORD))

            s.type("adr")

            assertThat(s.session.state.bar.mode).isNotEqualTo(BarMode.SHORTCUTS)
            assertThat(s.editor.toString()).isEqualTo("adr")
        }

        @Test
        fun `un mot qui contient l'abréviation n'est pas proposé`() {
            val s = setup()

            s.type("madr")

            assertThat(s.session.state.bar.items.map { it?.text }).doesNotContain("1 rue de la Paix 75002 Paris")
        }

        @Test
        fun `effacer après avoir tapé autre chose ne rend pas l'abréviation`() {
            val s = setup()
            s.type("@@")
            s.pick()
            s.type("x")

            s.backspace()
            s.backspace()

            // Le premier ⌫ efface le « x », le second un caractère du texte : l'abréviation n'est pas rendue.
            assertThat(s.editor.toString()).isEqualTo("jean@exemple.f")
        }

        @Test
        fun `effacer après un déplacement du curseur n'annule pas le raccourci`() {
            val s = setup()
            s.type("@@")
            s.pick()
            s.editor.moveCursor(s.session, 4)

            s.backspace()

            assertThat(s.editor.toString()).isEqualTo("jean@exemple.fr".removeRange(3, 4))
        }

        @Test
        fun `pas de proposition quand une sélection est active`() {
            val s = setup(initial = "@@")
            s.session.onSelectionUpdate(0, 2, -1, -1)

            assertThat(s.session.state.bar.mode).isNotEqualTo(BarMode.SHORTCUTS)
        }

        @Test
        fun `pas de proposition quand le curseur est au milieu d'un mot`() {
            val s = setup(initial = "@@suite")
            s.editor.moveCursor(s.session, 2)

            assertThat(s.session.state.bar.mode).isNotEqualTo(BarMode.SHORTCUTS)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une abréviation en tout début de champ est proposée`() {
            val s = setup()

            s.type("@@")

            assertThat(s.session.state.bar.mode).isEqualTo(BarMode.SHORTCUTS)
        }

        @Test
        fun `une abréviation suivie d'un texte après le curseur, séparé par une espace, est proposée`() {
            val s = setup(initial = "@@ fin")
            s.editor.moveCursor(s.session, 2)

            assertThat(s.session.state.bar.mode).isEqualTo(BarMode.SHORTCUTS)
        }

        @Test
        fun `une liste de raccourcis vide ne propose rien`() {
            val s = setup(shortcuts = TextShortcuts())

            s.type("adr")

            assertThat(s.session.state.bar.items.map { it?.text }).doesNotContain("")
        }

        @Test
        fun `un texte de 500 caractères est inséré en entier`() {
            val big = "x".repeat(TextShortcuts.MAX_EXPANSION)
            val s = setup(shortcuts = TextShortcuts().also { it.put("gros", big) })
            s.type("gros")

            s.pick()

            assertThat(s.editor.toString()).isEqualTo(big)
        }

        @Test
        fun `annuler un texte de 500 caractères rend l'abréviation`() {
            val big = "x".repeat(TextShortcuts.MAX_EXPANSION)
            val s = setup(shortcuts = TextShortcuts().also { it.put("gros", big) })
            s.type("gros")
            s.pick()

            s.backspace()

            assertThat(s.editor.toString()).isEqualTo("gros")
        }
    }
}
