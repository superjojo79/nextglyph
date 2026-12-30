package nextglyph.engine.training

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.learn.LearnedData
import nextglyph.engine.predict.PredictFixtures
import nextglyph.engine.session.FakeEditor
import nextglyph.engine.session.InputSession
import nextglyph.engine.session.PredictionStack
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class LanguageOverrideTest {

    private val languages = listOf("fr", "en")
    private val override = LanguageOverride()

    private fun session(): InputSession {
        val session = InputSession(FakeEditor(""))
        session.setPredictors(
            PredictionStack.build(
                linkedMapOf("fr" to PredictFixtures.french(), "en" to PredictFixtures.english()),
                KeyboardLayouts.AZERTY,
                LearnedData().personal,
                emptyList(),
            ),
            "fr",
        )
        return session
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `la langue est verrouillée le temps du champ, puis le mode automatique revient`() {
            val session = session()

            override.apply(session, "en", languages)
            assertThat(session.lockedLanguage).isEqualTo("en")

            override.apply(session, null, languages)
            assertThat(session.lockedLanguage).isNull()
        }

        @Test
        fun `le verrou choisi par l'utilisateur est rendu`() {
            val session = session()
            session.lockLanguage("fr")

            override.apply(session, "en", languages)
            override.apply(session, "en", languages)
            override.apply(session, null, languages)

            assertThat(session.lockedLanguage).isEqualTo("fr")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une langue inactive ne verrouille rien`() {
            val session = session()

            override.apply(session, "es", languages)

            assertThat(session.lockedLanguage).isNull()
        }

        @Test
        fun `le menu de l'espace ne change pas la langue d'un champ d'entraînement`() {
            val session = session()
            override.apply(session, "en", languages)

            override.userLock(session, "fr")
            assertThat(session.lockedLanguage).isEqualTo("en")
            override.userLock(session, null)
            assertThat(session.lockedLanguage).isEqualTo("en")

            // Dès le champ suivant, le menu agit de nouveau.
            override.apply(session, null, languages)
            override.userLock(session, "fr")
            assertThat(session.lockedLanguage).isEqualTo("fr")
        }

        @Test
        fun `un champ ordinaire ne touche pas au verrou de l'utilisateur`() {
            val session = session()
            session.lockLanguage("en")

            override.apply(session, null, languages)

            assertThat(session.lockedLanguage).isEqualTo("en")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans prédicteur rien n'est retenu, et l'application suivante fonctionne`() {
            val session = session()
            session.lockLanguage("fr")

            override.apply(session, "en", emptyList())
            assertThat(session.lockedLanguage).isEqualTo("fr")

            override.apply(session, "en", languages)
            override.apply(session, null, languages)
            assertThat(session.lockedLanguage).isEqualTo("fr")
        }

        @Test
        fun `un verrou rendu vers une langue retirée redevient automatique`() {
            val session = session()
            session.lockLanguage("fr")
            override.apply(session, "en", languages)

            override.apply(session, null, listOf("en"))

            assertThat(session.lockedLanguage).isNull()
        }
    }
}
