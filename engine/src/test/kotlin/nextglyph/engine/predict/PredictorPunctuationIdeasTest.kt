package nextglyph.engine.predict

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Inversions des questions, `?` de la touche dynamique et apostrophes révélées par le mot suivant (§5.5, §5.15). */
class PredictorPunctuationIdeasTest {

    private val lexicon = LexiconSet(
        LexiconFixtures.lexicon(
            listOf(
                "peut" to 900L, "est" to 5000L, "a" to 4000L, "as" to 600L, "faut" to 700L, "il" to 3000L, "vous" to 2000L,
                "comment" to 300L, "pourquoi" to 200L, "bonjour" to 200L, "un" to 3000L, "homme" to 400L, "ami" to 100L,
                "cet" to 500L, "sil" to 2L, "dune" to 5L, "nest" to 1L, "pas" to 2000L, "ça" to 800L, "va" to 700L,
                "s'" to 600L, "d'" to 900L, "c'" to 800L, "n'" to 700L,
            ),
            "fr",
        ),
    )
    private val french = Predictor(mapOf("fr" to lexicon), KeyboardLayouts.AZERTY)
    private val state = french.initialLanguageState("fr")
    private val settings = PredictionSettings()

    private fun inserted(text: String) = french.predict(text, state, settings).inserted

    private fun sign(text: String, word: String) = french.contextSign(word, text, state)

    @Nested
    inner class HappyPath {
        @Test
        fun `une inversion tapée collée retrouve ses traits d'union`() {
            assertThat(inserted("peuton")).isEqualTo("peut-on")
            assertThat(inserted("estce")).isEqualTo("est-ce")
            assertThat(inserted("atil")).isEqualTo("a-t-il")
        }

        @Test
        fun `les lettres d'une inversion restent tapables`() {
            assertThat(french.typingDistribution("peut", state).probability('o')).isPositive()
            assertThat(french.typingDistribution("at", state).probability('i')).isPositive()
        }

        @Test
        fun `la touche dynamique propose le point d'interrogation à la fin d'un mot d'une question`() {
            assertThat(sign("comment ça va", "va")).isEqualTo("?")
            assertThat(sign("peut-on ", "")).isEqualTo("?")
            assertThat(sign("Bonjour. Pourquoi pas", "pas")).isEqualTo("?")
        }

        @Test
        fun `le mot suivant révèle l'apostrophe`() {
            assertThat(inserted("sil vous")).isEqualTo("s'il vous")
            assertThat(inserted("Dun homme")).isEqualTo("D'un homme")
            assertThat(inserted("nest pas")).isEqualTo("n'est pas")
            assertThat(inserted("cet un")).isEqualTo("c'est un")
        }

        @Test
        fun `la correction du mot précédent s'annule par retour arrière`() {
            val prediction = french.predict("sil vous", state, settings)
            val commit = french.commitSpace(prediction, state, settings)

            val undo = french.undo("s'il vous ", commit.undo!!, settings)

            assertThat(prediction.span).isEqualTo("sil vous")
            assertThat(undo).isNotNull()
            assertThat(french.predict("sil vous", state, settings).inserted).isEqualTo("s'il vous")
        }

        @Test
        fun `un tap sur la case corrigée remplace les deux mots`() {
            val prediction = french.predict("sil vous", state, settings)

            val commit = french.pickSuggestion(prediction, Suggestion("s'il vous", highlighted = true), state, settings)

            assertThat(commit.edit.operations.toString()).contains("'il vous")
        }
    }

    @Nested
    inner class MixedLanguages {
        private val english = LexiconSet(LexiconFixtures.lexicon(listOf("dun" to 500L, "the" to 3000L, "coup" to 50L), "en"))
        private val both = Predictor(mapOf("fr" to lexicon, "en" to english), KeyboardLayouts.AZERTY)

        @Test
        fun `un mot ambigu aussi anglais ne bloque pas la correction en début de phrase française`() {
            val start = both.initialLanguageState("fr")
            val after = both.observe(start, "dun")

            assertThat(both.predict("dun homme", after, settings).inserted).isEqualTo("d'un homme")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `cet reste devant un nom`() {
            assertThat(inserted("cet homme")).isEqualTo("homme")
            assertThat(inserted("cet ami")).isEqualTo("ami")
        }

        @Test
        fun `devant un mot inconnu du français rien ne change`() {
            assertThat(inserted("dun horse")).isEqualTo("horse")
        }

        @Test
        fun `un sigle n'est pas corrigé`() {
            assertThat(inserted("SIL vous")).isEqualTo("vous")
        }

        @Test
        fun `une affirmation garde la virgule`() {
            assertThat(sign("bonjour", "bonjour")).isEqualTo(",")
            assertThat(sign("comment. bonjour", "bonjour")).isEqualTo(",")
        }

        @Test
        fun `sans correction automatique le mot précédent reste`() {
            val off = settings.copy(autocommit = false)

            assertThat(french.predict("sil vous", state, off).inserted).isEqualTo("vous")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un mot inachevé d'une question ne propose pas encore le point d'interrogation`() {
            assertThat(sign("comment bonj", "bonj")).isEqualTo(",")
        }

        @Test
        fun `un texte vide garde la virgule`() {
            assertThat(sign("", "")).isEqualTo(",")
            assertThat(sign("Comment. ", "")).isEqualTo(",")
        }

        @Test
        fun `un lexique sans les verbes n'ajoute aucune inversion`() {
            val none = LexiconSet(LexiconFixtures.lexicon(listOf("chat" to 900L), "fr"))

            assertThat(Inversions.extension(none)).isNull()
        }

        @Test
        fun `faut ne se combine qu'avec il`() {
            val extension = Inversions.extension(lexicon)!!

            assertThat(extension.lexicon.displayForms("faut-il")).isNotEmpty()
            assertThat(extension.lexicon.displayForms("faut-elle")).isEmpty()
        }
    }
}
