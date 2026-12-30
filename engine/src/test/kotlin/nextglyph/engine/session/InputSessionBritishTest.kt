package nextglyph.engine.session

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.Predictor
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfileResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * Anglais britannique (issue #81) sur le vrai chemin de saisie : lexique de la variante, modèle de mot suivant appris
 * sur des phrases à graphie américaine et table des graphies. Aucune graphie américaine ne doit revenir.
 */
class InputSessionBritishTest {

    private val common = listOf("my" to 5000L, "is" to 6000L, "the" to 9000L, "I" to 8000L, "of" to 7000L, "a" to 8000L)
    private val british = common + listOf(
        "favourite" to 400L, "colour" to 500L, "realise" to 300L, "centre" to 300L, "travelling" to 200L,
    )
    private val american = common + listOf(
        "favorite" to 400L, "color" to 500L, "realize" to 300L, "center" to 300L, "traveling" to 200L,
    )

    /** Phrases américaines : les modèles ne connaissent que ces graphies. */
    private val corpus = listOf(
        "my favorite color" to 20,
        "I realize the center" to 10,
        "a color of traveling" to 5,
    )

    private val spellings = SpellingVariants.parse(
        sequenceOf(
            "favorite\tfavourite", "color\tcolour", "realize\trealise", "center\tcentre", "traveling\ttravelling",
        ),
    )

    private class Setup(val editor: FakeEditor, val session: InputSession) {
        fun type(text: String) {
            for (c in text) {
                when {
                    c == ' ' -> session.onSpace()
                    c.isLetter() -> session.onLetter(c.lowercase(), upper = c.isUpperCase())
                    else -> session.onCharacter(c.toString())
                }
                editor.deliver(session)
            }
        }

        val text: String get() = editor.text.toString()

        fun bar(): List<String> = session.state.bar.items.mapNotNull { it?.text }
    }

    private fun setup(uk: Boolean): Setup {
        val words = if (uk) british else american
        val model: NgramModel = NgramFixtures.model(corpus, "en").let { if (uk) it.withSpelling(spellings) else it }
        val predictor = Predictor(mapOf("en" to LexiconSet(LexiconFixtures.lexicon(words, "en"))), KeyboardLayouts.QWERTY)
        predictor.useNgrams(mapOf("en" to model))
        val editor = FakeEditor("")
        val session = InputSession(editor)
        session.setPredictor(predictor, "en")
        session.setNextWordModels(mapOf("en" to model))
        val field = SessionField(InputProfileResolver.resolve(C.TYPE_CLASS_TEXT, 0, null), nextWord = true)
        session.onStartInput(field, 0, 0)
        return Setup(editor, session)
    }

    @Nested
    inner class HappyPath {
        @ParameterizedTest
        @ValueSource(strings = ["favourite", "colour", "realise", "centre", "travelling"])
        fun `un mot britannique tapé juste reste tel quel`(word: String) {
            val uk = setup(uk = true)

            uk.type("my $word ")

            assertThat(uk.text).isEqualTo("my $word ")
        }

        @ParameterizedTest
        @CsvSource("colpur,colour", "colur,colour", "favourote,favourite", "centrr,centre")
        fun `une faute est corrigée vers la graphie britannique`(typed: String, expected: String) {
            val uk = setup(uk = true)

            uk.type("my $typed ")

            assertThat(uk.text).isEqualTo("my $expected ")
        }

        @Test
        fun `le mot suivant est proposé en graphie britannique`() {
            val uk = setup(uk = true)

            uk.type("my ")
            assertThat(uk.bar()).contains("favourite").doesNotContain("favorite")

            uk.type("favourite ")
            assertThat(uk.bar()).contains("colour").doesNotContain("color")
        }

        @Test
        fun `la variante américaine ne change pas`() {
            val us = setup(uk = false)

            us.type("my ")
            assertThat(us.bar()).contains("favorite")

            us.type("colpr ")
            assertThat(us.text).isEqualTo("my color ")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une graphie américaine tapée en variante britannique n'est jamais proposée par le clavier`() {
            val uk = setup(uk = true)

            uk.type("colo")

            assertThat(uk.bar()).contains("colour").doesNotContain("color")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la majuscule d'initiale est conservée`() {
            val uk = setup(uk = true)

            uk.type("Colour ")

            assertThat(uk.text).isEqualTo("Colour ")
        }
    }
}
