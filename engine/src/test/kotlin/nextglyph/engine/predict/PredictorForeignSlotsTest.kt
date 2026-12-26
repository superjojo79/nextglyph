package nextglyph.engine.predict

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Cases de la barre réservées à la langue dominante (§5.4). */
class PredictorForeignSlotsTest {

    private val french = listOf("attestation" to 10L, "attends" to 5L, "autre" to 1000L)
    private val english = listOf("attest" to 500L, "attested" to 400L, "attesting" to 300L, "attests" to 200L, "other" to 100L)

    private fun predictor(
        foreignSlots: Int = 1,
        fr: List<Pair<String, Long>> = french,
        en: List<Pair<String, Long>> = english,
    ) = Predictor(
        mapOf("fr" to LexiconSet(LexiconFixtures.lexicon(fr, "fr")), "en" to LexiconSet(LexiconFixtures.lexicon(en, "en"))),
        KeyboardLayouts.AZERTY,
        PredictionConfig(foreignSlots = foreignSlots),
    )

    private fun Predictor.words(typed: String, preferred: String = "fr"): List<String> =
        predict(typed, initialLanguageState(preferred), PredictionSettings(autocommit = false)).bar.slots.map { it.text }

    @Nested
    inner class HappyPath {
        @Test
        fun `une seule case revient à l'autre langue, les deux autres à la langue dominante`() {
            assertThat(predictor().words("attes")).containsExactlyInAnyOrder("attest", "attestation", "attends")
        }

        @Test
        fun `la règle vaut aussi quand l'anglais domine`() {
            val predictor = predictor(fr = listOf("attend" to 900L, "attends" to 800L, "attendu" to 700L), en = listOf("attest" to 5L, "attested" to 4L))

            assertThat(predictor.words("atte", preferred = "en")).contains("attest", "attested").hasSize(3)
        }

        @Test
        fun `un candidat dominant chassé du classement commun est repris dans la barre`() {
            val many = (1..8).map { "attest" + "s".repeat(it) to 1000L }

            assertThat(predictor(en = many).words("attes")).contains("attestation", "attends")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un nombre de cases négatif est refusé`() {
            assertThatThrownBy { PredictionConfig(foreignSlots = -1) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("foreignSlots")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans autre candidat dominant, l'autre langue garde toutes les cases`() {
            assertThat(predictor(fr = listOf("autre" to 1000L)).words("attes")).containsExactlyInAnyOrder("attest", "attested", "attesting")
        }

        @Test
        fun `avec trois cases étrangères permises, le classement commun est gardé`() {
            assertThat(predictor(foreignSlots = 3).words("attes")).containsExactlyInAnyOrder("attest", "attested", "attesting")
        }

        @Test
        fun `zéro case étrangère laisse la langue dominante d'abord, complétée ensuite`() {
            val words = predictor(foreignSlots = 0).words("attes")

            assertThat(words).contains("attestation", "attends", "attest").hasSize(3)
        }

        @Test
        fun `un mot connu des deux langues ne compte pas comme étranger`() {
            val predictor = predictor(fr = french + ("attested" to 1L))

            assertThat(predictor.words("attes")).contains("attested", "attest").hasSize(3)
        }
    }
}
