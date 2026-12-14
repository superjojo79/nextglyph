package nextglyph.engine.session

import nextglyph.engine.extreme.ExtremeCells
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.learn.LearnedData
import nextglyph.engine.predict.LanguageState
import nextglyph.engine.predict.Prediction
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.SpaceCase
import nextglyph.engine.predict.SuggestionBar
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Apprentissage spatial du mode extrême dans la session (issue #106, §5.15). */
class SessionLearningExtremeTest {

    private val data = LearnedData()
    private val learning = SessionLearning(data)
    private val text = PredictionSettings()
    private val language = LanguageState.initial(listOf("fr", "en"), "fr")

    private fun literal(word: String) = Prediction(word, word, SpaceCase.LITERAL, word, emptyList(), SuggestionBar.EMPTY, "fr")

    private val extremeLayout = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)
    private val cells = ExtremeCells(KeyboardGeometry.compute(extremeLayout, 360f, 38f, 0f))

    /** Frappe visant [letter] (cases de 40 × 38 px de la grille alphabétique), décalée de 0,2 case vers la droite. */
    private fun extremeTap(letter: Char, informative: Boolean = true) {
        val index = "abcdefghijklmnopqrstuvwxyz'".indexOf(letter)
        val x = ((index % 9) + 0.5f + 0.2f) * 40f
        val y = ((index / 9) + 0.5f) * 38f
        learning.onLetter(letter.toString(), null, text)
        learning.onExtremeTap(cells, x, y, letter, informative)
    }

    private fun extremeWord(word: String) = word.forEach { extremeTap(it) }

    @Nested
    inner class HappyPath {
        @Test
        fun `les frappes du mode extrême sont apprises quand le mot validé est réglé, pas avant`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeWord("ab")

            learning.onValidated(literal("ab"), language, text, false)
            assertThat(data.extremeAlphabetic.sampleCount('a')).isZero()

            learning.settle()

            assertThat(data.extremeAlphabetic.sampleCount('a')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.sampleCount('b')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.offsetX('a')).isPositive()
            assertThat(data.spatial.isEmpty).isTrue()
            assertThat(data.extremeClassic.isEmpty).isTrue()
        }

        @Test
        fun `le mot suivant règle le mot validé`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeWord("ab")
            learning.onValidated(literal("ab"), language, text, false)

            extremeTap('c')

            assertThat(data.extremeAlphabetic.sampleCount('a')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.sampleCount('c')).isZero()
        }

        @Test
        fun `un mot corrigé est appris sous les lettres du mot validé`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeTap('a')
            // Visait `b` mais le tap a été décodé `c` : le mot validé dit `b`.
            learning.onLetter("c", null, text)
            learning.onExtremeTap(cells, 78f, 19f, 'c', true)

            learning.onValidated(literal("ab"), language, text, false)
            learning.settle()

            assertThat(data.extremeAlphabetic.sampleCount('a')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.sampleCount('b')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.sampleCount('c')).isZero()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans modèle extrême installé, rien n'est appris`() {
            extremeWord("ab")
            learning.onValidated(literal("ab"), language, text, false)
            learning.settle()

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
            assertThat(data.extremeClassic.isEmpty).isTrue()
        }

        @Test
        fun `un mot annulé par ⌫ juste après la validation n'apprend rien`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeWord("ab")
            learning.onValidated(literal("ab"), language, text, false)

            learning.onErase()
            learning.settle()

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }

        @Test
        fun `une annulation de correction n'apprend rien`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeWord("ab")
            learning.onValidated(literal("ab"), language, text, false)

            learning.onUndo()
            learning.settle()

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }

        @Test
        fun `un mot libre n'apprend rien au modèle extrême`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeWord("ab")
            learning.onValidated(literal("ab"), language, text, false)
            learning.onFreeWordValidated("ab", language, text, false)

            learning.settle()

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }

        @Test
        fun `un mot abandonné ou terminé sans validation par espace n'apprend rien`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeWord("ab")
            learning.onWordAbandoned()
            extremeWord("ab")
            learning.onWordEnded()
            learning.onValidated(literal("ab"), language, text, false)
            learning.settle()

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }

        @Test
        fun `une lettre effacée retire sa frappe et le mot reste aligné`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeTap('a')
            extremeTap('z')
            learning.onErase()
            extremeTap('b')

            learning.onValidated(literal("ab"), language, text, false)
            learning.settle()

            assertThat(data.extremeAlphabetic.sampleCount('a')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.sampleCount('b')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.sampleCount('z')).isZero()
        }

        @Test
        fun `rien n'est appris en incognito, ni de frappe non informative`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeTap('a', informative = false)
            learning.onValidated(literal("a"), language, text, false)
            learning.settle()
            learning.onLetter("a", null, PredictionSettings(incognito = true))
            learning.onExtremeTap(cells, 30f, 19f, 'a', true)
            learning.onValidated(literal("a"), language, PredictionSettings(incognito = true), false)
            learning.settle()

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une suggestion choisie dans la barre règle aussi les frappes`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeWord("ab")

            learning.onSuggestionPicked("ab", false, language, text, false)
            learning.settle()

            assertThat(data.extremeAlphabetic.sampleCount('a')).isEqualTo(1)
        }

        @Test
        fun `un mot de longueur différente des frappes n'apprend rien`() {
            learning.extremeModel = data.extremeAlphabetic
            extremeWord("ab")

            learning.onValidated(literal("abc"), language, text, false)
            learning.settle()

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }

        @Test
        fun `la disposition classique a son propre modèle`() {
            learning.extremeModel = data.extremeClassic
            extremeWord("a")
            learning.onValidated(literal("a"), language, text, false)
            learning.settle()

            assertThat(data.extremeClassic.sampleCount('a')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }
    }
}
