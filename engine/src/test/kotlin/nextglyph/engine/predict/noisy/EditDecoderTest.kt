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
import kotlin.math.ln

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

    /** Lexique où les lettres extrêmes de l'alphabet s'inversent et se remplacent. */
    private val edges = LexiconSet(LexiconFixtures.lexicon(listOf("gaz" to 100L, "zoo" to 100L, "chat" to 300L, "chut" to 100L), "fr"))

    private fun atEdges(typed: String, maxErrors: Int = 1) =
        EditDecoder(edges, tapModel, NoisyConfig()).decode(typed, taps(typed), TapSpatialModel.NONE, maxErrors)!!

    /** Vraisemblance des frappes au centre des touches de [typed] lues comme les lettres de [intended]. */
    private fun likelihood(typed: String, intended: String) =
        typed.indices.sumOf { tapModel.logLikelihood(taps(typed)[it], typed[it], intended[it], TapSpatialModel.NONE) }

    @Nested
    inner class HappyPath {
        @Test
        fun `a et z se remplacent comme les autres lettres, avec la vraisemblance de leur position`() {
            assertThat(atEdges("gat").single { it.word == "gaz" }.logLikelihood).isCloseTo(likelihood("gat", "gaz"), within(1e-9))
            assertThat(atEdges("gqz").single { it.word == "gaz" }.logLikelihood).isCloseTo(likelihood("gqz", "gaz"), within(1e-9))
            assertThat(atEdges("chzt").map { it.word }).contains("chat", "chut")
        }

        @Test
        fun `a et z s'inversent comme les autres lettres`() {
            for ((typed, word) in listOf("gza" to "gaz", "ozo" to "zoo", "caht" to "chat", "chta" to "chat")) {
                val found = atEdges(typed).single { it.word == word }

                assertThat(found.errors).`as`(typed).isEqualTo(1)
                assertThat(found.logLikelihood).`as`(typed).isCloseTo(likelihood(typed, typed) + NoisyConfig().transpositionCost, within(1e-9))
            }
        }

        @Test
        fun `deux lettres identiques ne s'inversent pas`() {
            assertThat(atEdges("zoo").single { it.word == "zoo" }.logLikelihood).isCloseTo(likelihood("zoo", "zoo"), within(1e-9))
        }

        @Test
        fun `les chemins vers un même préfixe s'additionnent`() {
            assertThat(EditDecoder.logSum(0.0, 0.0)).isCloseTo(ln(2.0), within(1e-12))
        }

        @Test
        fun `le budget est compté comme par le décodeur d'origine, couches reprises ou non`() {
            for (typed in listOf("bonjuor", "bonjpur")) {
                var renounced = 0
                for (budget in 1..900) {
                    val config = NoisyConfig(nodeBudget = budget)
                    val expected = ReferenceEditDecoder(lexicon, tapModel, config).decode(typed, taps(typed), TapSpatialModel.NONE, 2) == null
                    val fresh = decoder(config)
                    val resumed = decoder(config).also { it.decode(typed.dropLast(1), taps(typed.dropLast(1)), TapSpatialModel.NONE, 2) }

                    for (decoder in listOf(fresh, resumed, fresh)) {
                        assertThat(decoder.decode(typed, taps(typed), TapSpatialModel.NONE, 2) == null).`as`("$typed $budget").isEqualTo(expected)
                    }
                    if (expected) renounced++
                }
                assertThat(renounced).`as`("le seuil est bien encadré").isBetween(1, 899)
            }
        }

        @Test
        fun `une recherche de plus d'un millier d'états garde les mêmes résultats`() {
            val letters = 'a'..'z'
            val all = letters.flatMap { a -> letters.flatMap { b -> letters.map { c -> "$a$b$c" to 1L + (a.code + 3 * b.code + 7 * c.code) % 11 } } }
            val large = LexiconSet(LexiconFixtures.lexicon(all, "fr"))
            val config = NoisyConfig(beam = 3000, nodeBudget = 2_000_000, cacheLimit = 100_000)

            val result = EditDecoder(large, tapModel, config).decode("abc", taps("abc"), TapSpatialModel.NONE, 1)!!
            val expected = ReferenceEditDecoder(large, tapModel, config).decode("abc", taps("abc"), TapSpatialModel.NONE, 1)!!

            assertThat(result.size).isGreaterThan(50)
            assertThat(result.map { it.word }).containsExactlyElementsOf(expected.map { it.word })
            result.zip(expected).forEach { (a, b) -> assertThat(a.score).isCloseTo(b.score, within(1e-9)) }
        }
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
        fun `un signe tapé entre deux lettres n'est pas une frappe en trop`() {
            assertThat(decode("ch'at").map { it.word }).doesNotContain("chat")
        }

        @Test
        fun `un signe tapé ne s'inverse pas avec une lettre`() {
            assertThat(decode("ce'st", maxErrors = 1).map { it.word }).doesNotContain("c'est")
        }

        @Test
        fun `une inversion ne s'ajoute pas à une faute quand une seule est admise`() {
            assertThat(atEdges("cgta").map { it.word }).doesNotContain("chat")
            assertThat(atEdges("gza", maxErrors = 0)).isEmpty()
            assertThat(decode("onjou", maxErrors = 1).map { it.word }).doesNotContain("bonjour")
        }

        @Test
        fun `chaque hypothèse est un mot du lexique, de probabilité finie`() {
            for (typed in listOf("bonjour", "bonjpur", "cest", "chta")) {
                val result = decode(typed)

                assertThat(result).isNotEmpty().allSatisfy {
                    assertThat(words.map { w -> w.first }).contains(it.word)
                    assertThat(it.logPrior).isFinite()
                    assertThat(it.toString()).contains(it.word, "errors=${it.errors}")
                }
            }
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
        fun `le cache n'est élagué qu'au-delà de sa limite, aux préfixes encore utiles`() {
            // « bonjour » lit huit préfixes (de vide à lui-même), « chat » quatre de plus ; seuls ses cinq restent utiles.
            fun cached(limit: Int): Pair<Int, Int> {
                val decoder = decoder(NoisyConfig(cacheLimit = limit))
                fun read(typed: String) = decoder.decode(typed, taps(typed), TapSpatialModel.NONE, 0).let { decoder.cacheSize }
                return read("bonjour") to read("chat")
            }

            assertThat(cached(100)).isEqualTo(8 to 12)
            assertThat(cached(12)).isEqualTo(8 to 12)
            assertThat(cached(8)).isEqualTo(8 to 5)
            assertThat(cached(5)).isEqualTo(0 to 5)
            assertThat(cached(4)).isEqualTo(0 to 0)
        }

        @Test
        fun `une inversion impossible ne lit pas le préfixe qu'elle supposerait`() {
            fun cached(typed: String): Int {
                val decoder = EditDecoder(LexiconSet(LexiconFixtures.lexicon(listOf("ab" to 1L), "fr")), tapModel, NoisyConfig())
                decoder.decode(typed, taps(typed), TapSpatialModel.NONE, 1)
                return decoder.cacheSize
            }

            // « ax » lit vide, « a » et « ab » ; « xa » seulement vide et « a ». Ni « x » (seconde lettre impossible après le
            // préfixe), ni « ax » (première lettre impossible après la seconde).
            assertThat(cached("ax")).isEqualTo(3)
            assertThat(cached("xa")).isEqualTo(2)
        }

        @Test
        fun `une frappe en trop en fin de mot est retirée`() {
            val result = decode("bonn", maxErrors = 1)

            assertThat(result.first().word).isEqualTo("bon")
        }
    }
}
