package nextglyph.engine.glide

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.exp
import kotlin.math.ln

/** Le modèle minuscule est tiré au hasard : les attentes sont calculées avec le décodeur, pas supposées. */
class GlideTyperTest {

    private val network = GlideNetwork.load(GlideFixtures.tinyModel())
    private val config = GlideDecoding(startRadius = 20.0, endRadius = 20.0, margin = 1e3)

    private val english = GlideFixtures.set("en", "as" to 10L, "hello" to 10L, "help" to 10L, "we" to 500L)
    private val french = GlideFixtures.set("fr", "as" to 1L, "merci" to 100L, "l'" to 50L, "ami" to 50L)

    private val trace = GlideTrace(GlideFixtures.ideal("help", 20), GlideFixtures.layout)

    private fun typer(vararg languages: String, models: Boolean = false, nodeLimit: Int = 1_000) = GlideTyper(
        network,
        languages.associateWith { if (it == "en") english else french },
        if (models) mapOf("en" to GlideFixtures.model("you as")) else emptyMap(),
        config,
        nodeLimit,
    )

    private fun request(previous: String? = null, vararg weights: Pair<String, Double>) =
        GlideRequest(previous, if (weights.isEmpty()) mapOf("en" to 1.0) else weights.toMap())

    /** Décodage direct de l'anglais, sans le [GlideTyper]. */
    private fun direct(): Map<String, GlideCandidate> {
        val points = GlideGeometry.resample(trace.points, config.points)
        val columns = LearnedColumns(network.logProbabilities(points, GlideFixtures.layout.letterCentres), config.keyBonus)
        return GlideDecoder(english, config).decode(points, columns, GlideFixtures.layout).associateBy { it.key }
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `rend les mots du décodeur, du meilleur au moins bon`() {
            val words = typer("en").read(trace, request(), limit = 10)
            val direct = direct()

            assertThat(words.map { it.key }).containsExactlyInAnyOrderElementsOf(direct.keys)
            assertThat(words.map { it.score }).isSortedAccordingTo(reverseOrder())
            for (word in words) {
                val candidate = direct.getValue(word.key)
                assertThat(word.language).isEqualTo("en")
                assertThat(word.elision).isEmpty()
                assertThat(word.logUnigram).isEqualTo(candidate.logUnigram)
                assertThat(word.score).isCloseTo(-candidate.spatial + 0.7 * candidate.logUnigram, offset(1e-9))
                assertThat(word.keys).isEqualTo(GlideLayout.keysOf(word.key).size)
            }
        }

        @Test
        fun `le mot précédent ajoute les bigrammes de la langue`() {
            val word = typer("en", models = true).read(trace, request("you"), limit = 10).single { it.key == "as" }
            val candidate = direct().getValue("as")
            val bigram = GlideFixtures.model("you as").bigramProbability("you", "as")

            assertThat(bigram).isPositive()
            assertThat(word.score).isCloseTo(-candidate.spatial + 0.7 * ln(0.7 * bigram + 0.3 * exp(candidate.logUnigram)), offset(1e-9))
        }

        @Test
        fun `le poids de la langue est ajouté au score`() {
            val full = typer("en").read(trace, request()).associateBy { it.key }
            val half = typer("en").read(trace, request(null, "en" to 0.5)).associateBy { it.key }

            for ((key, word) in half) assertThat(word.score).isCloseTo(full.getValue(key).score + 0.7 * ln(0.5), offset(1e-9))
        }

        @Test
        fun `une clé des deux langues garde son meilleur score`() {
            val bilingual = typer("en", "fr")

            val mostlyEnglish = bilingual.read(trace, request(null, "en" to 0.99, "fr" to 0.01), limit = 20)
            val mostlyFrench = bilingual.read(trace, request(null, "en" to 1e-9, "fr" to 1.0), limit = 20)

            assertThat(mostlyEnglish.map { it.key }).doesNotHaveDuplicates().contains("as", "merci", "hello")
            assertThat(mostlyEnglish.single { it.key == "as" }.language).isEqualTo("en")
            assertThat(mostlyFrench.single { it.key == "as" }.language).isEqualTo("fr")
        }

        @Test
        fun `une élision garde son élision et ses touches`() {
            val word = typer("fr").read(trace, request(null, "fr" to 1.0), limit = 20).single { it.key == "l'ami" }

            assertThat(word.elision).isEqualTo("l'")
            assertThat(word.keys).isEqualTo(4)
        }

        @Test
        fun `un mot court et fréquent peut venir d'un trait vers le haut`() {
            val word = typer("en").read(trace, request(), limit = 10).single { it.key == "we" }

            assertThat(GlideTyper.isUpStrokeWord(word)).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse une limite nulle, un tracé vide ou un cache sans nœud`() {
            assertThatThrownBy { typer("en").read(trace, request(), limit = 0) }.hasMessageContaining("un mot")
            assertThatThrownBy { typer("en").read(GlideTrace(emptyList(), GlideFixtures.layout), request()) }.hasMessageContaining("vide")
            assertThatThrownBy { typer("en", nodeLimit = 0) }.hasMessageContaining("nœud")
        }

        @Test
        fun `sans langue de poids non nul rien n'est lu`() {
            assertThat(typer("en").read(trace, request(null, "en" to 0.0))).isEmpty()
            assertThat(typer("en").read(trace, request(null, "es" to 1.0))).isEmpty()
            assertThat(typer("en", "fr").read(trace, request()).map { it.language }).containsOnly("en")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `rend quatre mots par défaut, ou la limite demandée`() {
            val typer = typer("en", "fr")
            val request = request(null, "en" to 0.5, "fr" to 0.5)

            assertThat(typer.read(trace, request)).hasSize(4)
            assertThat(typer.read(trace, request, limit = 1)).containsExactly(typer.read(trace, request).first())
        }

        @Test
        fun `les caches vidés ne changent pas le résultat`() {
            val typer = typer("en")
            val first = typer.read(trace, request())

            typer.forget()

            assertThat(typer.read(trace, request())).isEqualTo(first)
        }

        @Test
        fun `un trait vers le haut demande deux touches et au moins un millième des mots`() {
            val word = GlideWord("de", "", "fr", 0.0, ln(1e-3), 2)

            assertThat(GlideTyper.isUpStrokeWord(word)).isTrue()
            assertThat(GlideTyper.isUpStrokeWord(word.copy(logUnigram = ln(0.99e-3)))).isFalse()
            assertThat(GlideTyper.isUpStrokeWord(word.copy(keys = 3))).isFalse()
            assertThat(GlideTyper.isUpStrokeWord(word.copy(keys = 1))).isFalse()
        }
    }
}
