package nextglyph.engine.predict

import nextglyph.engine.input.EditOperation
import nextglyph.engine.predict.PredictFixtures.bilingualPredictor
import nextglyph.engine.predict.PredictFixtures.englishPredictor
import nextglyph.engine.predict.PredictFixtures.frenchPredictor
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Apostrophes et traits d'union non tapés, touche de ponctuation dynamique et formes élidées (§5.4, §5.15). */
class PredictorOmittedMarksTest {

    private val french = frenchPredictor()
    private val state = french.initialLanguageState("fr")
    private val settings = PredictionSettings()

    private fun probability(prefix: String, c: Char) = french.typingDistribution(prefix, state).probability(c)

    @Nested
    inner class HappyPath {
        @Test
        fun `le t de c'est reste possible après ces`() {
            assertThat(french.distribution("ces", state).probability('t')).isZero()
            assertThat(probability("ces", 't')).isPositive()
        }

        @Test
        fun `la suite d'une apostrophe ou d'un trait d'union omis reste possible`() {
            assertThat(probability("aujourd", 'h')).isPositive()
            assertThat(probability("peut", 'e')).isPositive()
        }

        @Test
        fun `après une élision seule, les voyelles qui peuvent la suivre sont possibles`() {
            assertThat(probability("j", 'a')).isPositive()
            assertThat(probability("j", 'e')).isPositive()
        }

        @Test
        fun `la touche dynamique propose le signe attendu`() {
            assertThat(french.contextSign("j", state)).isEqualTo("'")
            assertThat(french.contextSign("J", state)).isEqualTo("'")
            assertThat(french.contextSign("aujourd", state)).isEqualTo("'")
            assertThat(french.contextSign("peut", state)).isEqualTo("-")
            assertThat(french.contextSign("bonjour", state)).isEqualTo(",")
        }

        @Test
        fun `la forme élidée est proposée dans la barre`() {
            val prediction = french.predict("J", state, settings)

            assertThat(prediction.bar.slots.map { it.text }).contains("J'")
        }

        @Test
        fun `un tap sur une forme élidée n'ajoute pas d'espace`() {
            val prediction = french.predict("j", state, settings)

            val commit = french.pickSuggestion(prediction, Suggestion("j'"), state, settings)

            assertThat(commit.edit.operations).containsExactly(EditOperation.InsertText("'"))
            assertThat(commit.edit.endsWithAutoSpace).isFalse()
        }

        @Test
        fun `un tap sur un mot ajoute toujours l'espace`() {
            val prediction = french.predict("bonj", state, settings)

            val commit = french.pickSuggestion(prediction, Suggestion("bonjour"), state, settings)

            assertThat(commit.edit.endsWithAutoSpace).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un texte sans aucune lecture reste inconnu`() {
            assertThat(french.typingDistribution("zzz", state).isUnknownPrefix).isTrue()
        }

        @Test
        fun `sans français, ni élision ni apostrophe proposée`() {
            val english = englishPredictor()
            val language = english.initialLanguageState("en")

            assertThat(english.contextSign("j", language)).isEqualTo(",")
            assertThat(english.predict("j", language, settings).bar.slots.map { it.text }).doesNotContain("j'")
        }

        @Test
        fun `un mot qui n'est pas une clé donne la virgule`() {
            assertThat(french.contextSign("12", state)).isEqualTo(",")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le préfixe vide garde la distribution des initiales`() {
            assertThat(probability("", 'b')).isCloseTo(french.distribution("", state).probability('b'), within(1e-12))
        }

        @Test
        fun `sans mot en cours, la touche dynamique propose la virgule`() {
            assertThat(french.contextSign("", state)).isEqualTo(",")
        }

        @Test
        fun `en bilingue les probabilités restent une distribution`() {
            val both = bilingualPredictor()
            val d = both.typingDistribution("do", both.initialLanguageState("fr"))

            assertThat(d.continuations.sumOf { d.probability(it) } + d.endProbability).isCloseTo(1.0, within(1e-3))
        }
    }
}
