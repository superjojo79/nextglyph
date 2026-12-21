package nextglyph.engine.session

import nextglyph.engine.extreme.FreeMode
import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.learn.LearnedData
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfileResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Touche `✦` du mode extrême (§5.15) : mots libres, verrouillage, adoption au dictionnaire personnel, lettres protégées. */
class InputSessionFreeModeTest {

    private val french = listOf("bonjour" to 2000L, "bon" to 1000L, "le" to 10000L, "la" to 9000L, "est" to 9000L, "merci" to 1500L)
    private val base: Map<String, LexiconSet> = linkedMapOf("fr" to LexiconSet(LexiconFixtures.lexicon(french, "fr")))
    private val data = LearnedData()
    private val centered = TapOffset(0.0, 0.0)

    private class Setup(val editor: FakeEditor, val session: InputSession)

    private fun field(inputType: Int = C.TYPE_CLASS_TEXT, imeOptions: Int = 0) =
        SessionField(InputProfileResolver.resolve(inputType, imeOptions, null), EnterBehavior.EnterKey)

    private fun stack() = PredictionStack.build(base, KeyboardLayouts.AZERTY, data.personal, emptyList(), rejections = data.rejections)

    private fun setup(field: SessionField = field()): Setup {
        val editor = FakeEditor("")
        val session = InputSession(editor)
        session.learning = SessionLearning(data)
        session.setPredictors(stack(), "fr")
        session.onStartInput(field, 0, 0)
        return Setup(editor, session)
    }

    private fun Setup.type(text: String, offset: TapOffset? = centered) {
        for (c in text) {
            when {
                c == ' ' -> session.onSpace()
                c.isLetter() -> session.onLetter(c.toString(), upper = false, offset = offset)
                else -> session.onCharacter(c.toString())
            }
            editor.deliver(session)
        }
    }

