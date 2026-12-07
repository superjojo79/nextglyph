package nextglyph.engine.ngram

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.Candidate
import nextglyph.engine.predict.CandidateRanker
import nextglyph.engine.predict.LanguageState
import nextglyph.engine.predict.Predictor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NextWordNeuralTest {

    private val lexicons = mapOf("fr" to LexiconSet(LexiconFixtures.lexicon(listOf("de" to 100L, "la" to 90L, "zèbre" to 1L), "fr")))
    private val predictor = Predictor(lexicons, KeyboardLayouts.AZERTY)
    private val state = predictor.initialLanguageState("fr")
    private val next = NextWordPredictor(mapOf("fr" to NgramFixtures.model(listOf("je suis" to 5, "je vais" to 3), "fr")))
    private var seen = emptyList<String>()

    /** Choisit « la » d'abord, puis l'ordre inverse de la soumission. */
    private val favourite = CandidateRanker { list ->
        seen = list.map { it.text }
        list.reversed().sortedByDescending { it.key == "la" }
    }

    private fun suggest(neural: CandidateRanker?, text: String = "je ", frequent: List<String> = listOf("de", "la", "Suis")) =
        next.suggest(text, state, false, neural, frequent).map { it.text }

    @Nested
    inner class HappyPath {
        @Test
        fun `l'avis choisit parmi les suivants du n-gramme et les mots fréquents`() {
            val result = suggest(favourite)

            assertThat(result.first()).isEqualTo("la")
            assertThat(seen).containsExactlyInAnyOrder("suis", "vais", "de", "la")
        }

        @Test
        fun `les mots fréquents viennent du lexique par fréquence`() {
            assertThat(predictor.frequentWords("fr", 2)).containsExactly("de", "la")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `en attendant l'avis le n-gramme reste`() {
            assertThat(suggest(CandidateRanker { null })).isEqualTo(suggest(null))
        }

        @Test
        fun `un mot que l'avis invente est écarté`() {
            assertThat(suggest(CandidateRanker { listOf(Candidate("x", "inventé", 1.0)) })).isEqualTo(suggest(null))
        }

        @Test
        fun `une langue inactive n'a pas de mots fréquents`() {
            assertThat(predictor.frequentWords("en", 5)).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans modèle français l'avis n'est pas consulté`() {
            val english = NextWordPredictor(mapOf("en" to NgramFixtures.model(listOf("i am" to 5), "en")))
            val both = LanguageState.initial(listOf("fr", "en"), "en", 4, 1.0, 0.5)

            assertThat(english.suggest("i ", both, false, favourite, listOf("de")).map { it.text }).contains("am")
            assertThat(seen).isEmpty()
        }

        @Test
        fun `quand une autre langue pèse encore l'avis n'est pas consulté`() {
            val mixed = LanguageState.initial(listOf("fr", "en"), "fr", 4, 1.0, 0.75)

            next.suggest("je ", mixed, false, favourite, listOf("de"))

            assertThat(seen).isEmpty()
        }

        @Test
        fun `un seul mot à classer ne demande pas d'avis`() {
            val one = NextWordPredictor(mapOf("fr" to NgramFixtures.model(listOf("je suis" to 5), "fr")))

            one.suggest("je ", state, false, favourite, emptyList())

            assertThat(seen).isEmpty()
        }

        @Test
        fun `un avis partiel ou répété est ignoré`() {
            val partial = suggest(CandidateRanker { it.take(1) })
            val repeated = suggest(CandidateRanker { list -> list.map { list[0] } })

            assertThat(listOf(partial, repeated)).containsOnly(suggest(null))
        }

        @Test
        fun `l'avis propose au plus trois mots`() {
            assertThat(suggest(favourite)).hasSize(3)
        }
    }
}
