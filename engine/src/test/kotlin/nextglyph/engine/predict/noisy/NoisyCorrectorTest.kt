package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.ln

/** Correction automatique sûre : mélange des langues, contexte, hypothèse « voulu tel quel » (issue #104, §10.4). */
class NoisyCorrectorTest {

    private val french = LexiconSet(
        LexiconFixtures.lexicon(
            listOf("bonjour" to 2000L, "bon" to 1000L, "jour" to 800L, "tel" to 500L, "trl" to 500L, "un" to 3000L, "le" to 3000L, "chat" to 300L),
            "fr",
        ),
    )
    private val english = LexiconSet(LexiconFixtures.lexicon(listOf("hello" to 2000L, "the" to 5000L, "cat" to 300L), "en"))
    private val none = TapSpatialModel.NONE

    private fun corrector(config: NoisyConfig = NoisyConfig(), sets: List<LexiconSet> = listOf(french)) = NoisyCorrector(sets, KeyboardLayouts.AZERTY, config)

    private fun taps(typed: String, shifted: Map<Int, Double> = emptyMap()): List<TypedTap?> =
        typed.mapIndexed { i, c -> if (c in 'a'..'z') TypedTap(c, shifted[i] ?: 0.0, 0.0) else null }

    @Nested
    inner class HappyPath {
        @Test
        fun `une faute nette est corrigée avec une forte probabilité`() {
            val verdict = corrector().judge("bonjpur", taps("bonjpur", mapOf(4 to -0.45)), none, null, doubleArrayOf(1.0))!!

            assertThat(verdict.word).isEqualTo("bonjour")
            assertThat(verdict.posterior).isGreaterThan(0.95)
        }

        @Test
        fun `une frappe nette loin de tout mot laisse le texte tel quel probable`() {
            val verdict = corrector().judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))!!

            assertThat(verdict.posterior).isLessThan(0.95)
        }

        @Test
        fun `le mot précédent départage deux mots aussi proches de la frappe`() {
            val c = corrector()
            c.models = listOf(NgramFixtures.model(listOf("un tel" to 20, "le trl" to 20, "un bon" to 1)))
            // Frappe à cheval sur `e` et `r` : `tel` et `trl` sont aussi vraisemblables, l'a priori seul décide.
            val tap = taps("tel", mapOf(1 to 0.5))

            assertThat(c.judge("tel", tap, none, "un", doubleArrayOf(1.0))?.word).isEqualTo("tel")
            assertThat(c.judge("tel", tap, none, "le", doubleArrayOf(1.0))?.word).isEqualTo("trl")
        }

        @Test
        fun `les langues actives sont mélangées par leur poids`() {
            val c = corrector(sets = listOf(french, english))

            assertThat(c.judge("helko", taps("helko", mapOf(3 to 0.45)), none, null, doubleArrayOf(0.5, 0.5))?.word).isEqualTo("hello")
            assertThat(c.judge("helko", taps("helko", mapOf(3 to 0.45)), none, null, doubleArrayOf(1.0, 0.0))).isNull()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `désactivé, le décodeur ne se prononce pas`() {
            assertThat(corrector(NoisyConfig(enabled = false)).judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isNull()
        }

        @Test
        fun `des frappes qui ne s'alignent pas sur le texte sont ignorées`() {
            assertThat(corrector().judge("bonjpur", taps("bonj"), none, null, doubleArrayOf(1.0))).isNull()
        }

        @Test
        fun `sans langue active, aucun avis`() {
            assertThat(corrector().judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(0.0))).isNull()
        }

        @Test
        fun `au-delà du budget, aucun avis`() {
            assertThat(corrector(NoisyConfig(nodeBudget = 3)).judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isNull()
        }

        @Test
        fun `un mot précédent inconnu du modèle revient aux unigrammes`() {
            val c = corrector()
            val tap = taps("tel", mapOf(1 to 0.5))
            val alone = c.judge("tel", tap, none, null, doubleArrayOf(1.0))!!
            c.models = listOf(NgramFixtures.model(listOf("un tel" to 20)))

            val unknown = c.judge("tel", tap, none, "zorglub", doubleArrayOf(1.0))!!

            assertThat(unknown.posterior).isEqualTo(alone.posterior)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un texte plus court que le minimum n'est pas jugé`() {
            assertThat(corrector(NoisyConfig(minLength = 3)).judge("bo", taps("bo"), none, null, doubleArrayOf(1.0))).isNull()
            assertThat(corrector(NoisyConfig(minLength = 3)).judge("bom", taps("bom"), none, null, doubleArrayOf(1.0))).isNotNull()
        }

        @Test
        fun `un texte plus long que le maximum n'est pas jugé`() {
            assertThat(corrector(NoisyConfig(maxLength = 6)).judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isNull()
            assertThat(corrector(NoisyConfig(maxLength = 7)).judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isNotNull()
        }

        @Test
        fun `le même texte n'est jugé qu'une fois`() {
            val c = corrector()
            val first = c.judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))

            assertThat(c.judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isSameAs(first)
            assertThat(c.judge("bonjpur", taps("bonjpur"), none, "un", doubleArrayOf(1.0))).isNotSameAs(first)
        }

        @Test
        fun `l'échelle des mots hors lexique est l'information moyenne par lettre`() {
            val nats = corrector(NoisyConfig(calibrationWords = 1)).natsPerLetter(0)

            // Mot le plus fréquent : `un` ou `le` (3000 sur 11100), lu lettre à lettre puis fin de mot.
            assertThat(nats).isPositive().isLessThan(ln(26.0))
        }

        @Test
        fun `changer de modèle oublie les suivants lus`() {
            val c = corrector()
            val tap = taps("tel", mapOf(1 to 0.5))
            c.models = listOf(NgramFixtures.model(listOf("un tel" to 20)))
            assertThat(c.judge("tel", tap, none, "un", doubleArrayOf(1.0))?.word).isEqualTo("tel")

            c.models = listOf(NgramFixtures.model(listOf("un trl" to 20)))

            assertThat(c.judge("tel", tap, none, "un", doubleArrayOf(0.999))?.word).isEqualTo("trl")
        }
    }
}
