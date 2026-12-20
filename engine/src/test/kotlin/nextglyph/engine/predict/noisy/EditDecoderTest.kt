package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.exp

/** Décodeur à canal bruité, fautes de proximité et de structure (issue #104, §10.4 ; mesure NC2). */
class EditDecoderTest {

    private val words = listOf("bonjour" to 2000L, "bon" to 1000L, "jour" to 800L, "c'est" to 900L, "chat" to 300L, "chut" to 100L)
    private val lexicon = LexiconSet(LexiconFixtures.lexicon(words, "fr"))
    private val tapModel = NoisyTapModel(KeyboardLayouts.AZERTY, 0.30)

    private fun decoder(config: NoisyConfig = NoisyConfig()) = EditDecoder(lexicon, tapModel, config)

    /** Frappes au centre des touches tapées, sauf les positions de [shifted] (index → décalage horizontal). */
    private fun taps(typed: String, shifted: Map<Int, Double> = emptyMap()): List<TypedTap?> =
        typed.mapIndexed { i, c -> if (c in 'a'..'z') TypedTap(c, shifted[i] ?: 0.0, 0.0) else null }

    private fun decode(typed: String, shifted: Map<Int, Double> = emptyMap(), maxErrors: Int = 2, config: NoisyConfig = NoisyConfig()) =
        decoder(config).decode(typed, taps(typed, shifted), TapSpatialModel.NONE, maxErrors)!!

    @Nested
    inner class HappyPath {
        @Test
        fun `une lettre voisine tapée près de la voulue est corrigée`() {
            val result = decode("bonjpur", mapOf(4 to -0.45))

            assertThat(result.first().word).isEqualTo("bonjour")
            assertThat(result.first().errors).isEqualTo(1)
        }

        @Test
        fun `une lettre sautée est retrouvée`() {
            val result = decode("bonour")

            assertThat(result.map { it.word }).contains("bonjour")
            assertThat(result.first { it.word == "bonjour" }.errors).isEqualTo(1)
        }

        @Test
        fun `une frappe en trop est retirée`() {
            val result = decode("bonjjour")

            assertThat(result.first().word).isEqualTo("bonjour")
            assertThat(result.first().errors).isEqualTo(1)
        }

        @Test
        fun `deux lettres inversées sont remises dans l'ordre`() {
            val result = decode("bonjuor")

            assertThat(result.first().word).isEqualTo("bonjour")
            assertThat(result.first().errors).isEqualTo(1)
        }

        @Test
        fun `les hypothèses sont classées par score décroissant`() {
            val result = decode("chot")

            assertThat(result.map { it.word }).containsExactlyInAnyOrder("chat", "chut")
            assertThat(result.zipWithNext().all { (a, b) -> a.score >= b.score }).isTrue()
        }

        @Test
        fun `l'a priori est la fréquence du mot dans le lexique`() {
            val bon = decode("bon", maxErrors = 0).single()

            assertThat(exp(bon.logPrior)).isCloseTo(1000.0 / words.sumOf { it.second }, within(1e-3))
            assertThat(bon.score).isEqualTo(bon.logLikelihood + bon.logPrior)
        }

        @Test
        fun `deux chemins vers le même mot additionnent leurs vraisemblances`() {
            // `chut` tapé `chtu` : inversion (1 faute) ou deux substitutions (2 fautes) ; le score dépasse celui de l'inversion seule.
            val two = decode("chtu", maxErrors = 2).first { it.word == "chut" }
            val one = decode("chtu", maxErrors = 1).first { it.word == "chut" }

            assertThat(two.logLikelihood).isGreaterThanOrEqualTo(one.logLikelihood)
            assertThat(two.errors).isEqualTo(1)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un texte vide est refusé`() {
            assertThatThrownBy { decoder().decode("", emptyList(), TapSpatialModel.NONE, 2) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une frappe par caractère est exigée`() {
            assertThatThrownBy { decoder().decode("bon", taps("bo"), TapSpatialModel.NONE, 2) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un nombre de fautes négatif est refusé`() {
            assertThatThrownBy { decoder().decode("bon", taps("bon"), TapSpatialModel.NONE, -1) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `au-delà du budget de travail, le décodeur renonce`() {
            assertThat(decoder(NoisyConfig(nodeBudget = 5)).decode("bonjpur", taps("bonjpur"), TapSpatialModel.NONE, 2)).isNull()
        }

        @Test
        fun `un signe tapé n'est jamais remplacé par une lettre`() {
            assertThat(decode("c-est").map { it.word }).doesNotContain("c'est")
        }

        @Test
        fun `un texte sans aucun mot à portée ne donne rien`() {
            assertThat(decode("zzzzzz")).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans faute admise, seul le mot tapé exactement est trouvé`() {
            assertThat(decode("bon", maxErrors = 0).map { it.word }).containsExactly("bon")
            assertThat(decode("bonjpur", maxErrors = 0)).isEmpty()
        }

        @Test
        fun `deux fautes sont à portée, trois non`() {
            assertThat(decode("bpnjpur", mapOf(1 to -0.45, 4 to -0.45)).map { it.word }).contains("bonjour")
            assertThat(decode("bpnjpue", mapOf(1 to -0.45, 4 to -0.45, 6 to -0.45)).map { it.word }).doesNotContain("bonjour")
        }

        @Test
        fun `une apostrophe sautée est une omission`() {
            val result = decode("cest")

            assertThat(result.map { it.word }).contains("c'est")
        }

        @Test
        fun `la somme de deux probabilités nulles reste nulle`() {
            assertThat(EditDecoder.logSum(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)).isEqualTo(Double.NEGATIVE_INFINITY)
            assertThat(EditDecoder.logSum(0.0, Double.NEGATIVE_INFINITY)).isZero()
        }

        @Test
        fun `le cache des distributions est vidé quand il est plein`() {
            val small = decoder(NoisyConfig(cacheLimit = 3))
            small.decode("bonjour", taps("bonjour"), TapSpatialModel.NONE, 1)

            assertThat(small.cacheSize).isLessThanOrEqualTo(3)
        }

        @Test
        fun `une frappe en trop en fin de mot est retirée`() {
            val result = decode("bonn", maxErrors = 1)

            assertThat(result.first().word).isEqualTo("bon")
        }
    }
}
