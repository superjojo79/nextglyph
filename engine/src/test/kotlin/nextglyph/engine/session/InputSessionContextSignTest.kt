package nextglyph.engine.session

import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.learn.LearnedData
import nextglyph.engine.predict.PredictFixtures
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfileResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Touche de ponctuation dynamique du mode extrême et formes élidées de la barre (§5.4, §5.15). */
class InputSessionContextSignTest {

    private val editor = FakeEditor("")
    private val sign = Key.contextSign(1f)

    private fun session(): InputSession {
        val session = InputSession(editor)
        session.setPredictors(PredictionStack.build(mapOf("fr" to PredictFixtures.french()), KeyboardLayouts.AZERTY), "fr")
        session.onStartInput(SessionField(InputProfileResolver.resolve(C.TYPE_CLASS_TEXT, 0, null), EnterBehavior.EnterKey), 0, 0)
        return session
    }

    private fun InputSession.type(text: String) {
        for (c in text) {
            onLetter(c.toString(), upper = false, offset = null)
            editor.deliver(this)
        }
    }

    private fun InputSession.press(key: Key) {
        onKey(key)
        editor.deliver(this)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `après une élision la touche tape l'apostrophe`() {
            val session = session()
            session.type("j")

            assertThat(session.state.contextSign).isEqualTo("'")
            session.press(sign)
            session.type("ai")

            assertThat(editor.toString()).isEqualTo("j'ai")
        }

        @Test
        fun `après un mot la touche tape la virgule`() {
            val session = session()
            session.type("bonjour")

            assertThat(session.state.contextSign).isEqualTo(",")
            session.press(sign)

            assertThat(editor.toString()).isEqualTo("bonjour, ")
        }

        @Test
        fun `la forme élidée choisie dans la barre s'écrit sans espace`() {
            val session = session()
            session.type("j")
            val index = session.state.bar.items.indexOfFirst { it?.text == "j'" }

            session.onBarItem(index)
            editor.deliver(session)
            session.type("ai")

            assertThat(editor.toString()).isEqualTo("j'ai")
        }

        @Test
        fun `le menu de la touche suit les signes les plus tapés`() {
            val data = LearnedData()
            val session = session()
            session.learning = SessionLearning(data)
            session.type("bonjour")

            session.onCharacter("?")
            editor.deliver(session)

            assertThat(data.signs.count("?")).isEqualTo(1)
            assertThat(session.state.contextSigns.first()).isEqualTo("?")
        }

        @Test
        fun `la distribution du mode extrême compte les apostrophes omises`() {
            assertThat(session().typingDistribution("ces").probability('t')).isPositive()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `en mot de passe aucun signe n'est compté ni classé`() {
            val data = LearnedData()
            data.signs.record("?")
            val session = session()
            session.learning = SessionLearning(data)
            val password = InputProfileResolver.resolve(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_PASSWORD, 0, null)
            session.onStartInput(SessionField(password, EnterBehavior.EnterKey), 0, 0)

            session.onCharacter("!")
            editor.deliver(session)

            assertThat(data.signs.count("!")).isZero()
            assertThat(session.state.contextSigns).isEqualTo(KeyPopups.CONTEXT_SIGNS)
        }

        @Test
        fun `sans prédicteur la distribution est inconnue et le signe est la virgule`() {
            val session = InputSession(editor)

            assertThat(session.typingDistribution("ces").isUnknownPrefix).isTrue()
            assertThat(session.state.contextSign).isEqualTo(",")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `dans un champ vide la touche propose la virgule`() {
            assertThat(session().state.contextSign).isEqualTo(KeyboardState.DEFAULT_SIGN)
        }
    }
}
