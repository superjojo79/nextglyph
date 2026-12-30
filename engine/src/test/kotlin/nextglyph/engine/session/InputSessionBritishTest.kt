package nextglyph.engine.session

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.AcceptedSpellings
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.Prediction
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.SpaceCase
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.predict.WordTaps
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
        "organisation" to 300L, "recognised" to 200L, "organise" to 250L, "size" to 900L, "Gray" to 80L, "grey" to 700L, "Honor" to 40L, "honour" to 300L,
        "judgement" to 100L, "judgementally" to 50L, "adviser" to 80L, "advisory" to 200L,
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

    private val accepted = AcceptedSpellings.parse(
        sequenceOf(
            "realize\trealise", "organization\torganisation", "recognized\trecognised", "organize\torganise",
            "gray\tgrey", "honor\thonour", "judgment\tjudgement", "advisor\t",
        ),
    )

    private val french = listOf(
        "je" to 9000L, "vais" to 3000L, "dans" to 6000L, "la" to 9000L, "avec" to 5000L, "nous" to 7000L,
        "défense" to 500L, "révéler" to 300L, "signaler" to 400L,
    )

    /** Français et anglais britannique actifs ensemble, l'usage principal. */
    private fun bilingual(): Predictor {
        val words = common + listOf(
            "with" to 7000L, "his" to 6000L, "armour" to 200L, "armor" to 1L, "defence" to 3L, "reveller" to 50L, "signaller" to 40L,
        )
        val spellings = AcceptedSpellings.parse(
            sequenceOf("armor\tarmour", "defense\tdefence", "reveler\treveller", "signaler\tsignaller"),
        )
        val sets = mapOf(
            "fr" to LexiconSet(listOf(LexiconFixtures.lexicon(french, "fr"))),
            "en" to LexiconSet(listOf(LexiconFixtures.lexicon(words, "en")), accepted = spellings),
        )
        return Predictor(sets, KeyboardLayouts.QWERTY)
    }

    private fun predict(context: String, word: String, preferred: String): Prediction {
        val predictor = bilingual()
        val state = predictor.observe(predictor.initialLanguageState(preferred), context)
        return predictor.predict(context + word, state, PredictionSettings())
    }

    private val Prediction.barTexts: List<String> get() = bar.slots.map { it.text }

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
        val set = LexiconSet(listOf(LexiconFixtures.lexicon(words, "en")), accepted = if (uk) accepted else AcceptedSpellings.NONE)
        val predictor = Predictor(mapOf("en" to set), KeyboardLayouts.QWERTY)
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
        @CsvSource("defense,défense", "reveler,révéler")
        fun `en contexte français, une graphie admise en anglais reçoit les accents français`(typed: String, expected: String) {
            assertThat(predict("je vais avec nous dans la ", typed, "fr").inserted).isEqualTo(expected)
        }

        @Test
        fun `en contexte français, la barre ne propose pas la graphie britannique`() {
            val prediction = predict("je vais avec nous dans la ", "signaler", "fr")

            assertThat(prediction.inserted).isEqualTo("signaler")
            assertThat(prediction.barTexts).doesNotContain("signaller")
        }

        @ParameterizedTest
        @CsvSource("armor,armour", "ARMOR,ARMOUR", "Armor,Armour")
        fun `en contexte anglais, la graphie admise reste et la barre propose la forme britannique`(typed: String, proposed: String) {
            val prediction = predict("I is the of my with his ", typed, "en")

            assertThat(prediction.inserted).isEqualTo(typed)
            assertThat(prediction.barTexts).contains(proposed)
        }

        @Test
        fun `sans contexte, la langue préférée décide`() {
            assertThat(predict("", "defense", "fr").inserted).isEqualTo("défense")
            assertThat(predict("", "defense", "en").inserted).isEqualTo("defense")
            assertThat(predict("", "signaler", "fr").barTexts).doesNotContain("signaller")
            assertThat(predict("", "signaler", "en").barTexts).contains("signaller")
        }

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

        @ParameterizedTest
        @CsvSource("organizr,organise", "organizatiom,organisation", "realizr,realise")
        fun `avec les positions des frappes, le décodeur laisse au moteur un z voulu`(typed: String, expected: String) {
            val set = LexiconSet(listOf(LexiconFixtures.lexicon(british, "en")), accepted = accepted)
            val predictor = Predictor(mapOf("en" to set), KeyboardLayouts.QWERTY)
            val taps = WordTaps(typed.map { TypedTap(it, 0.0, 0.0) })

            val result = predictor.predict(typed, predictor.initialLanguageState("en"), PredictionSettings(), taps)

            assertThat(result.case).isEqualTo(SpaceCase.DOMINANT)
            assertThat(result.inserted).isEqualTo(expected)
        }

        @Test
        fun `le mot suivant est proposé en graphie britannique`() {
            val uk = setup(uk = true)

            uk.type("my ")
            assertThat(uk.bar()).contains("favourite").doesNotContain("favorite")

            uk.type("favourite ")
            assertThat(uk.bar()).contains("colour").doesNotContain("color")
        }

        @ParameterizedTest
        @ValueSource(strings = ["realize", "organization", "recognized", "organize", "Realize", "size"])
        fun `une graphie en -ize tapée juste reste telle quelle`(word: String) {
            val uk = setup(uk = true)

            uk.type("my $word ")

            assertThat(uk.text).isEqualTo("my $word ")
        }

        @ParameterizedTest
        @CsvSource(
            "realisr,realise", "realizr,realise", "organisatiom,organisation", "organizatiom,organisation",
            "recogniaed,recognised", "recognizrd,recognised", "organizr,organise",
        )
        fun `une faute va vers la forme en -ise, même tapée avec un z`(typed: String, expected: String) {
            val uk = setup(uk = true)

            uk.type("my $typed ")

            assertThat(uk.text).isEqualTo("my $expected ")
        }

        @ParameterizedTest
        @CsvSource("reali,realise,realize", "organiz,organise,organize", "organizat,organisation,organization")
        fun `la barre propose la forme en -ise, jamais celle en -ize`(typed: String, proposed: String, hidden: String) {
            val uk = setup(uk = true)

            uk.type(typed)

            assertThat(uk.bar()).contains(proposed).doesNotContain(hidden)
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
        @ParameterizedTest
        @ValueSource(strings = ["gray", "honor", "judgment", "advisor"])
        fun `une graphie admise n'est ni changée en nom propre ni en un autre mot`(word: String) {
            val uk = setup(uk = true)

            uk.type("my $word ")

            assertThat(uk.text).isEqualTo("my $word ")
        }

        @Test
        fun `le nom propre tapé avec sa majuscule reste un nom propre`() {
            val uk = setup(uk = true)

            uk.type("my Gray ")

            assertThat(uk.text).isEqualTo("my Gray ")
        }

        @Test
        fun `un texte avec z sans graphie admise proche ne fait pas naître de mot en s`() {
            val uk = setup(uk = true)

            uk.type("siz")

            assertThat(uk.bar()).contains("size")
        }

        @Test
        fun `sans la forme proposée dans le lexique, la graphie admise n'est pas un mot`() {
            val set = LexiconSet(listOf(LexiconFixtures.lexicon(common, "en")), accepted = accepted)

            assertThat(set.containsKey("realize")).isFalse()
        }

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
