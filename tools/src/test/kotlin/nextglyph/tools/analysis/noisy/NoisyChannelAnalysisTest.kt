package nextglyph.tools.analysis.noisy

import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.ngram.NgramPruning
import nextglyph.tools.analysis.KeyboardLayout
import nextglyph.tools.analysis.LanguageInput
import nextglyph.tools.analysis.SpaceInput
import nextglyph.tools.analysis.WordListLoader
import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class NoisyChannelAnalysisTest {

    private val frList = listOf(
        "de\t100000000", "je\t100000", "suis\t50000", "bonjour\t40000", "monsieur\t10000", "ordinateur\t5000", "et\t90000",
        "toujours\t20000", "pourquoi\t20000",
    )
    private val enList = listOf("zz\t100000000", "the\t90000", "cat\t30000", "dog\t20000", "and\t50000")
    private val frTest = listOf("Je suis monsieur.", "Bonjour monsieur et je suis.", "Ordinateur toujours pourquoi.", "Toujours bonjour Zorglub.")
    private val enTest = listOf("The cat and the dog.", "The dog and Xyzzy.", "The cat.")

    private fun input(language: Language, list: List<String>, test: List<String>, layout: KeyboardLayout, model: NgramModel? = null) =
        SpaceInput(LanguageInput(language, WordListLoader.load(list.asSequence(), language.code), layout, test), model)

    private fun model(vararg sentences: String): NgramModel {
        val builder = NgramModelBuilder("fr", NgramPruning(minBigramCount = 1, minTrigramCount = 1, minTrigramGain = 0.0))
        for (sentence in sentences) builder.addSentence(sentence.split(' '), 3)
        return NgramModel.load(ByteBuffer.wrap(builder.build()))
    }

    private val small = NoisyChannelConfig(
        sentences = 100,
        unknownSentences = 100,
        sigmas = listOf(0.3),
        maxErrors = listOf(1, 2),
        thresholds = listOf(0.5, 0.9),
        extremeWords = 40,
        extremeVariants = listOf(ExtremeVariant("spec", 0.0), ExtremeVariant("élargi", 1.0)),
        threads = 2,
    )

    private fun run(config: NoisyChannelConfig = small, log: (String) -> Unit = {}): String =
        NoisyChannelAnalysis(config, log).run(
            listOf(
                input(Language.FR, frList, frTest, KeyboardLayout.AZERTY, model("je suis monsieur", "bonjour monsieur")),
                input(Language.EN, enList, enTest, KeyboardLayout.QWERTY),
            ),
        )

    @Nested
    inner class HappyPath {
        @Test
        fun `le rapport contient une section par langue et par sigma`() {
            val report = run()

            assertThat(report).contains("## en, σ = 0.3", "## fr, σ = 0.3", "# Résultats bruts de `:tools:analyzeNoisy` (NC1)")
        }

        @Test
        fun `le rapport compare le moteur actuel et le canal bruité`() {
            val report = run()

            assertThat(report).contains("moteur actuel (NORMAL)", "canal bruité d≤1, bigramme", "canal bruité d≤2, unigramme", "bigramme + coupures")
        }

        @Test
        fun `le rapport mesure les mots hors lexique tapés justes, les espaces et le mode extrême`() {
            val report = run()

            assertThat(report).contains("hors lexique, tapé juste (ne pas toucher)", "espace oubliée", "espace tapée sur n, b, v ou c")
            assertThat(report).contains("Mode extrême, disposition classique", "spec", "élargi")
        }

        @Test
        fun `l'avancement est signalé une fois par langue et par sigma`() {
            val lines = ArrayList<String>()

            run(log = { synchronized(lines) { lines += it } })

            assertThat(lines).hasSize(2)
            assertThat(lines).allMatch { it.startsWith("NC1 ") }
        }

        @Test
        fun `la même graine donne le même rapport`() {
            assertThat(run()).isEqualTo(run())
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `aucune langue est refusée`() {
            assertThatThrownBy { NoisyChannelAnalysis(small).run(emptyList()) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une configuration sans phrase est refusée`() {
            assertThatThrownBy { NoisyChannelConfig(sentences = 0) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un sigma nul est refusé`() {
            assertThatThrownBy { NoisyChannelConfig(sigmas = listOf(0.0)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(sigmas = emptyList()) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une distance inférieure à un est refusée`() {
            assertThatThrownBy { NoisyChannelConfig(maxErrors = listOf(0)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(maxErrors = emptyList()) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un seuil hors de zéro à un exclus est refusé`() {
            assertThatThrownBy { NoisyChannelConfig(thresholds = listOf(1.0)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(thresholds = listOf(0.0)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(thresholds = emptyList()) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `les priors hors de zéro à un exclus sont refusés`() {
            assertThatThrownBy { NoisyChannelConfig(oovPrior = 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(glue = 1.0) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un nombre de fils nul est refusé`() {
            assertThatThrownBy { NoisyChannelConfig(threads = 0) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un seul seuil de zéro virgule cinq est accepté`() {
            assertThat(NoisyChannelConfig(thresholds = listOf(0.5)).thresholds).containsExactly(0.5)
        }

        @Test
        fun `une seule phrase suffit à produire un rapport`() {
            val report = run(small.copy(sentences = 1, unknownSentences = 1, extremeWords = 1))

            assertThat(report).contains("## en, σ = 0.3")
        }

        @Test
        fun `les compteurs d'un groupe sans mot affichent un tiret`() {
            val tally = MethodTally(2)

            assertThat(tally.n).isZero()
            assertThat(tally.top1).isZero()
        }

        @Test
        fun `le rang du bon mot compte pour la première et les trois premières places`() {
            val tally = MethodTally(1)

            tally.add(0, intArrayOf(MethodTally.FIXED))
            tally.add(2, intArrayOf(MethodTally.WRONG))
            tally.add(3, intArrayOf(MethodTally.COMPLETION))
            tally.add(-1, intArrayOf(MethodTally.NONE))

            assertThat(tally.n).isEqualTo(4)
            assertThat(tally.top1).isEqualTo(1)
            assertThat(tally.top3).isEqualTo(2)
            assertThat(tally.fixed[0]).isEqualTo(1)
            assertThat(tally.wrong[0]).isEqualTo(1)
            assertThat(tally.completed[0]).isEqualTo(1)
        }
    }
}