    private fun Setup.free(nowMs: Long = 0L) {
        session.onFreeKey(nowMs, 300L)
        editor.deliver(session)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le mode magique est l'état initial`() {
            val s = setup()

            assertThat(s.session.freeMode).isEqualTo(FreeMode.MAGIC)
            assertThat(s.session.state.free).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `un appui sur la touche libre est reflété dans l'état du clavier`() {
            val s = setup()

            s.free()

            assertThat(s.session.freeMode).isEqualTo(FreeMode.WORD)
            assertThat(s.session.state.free).isEqualTo(FreeMode.WORD)
        }

        @Test
        fun `un mot libre est inséré tel quel, sans correction`() {
            val s = setup()
            s.free()

            s.type("bonjpur ")

            assertThat(s.editor.toString()).isEqualTo("bonjpur ")
        }

        @Test
        fun `le mode libre retombe à la fin du mot`() {
            val s = setup()
            s.free()

            s.type("bonjpur ")

            assertThat(s.session.freeMode).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `sans mode libre, le même mot est corrigé`() {
            val s = setup()

            // Sans position de frappe : la correction du moteur s'applique (frappe au centre du `p` : le décodeur à
            // canal bruité la jugerait voulue, §10.4).
            s.type("bonjpur ", offset = null)

            assertThat(s.editor.toString()).isEqualTo("bonjour ")
        }

        @Test
        fun `un mot libre inconnu est adopté au dictionnaire personnel sans annulation`() {
            val s = setup()
            s.free()

            s.type("zorglub le ")

            assertThat(data.personal.contains("zorglub", "fr")).isTrue()
        }

        @Test
        fun `un mot libre envoyé par entrée est adopté au dictionnaire personnel`() {
            val s = setup()
            s.free()

            s.type("myrmacta", offset = null)
            s.session.onEnter()
            s.editor.deliver(s.session)

            assertThat(data.personal.contains("myrmacta", "fr")).isTrue()
            assertThat(s.editor.toString()).isEqualTo("myrmacta")
        }

        @Test
        fun `un mot libre tapé sans position de frappe est adopté`() {
            val s = setup()
            s.free()

            s.type("myrmacta le ", offset = null)

            assertThat(data.personal.contains("myrmacta", "fr")).isTrue()
        }

        @Test
        fun `un mot libre dont ✦ est pressée en milieu de mot est adopté`() {
            val s = setup()
            s.type("myrm", offset = null)
            s.free()
            s.type("acta le ", offset = null)
            assertThat(data.personal.contains("myrmacta", "fr")).isTrue()
        }

        @Test
        fun `un mot libre validé par ponctuation est adopté`() {
            val s = setup()
            s.free()

            s.type("zorglub, le ")

            assertThat(data.personal.contains("zorglub", "fr")).isTrue()
        }

        @Test
        fun `un double appui verrouille, avec la validation normale des mots`() {
            val s = setup()
            s.free(1000L)
            s.free(1100L)

            s.type("bonjpur le bonjpur ", offset = null)

            assertThat(s.session.freeMode).isEqualTo(FreeMode.LOCKED)
            assertThat(s.editor.toString()).isEqualTo("bonjour le bonjour ")
        }

        @Test
        fun `un appui long verrouille`() {
            val s = setup()

            s.session.onFreeKeyLongPress()

            assertThat(s.session.freeMode).isEqualTo(FreeMode.LOCKED)
            assertThat(s.session.state.free).isEqualTo(FreeMode.LOCKED)
        }

        @Test
        fun `un nouveau champ lève le verrouillage`() {
            val s = setup()
            s.session.onFreeKeyLongPress()

            s.session.onStartInput(field(), 0, 0)

            assertThat(s.session.freeMode).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `les lettres d'un mot appris sont protégées`() {
            val s = setup()
            s.free()
            s.type("zorglub le ")
            s.session.setPredictors(stack(), "fr")

            val mask = s.session.protectedLetters("zorg")

            assertThat(mask).isEqualTo(1 shl 'l' - 'a')
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `retour arrière juste après la validation n'adopte pas le mot`() {
            val s = setup()
            s.free()
            s.type("zorglub ")

            s.session.onBackspace()
            s.editor.deliver(s.session)
            s.type("le ")

            assertThat(data.personal.contains("zorglub", "fr")).isFalse()
        }

        @Test
        fun `un mot libre déjà connu n'est pas adopté`() {
            val s = setup()
            s.free()

            s.type("bon le ")

            assertThat(data.personal.size).isZero()
            assertThat(data.personal.pendingSize).isZero()
        }

        @Test
        fun `un champ incognito n'adopte rien`() {
            val s = setup(field(imeOptions = C.IME_FLAG_NO_PERSONALIZED_LEARNING))
            s.free()

            s.type("zorglub le ")

            assertThat(data.personal.size).isZero()
        }

        @Test
        fun `un champ sans suggestions n'est pas validé donc rien n'est adopté`() {
            val s = setup(field(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
            s.free()

            s.type("zorglub le ")

            assertThat(data.personal.size).isZero()
        }

        @Test
        fun `sans prédicteur, aucune lettre n'est protégée`() {
            val session = InputSession(FakeEditor(""))

            assertThat(session.protectedLetters("a")).isZero()
        }

        @Test
        fun `sans mot appris, aucune lettre n'est protégée`() {
            val s = setup()

            assertThat(s.session.protectedLetters("bon")).isZero()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un deuxième appui hors du délai revient au mode magique`() {
            val s = setup()
            s.free(1000L)

            s.free(5000L)

            assertThat(s.session.freeMode).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `un appui sur l'espace sans mot en cours quitte le mode libre d'un mot`() {
            val s = setup()
            s.free()

            s.type(" ")

            assertThat(s.session.freeMode).isEqualTo(FreeMode.MAGIC)
        }

        @Test
        fun `un mot libre verrouillé reste verrouillé après la validation`() {
            val s = setup()
            s.session.onFreeKeyLongPress()

            s.type("bonjpur ")

            assertThat(s.session.freeMode).isEqualTo(FreeMode.LOCKED)
        }

        @Test
        fun `un mot libre est aussi levé par la touche entrée`() {
            val s = setup()
            s.free()

            s.type("abc")
            s.session.onEnter()
            s.editor.deliver(s.session)

            assertThat(s.session.freeMode).isEqualTo(FreeMode.MAGIC)
        }
    }
}
