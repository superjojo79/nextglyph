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

    /** Corpus synthétique déterministe, assez riche pour exercer chaque branche de la mesure (fautes, espaces, mots inconnus). */
    private fun synthetic(language: Language, words: List<String>, unknown: List<String>, sentences: Int): List<String> {
        val random = kotlin.random.Random(7)
        return List(sentences) {
            val count = 4 + random.nextInt(4)
            val picked = List(count) { if (random.nextInt(12) == 0) unknown.random(random) else words.random(random) }
            picked.joinToString(" ").replaceFirstChar { c -> c.uppercase() } + "."
        }
    }

    private val frWords = listOf(
        "le", "la", "de", "un", "une", "est", "et", "les", "des", "en", "que", "pour", "dans", "ce", "il", "qui", "ne", "sur", "se", "pas",
        "plus", "par", "je", "avec", "tout", "faire", "son", "mettre", "autre", "on", "mais", "nous", "comme", "ou", "si", "leur", "y",
        "dire", "elle", "devoir", "avant", "deux", "même", "prendre", "aussi", "celui", "donner", "bien", "où", "fois", "vous", "encore",
        "nouveau", "aller", "cela", "entre", "premier", "vouloir", "déjà", "grand", "mon", "me", "moins", "quelque", "temps", "très",
        "savoir", "falloir", "voir", "demain", "bonjour", "monsieur", "ordinateur", "toujours", "pourquoi", "maison", "voiture", "jardin",
    )
    private val enWords = listOf(
        "the", "of", "and", "to", "in", "is", "you", "that", "it", "he", "was", "for", "on", "are", "as", "with", "his", "they", "at",
        "be", "this", "have", "from", "or", "one", "had", "by", "word", "but", "not", "what", "all", "were", "we", "when", "your", "can",
        "said", "there", "use", "an", "each", "which", "she", "do", "how", "their", "if", "will", "up", "other", "about", "out", "many",
        "then", "them", "these", "so", "some", "her", "would", "make", "like", "him", "into", "time", "has", "look", "two", "more",
        "write", "go", "see", "number", "no", "way", "could", "people", "my", "than", "first", "water", "been", "call", "who", "tomorrow",
    )

    private fun richInputs(): List<SpaceInput> {
        val fr = frWords.mapIndexed { i, w -> "$w\t${1_000_000L / (i + 1)}" }
        val en = enWords.mapIndexed { i, w -> "$w\t${1_000_000L / (i + 1)}" }
        val frCorpus = synthetic(Language.FR, frWords, listOf("zorglub", "xyzzy", "kikoo"), 150)
        val enCorpus = synthetic(Language.EN, enWords, listOf("zorglub", "xyzzy", "lolz"), 150)
        return listOf(
            input(Language.FR, fr, frCorpus, KeyboardLayout.AZERTY, model(*frCorpus.map { it.trimEnd('.').lowercase() }.toTypedArray())),
            input(Language.EN, en, enCorpus, KeyboardLayout.QWERTY),
        )
    }

    private val rich = NoisyChannelConfig(
        sentences = 150, unknownSentences = 150, sigmas = listOf(0.3, 0.45), maxErrors = listOf(1, 2, 3), thresholds = listOf(0.5, 0.9),
        extremeWords = 120, extremeVariants = listOf(ExtremeVariant("spec", 0.0), ExtremeVariant("élargi", 0.3)), threads = 2,
    )

    @Nested
    inner class HappyPath {
        @Test
        fun `le rapport d'un corpus synthétique est reproductible à l'octet près`() {
            // La ligne de configuration recopie les réglages du moteur : elle changerait sans que la mesure change.
            val report = NoisyChannelAnalysis(rich).run(richInputs()).lines().filterNot { it.startsWith("Configuration :") }.joinToString("\n")
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(report.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

            println("DIGEST $digest")
            assertThat(digest).isEqualTo(GOLDEN_DIGEST)
        }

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

    private companion object {
        /** Empreinte SHA-256 du rapport de [rich] ; à régénérer (voir le message d'échec) quand la mesure change volontairement. */
        const val GOLDEN_DIGEST = "c600a78c8e107af4a95cdaa55523a6fe22eb10b8655992bafdffbbfc2eaa3cb1"
    }
}
