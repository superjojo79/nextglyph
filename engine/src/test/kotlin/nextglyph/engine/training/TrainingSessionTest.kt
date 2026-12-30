package nextglyph.engine.training

import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.learn.LearnedData
import nextglyph.engine.predict.PredictFixtures
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfile
import nextglyph.engine.profile.InputProfileResolver
import nextglyph.engine.session.FakeEditor
import nextglyph.engine.session.InputSession
import nextglyph.engine.session.PredictionStack
import nextglyph.engine.session.SessionField
import nextglyph.engine.session.SessionLearning
import nextglyph.engine.session.TapOffset
import nextglyph.engine.stats.KeyHeatmap
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** La session d'un champ d'entraînement (issue #107) : la frappe réelle, sans aide ni apprentissage. */
class TrainingSessionTest {

    private val editor = FakeEditor("")
    private val data = LearnedData()
    private val heatmap = KeyHeatmap()
    private val ordinary = InputProfileResolver.resolve(C.TYPE_CLASS_TEXT, 0, null)

    private fun session(profile: InputProfile = ordinary.forTraining()): InputSession {
        val session = InputSession(editor)
        session.learning = SessionLearning(data)
        session.heatmap = heatmap
        session.setPredictors(PredictionStack.build(mapOf("fr" to PredictFixtures.french()), KeyboardLayouts.AZERTY, data.personal, emptyList()), "fr")
        session.onStartInput(SessionField(profile, EnterBehavior.EnterKey), 0, 0)
        return session
    }

    private fun InputSession.type(text: String) {
        for (c in text) {
            if (c == ' ') onSpace() else onLetter(c.toString(), offset = TapOffset(0.2, 0.0))
            editor.deliver(this)
        }
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `rien n'est corrigé ni proposé`() {
            val session = session()

            session.type("bonjou ")

            assertThat(editor.toString()).isEqualTo("bonjou ")
            assertThat(session.state.bar.items.filterNotNull()).isEmpty()
        }

        @Test
        fun `la touche de ponctuation extrême propose toujours l'apostrophe après une élision`() {
            for (word in listOf("c", "j")) {
                editor.text.clear()
                editor.selStart = 0
                editor.selEnd = 0
                val session = session()

                session.type(word)

                assertThat(session.state.contextSign).`as`(word).isEqualTo("'")
            }
        }

        @Test
        fun `le préfixe reste connu pour l'adaptation et le filtrage du mode extrême`() {
            val session = session()

            session.type("bon")

            assertThat(session.state.prefix).isEqualTo("bon")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `rien n'est appris ni compté`() {
            val session = session()

            session.type("zorglub zorglub zorglub ")

            assertThat(heatmap.isEmpty).isTrue()
            assertThat(data.personal.contains("zorglub", "fr")).isFalse()
            assertThat(data.spatial.sampleCount('z')).isZero()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un champ ordinaire, lui, compte la frappe`() {
            val session = session(ordinary)

            session.type("bon bon bon ")

            assertThat(heatmap.isEmpty).isFalse()
            assertThat(data.spatial.sampleCount('b')).isPositive()
        }
    }
}
