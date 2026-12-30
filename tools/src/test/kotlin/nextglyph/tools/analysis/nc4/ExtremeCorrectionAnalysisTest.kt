package nextglyph.tools.analysis.nc4

import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.ngram.NgramPruning
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.predict.Prudence
import nextglyph.tools.analysis.nc2.StructureRates
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.random.Random

class ExtremeCorrectionAnalysisTest {

    private val words = listOf("je", "suis", "monsieur", "le", "chat", "dort", "bien", "toujours", "maison", "jardin")

    private fun lexicons(): Map<String, LexiconSet> = mapOf(
        "fr" to LexiconLanguage.assemble(
            "fr",
            LexiconLanguage.files("fr").map { file ->
                val builder = LexiconBuilder(file.language)
                for ((i, word) in words.withIndex()) builder.add(word, 1000L + i)
                builder.build()
            },
        ),
    )

    private val exact = Nc4Config(
        sigmas = listOf(0.0), rates = StructureRates(0.0, 0.0, 0.0), threads = 1, prudences = listOf(Prudence.NORMAL),
    )

    private fun analysis(config: Nc4Config = exact) = ExtremeCorrectionAnalysis(::lexicons, { emptyMap() }, config)

    private val english = listOf("the", "cat", "sleeps", "very", "well", "garden", "house", "always")

    private fun both(): Map<String, LexiconSet> = lexicons() + (
        "en" to LexiconLanguage.assemble(
            "en",
            LexiconLanguage.files("en").map { file ->
                val builder = LexiconBuilder(file.language)
                for ((i, word) in english.withIndex()) builder.add(word, 1000L + i)
                builder.build()
            },
        )
        )

    private fun models(): Map<String, NgramModel> = listOf("fr" to words, "en" to english).associate { (language, list) ->
        val builder = NgramModelBuilder(language, NgramPruning(minBigramCount = 1, minTrigramCount = 1, minTrigramGain = 0.0))
        repeat(5) { builder.addSentence(list, 2) }
        language to NgramModel.load(ByteBuffer.wrap(builder.build()))
    }

    private fun noisy() = ExtremeCorrectionAnalysis(
        ::both, ::models, exact.copy(rates = StructureRates(0.05, 0.05, 0.1), seed = 11),
    )

    private val noisySentences = listOf(
        sentence("je", "suis", "monsieur"),
        Nc4Sentence("en", listOf(Nc4Word("the"), Nc4Word("cat"), Nc4Word("sleeps"), Nc4Word("very"), Nc4Word("well"))),
        Nc4Sentence("fr", listOf(Nc4Word("le"), Nc4Word("chat"), Nc4Word("12", typed = false), Nc4Word("dort"), Nc4Word("bien"))),
        sentence("toujours", "maison", "jardin", "zorglub", "kiwi"),
        Nc4Sentence("en", listOf(Nc4Word("always"), Nc4Word("garden"), Nc4Word("house"), Nc4Word("quokka"))),
        sentence("je", "suis", "toujours", "bien", "chat"),
    )

    private fun sentence(vararg texts: String) = Nc4Sentence("fr", texts.map { Nc4Word(it) })

    /** Tirages imposés, puis 0,99 (aucune faute) ; [up] : le voisin suivant de la grille plutôt que le précédent. */
    private class Script(private val draws: List<Double>, private val up: Boolean = true) : Random() {
        private var next = 0
        override fun nextBits(bitCount: Int): Int = 0
        override fun nextDouble(): Double = draws.getOrElse(next++) { 0.99 }
        override fun nextBoolean(): Boolean = up
    }

    private fun intentions(word: String, rates: StructureRates, random: Random): String =
        analysis(exact.copy(rates = rates)).intentions(word, random).joinToString("")

    private fun row(tally: Nc4Tally, after: Nc4Tally = tally, prudence: Prudence = Prudence.NORMAL, sigma: Double = 0.25) =
        Nc4Result(ExtremeLayoutKind.entries.first(), prudence, sigma, tally, after)

    @Nested
    inner class HappyPath {
        @Test
        fun `des frappes exactes écrivent les mots voulus sur les deux dispositions, sans les changer`() {
            val sentences = listOf(sentence("je", "suis", "bien"), sentence("le", "chat", "dort"))

            for (kind in ExtremeLayoutKind.entries) {
                for (correction in listOf(false, true)) {
                    val tally = analysis().replay(sentences, kind, Prudence.NORMAL, 0.0, correction)

                    assertThat(tally).`as`("$kind $correction")
                        .isEqualTo(Nc4Tally(words = 6, knownRight = 6))
                }
            }
        }

        @Test
        fun `avec des inversions, des fautes sont comptées et le moteur en corrige`() {
            val config = exact.copy(rates = StructureRates(0.0, 0.0, 0.5))
            val sentences = List(6) { sentence("monsieur", "toujours", "maison", "jardin") }
            val kind = ExtremeLayoutKind.entries.first()

            val before = analysis(config).replay(sentences, kind, Prudence.BOLD, 0.0, false)
            val after = analysis(config).replay(sentences, kind, Prudence.BOLD, 0.0, true)

            assertThat(before.words).isEqualTo(24)
            assertThat(before.faults).isPositive()
            assertThat(before.fixed).isPositive()
            assertThat(after.words).isEqualTo(before.words)
            assertThat(after.faults).isEqualTo(before.faults)
            assertThat(after.wrong).isLessThanOrEqualTo(before.wrong)
        }

        @Test
        fun `à graine fixée, les frappes simulées et le texte obtenu sont reproduits mot à mot`() {
            val log = ArrayList<String>()

            for (kind in ExtremeLayoutKind.entries) {
                val tally = noisy().replay(noisySentences, kind, Prudence.BOLD, 0.35, true) { typed, result -> log.add("$typed>$result") }
                log.add("${kind.name} ${tally.words} ${tally.faults} ${tally.fixed} ${tally.wrong} ${tally.knownRightChanged}/${tally.knownRight} ${tally.unknownRightChanged}/${tally.unknownRight}")
            }

            assertThat(log).containsExactly(
                *(
                    "je>je suis>suis oonqeeur>oonqeeur the>the ch>chat sleep>sleeps evry>evry well>well le>le " +
                    "hous>house odrt>odrt bien>bien toujourss>toujours maison>maison jardin>jardin " +
                    "sleepsb>sleeps kiw>kiw lewat>lewat bienen>bienen house>house uqpka>uqpka jee>je suis>suis " +
                    "toujour>toujours bien>bien gard>garden"
                    ).split(' ').toTypedArray(),
                "CLASSIC 26 15 4 4 0/11 0/0",
                *(
                    "je>je suis>suis chatreui>chatreui the>the ca>cat sleep>sleeps veryz>veryz welll>well le>le " +
                    "hous>house odrt>odrt bien>bien toujourss>toujours maiso>maison jardin>jardin " +
                    "yorgkub>yorgkub lei>le levax>levax pjrden>pjrden house>house verya>very jee>je suis>suis " +
                    "toujour>toujours bie>bien catt>cat"
                    ).split(' ').toTypedArray(),
                "ALPHABETIC 26 18 8 4 0/8 0/0",
            )
        }

        @Test
        fun `à graine fixée, chaque réglage garde son décompte et son texte`() {
            val prints = ArrayList<String>()

            for (kind in ExtremeLayoutKind.entries) {
                for (prudence in Prudence.entries) {
                    for (correction in listOf(false, true)) {
                        val log = ArrayList<String>()
                        val t = noisy().replay(noisySentences, kind, prudence, 0.35, correction) { typed, result -> log.add("$typed>$result") }
                        prints.add("${kind.name} ${prudence.name} $correction ${t.faults} ${t.fixed} ${t.wrong} ${log.joinToString(" ").hashCode()}")
                    }
                }
            }

            // Disposition, prudence, correction, fautes, corrigées juste, corrections fausses, empreinte du texte mot à mot.
            assertThat(prints).containsExactly(
                "CLASSIC CAUTIOUS false 15 6 4 1542797995",
                "CLASSIC CAUTIOUS true 15 4 4 818674483",
                "CLASSIC NORMAL false 15 6 4 1542797995",
                "CLASSIC NORMAL true 15 4 4 818674483",
                "CLASSIC BOLD false 15 6 4 1542797995",
                "CLASSIC BOLD true 15 4 4 818674483",
                "ALPHABETIC CAUTIOUS false 18 10 4 680089287",
                "ALPHABETIC CAUTIOUS true 18 8 3 -298968909",
                "ALPHABETIC NORMAL false 18 10 4 680089287",
                "ALPHABETIC NORMAL true 18 8 4 -979475487",
                "ALPHABETIC BOLD false 18 10 4 680089287",
                "ALPHABETIC BOLD true 18 8 4 -979475487",
            )
        }

        @Test
        fun `la mesure rend un résultat par disposition, écart-type et prudence et annonce sa progression`() {
            val config = exact.copy(sigmas = listOf(0.0, 0.1), prudences = listOf(Prudence.CAUTIOUS, Prudence.BOLD), threads = 2)
            val progress = ArrayList<String>()

            val results = analysis(config).run(listOf(sentence("le", "chat")), progress::add)

            assertThat(results.map { Triple(it.kind, it.sigma, it.prudence) }).containsExactlyElementsOf(
                ExtremeLayoutKind.entries.flatMap { kind ->
                    listOf(0.0, 0.1).flatMap { sigma -> listOf(Prudence.CAUTIOUS, Prudence.BOLD).map { Triple(kind, sigma, it) } }
                },
            )
            assertThat(results).allSatisfy { assertThat(listOf(it.before.words, it.after.words)).containsExactly(2, 2) }
            assertThat(progress).hasSize(results.size)
            assertThat(progress.first()).isEqualTo("NC4 ${ExtremeLayoutKind.entries.first().name} σ 0.0 CAUTIOUS")
        }

        @Test
        fun `le décompte distingue les fautes corrigées, les corrections fausses et les mots justes changés`() {
            assertThat(Nc4Tally.of("chat", "caht", "chat", true)).isEqualTo(Nc4Tally(words = 1, faults = 1, fixed = 1))
            assertThat(Nc4Tally.of("chat", "caht", "caht", true)).isEqualTo(Nc4Tally(words = 1, faults = 1))
            assertThat(Nc4Tally.of("chat", "caht", "char", true)).isEqualTo(Nc4Tally(words = 1, faults = 1, wrong = 1))
            assertThat(Nc4Tally.of("chat", "chat", "chat", true)).isEqualTo(Nc4Tally(words = 1, knownRight = 1))
            assertThat(Nc4Tally.of("chat", "chat", "char", true))
                .isEqualTo(Nc4Tally(words = 1, wrong = 1, knownRight = 1, knownRightChanged = 1))
            assertThat(Nc4Tally.of("zyx", "yzx", "yzx", false)).isEqualTo(Nc4Tally(words = 1, faults = 1))
            assertThat(Nc4Tally.of("zyx", "zyx", "zyx", false)).isEqualTo(Nc4Tally(words = 1, unknownRight = 1))
            assertThat(Nc4Tally.of("zyx", "zyx", "zut", false))
                .isEqualTo(Nc4Tally(words = 1, wrong = 1, unknownRight = 1, unknownRightChanged = 1))
        }

        @Test
        fun `les décomptes s'additionnent champ par champ`() {
            val a = Nc4Tally(1, 2, 3, 4, 5, 6, 7, 8)
            val b = Nc4Tally(10, 20, 30, 40, 50, 60, 70, 80)

            assertThat(a + b).isEqualTo(Nc4Tally(11, 22, 33, 44, 55, 66, 77, 88))
        }

        @Test
        fun `le rapport donne une ligne par état et un verdict par disposition`() {
            val before = Nc4Tally(words = 10, faults = 4, fixed = 2, wrong = 3, knownRight = 5, unknownRight = 1, unknownRightChanged = 1)
            val after = before.copy(fixed = 3, wrong = 1, knownRightChanged = 2, unknownRightChanged = 0)
            val kind = ExtremeLayoutKind.entries.first()

            val report = ExtremeCorrectionAnalysis.render(listOf(row(before, after)), Nc4Config())

            assertThat(report).contains(
                "| ${kind.name} | NORMAL | 0.25 | avant | 10 | 4 | 2 | 3 | 0/5 | 1/1 |\n",
                "| ${kind.name} | NORMAL | 0.25 | après | 10 | 4 | 3 | 1 | 2/5 | 0/1 |\n",
                "- ${kind.name} : critère respecté à tous les réglages.\n",
            )
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `des réglages hors limites sont refusés`() {
            assertThatThrownBy { Nc4Config(sentences = 0) }.hasMessageContaining("Au moins une phrase")
            assertThatThrownBy { Nc4Config(unknownSentences = -1) }.hasMessageContaining("négatif")
            assertThatThrownBy { Nc4Config(sigmas = emptyList()) }.hasMessageContaining("écarts-types")
            assertThatThrownBy { Nc4Config(sigmas = listOf(-0.1)) }.hasMessageContaining("écarts-types")
            assertThatThrownBy { Nc4Config(sigmas = listOf(Double.POSITIVE_INFINITY)) }.hasMessageContaining("écarts-types")
            assertThatThrownBy { Nc4Config(threads = 0) }.hasMessageContaining("un fil")
            assertThatThrownBy { Nc4Config(prudences = emptyList()) }.hasMessageContaining("une prudence")
        }

        @Test
        fun `une mesure sans phrase est refusée`() {
            assertThatThrownBy { analysis().run(emptyList()) }.hasMessageContaining("Aucune phrase à taper.")
            assertThat(analysis().run(listOf(sentence("le")))).hasSize(ExtremeLayoutKind.entries.size)
        }

        @Test
        fun `un critère non respecté nomme les réglages fautifs`() {
            val base = Nc4Tally(words = 10, wrong = 2, unknownRightChanged = 1)
            val kind = ExtremeLayoutKind.entries.first()
            val moreWrong = row(base, base.copy(wrong = 3), Prudence.CAUTIOUS, 0.35)
            val moreDamaged = row(base, base.copy(unknownRightChanged = 2), Prudence.BOLD)

            assertThat(moreWrong.accepted).isFalse()
            assertThat(moreDamaged.accepted).isFalse()
            assertThat(ExtremeCorrectionAnalysis.render(listOf(moreWrong, row(base), moreDamaged), Nc4Config()))
                .contains("- ${kind.name} : critère non respecté (CAUTIOUS σ 0.35, BOLD σ 0.25).\n")
        }

        @Test
        fun `l'erreur d'un rejeu est rendue telle quelle`() {
            val broken = ExtremeCorrectionAnalysis(::lexicons, { error("modèle illisible") }, exact)

            assertThatThrownBy { broken.run(listOf(sentence("le"))) }
                .isExactlyInstanceOf(IllegalStateException::class.java)
                .hasMessage("modèle illisible")
        }

        @Test
        fun `les fils de la mesure s'arrêtent avec elle`() {
            val workers = java.util.Collections.synchronizedSet(HashSet<Thread>())
            val tracked = ExtremeCorrectionAnalysis({ workers.add(Thread.currentThread()); lexicons() }, { emptyMap() }, exact)

            tracked.run(listOf(sentence("le")))

            assertThat(workers).isNotEmpty().allSatisfy {
                it.join(5_000)
                assertThat(it.isAlive).isFalse()
            }
        }

        @Test
        fun `un mot dont toutes les lettres sont sautées n'est pas compté`() {
            val config = exact.copy(rates = StructureRates(omission = 0.5, insertion = 0.0, transposition = 0.0))
            val typed = ArrayList<String>()
            val sentences = listOf(sentence(*Array(40) { "le" }))

            val tally = analysis(config).replay(sentences, ExtremeLayoutKind.entries.first(), Prudence.NORMAL, 0.0, false) { letters, _ ->
                typed.add(letters)
            }

            assertThat(typed).hasSizeLessThan(40).allSatisfy { assertThat(it).isNotEmpty() }
            assertThat(tally.words).isEqualTo(typed.size)
        }

        @Test
        fun `un mot hors lexique tapé juste est compté à part, de a à z`() {
            for (kind in ExtremeLayoutKind.entries) {
                val tally = analysis().replay(listOf(sentence("zaza", "chat")), kind, Prudence.CAUTIOUS, 0.0, false)

                assertThat(tally).`as`(kind.name).isEqualTo(Nc4Tally(words = 2, knownRight = 1, unknownRight = 1))
            }
        }

        @Test
        fun `le verdict d'une disposition ignore les refus de l'autre`() {
            val base = Nc4Tally(words = 10, wrong = 2)
            val (first, second) = ExtremeLayoutKind.entries
            val results = listOf(
                Nc4Result(first, Prudence.NORMAL, 0.25, base, base.copy(wrong = 3)),
                Nc4Result(second, Prudence.NORMAL, 0.25, base, base),
            )

            assertThat(ExtremeCorrectionAnalysis.render(results, Nc4Config())).contains(
                "- ${first.name} : critère non respecté (NORMAL σ 0.25).\n",
                "- ${second.name} : critère respecté à tous les réglages.\n",
            )
        }

        @Test
        fun `un mot écrit d'office n'est ni tapé ni compté`() {
            val sentences = listOf(Nc4Sentence("fr", listOf(Nc4Word("12", typed = false), Nc4Word("chat"))))

            val tally = analysis().replay(sentences, ExtremeLayoutKind.entries.first(), Prudence.NORMAL, 0.0, true)

            assertThat(tally).isEqualTo(Nc4Tally(words = 1, knownRight = 1))
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un critère à égalité avec l'état précédent est respecté`() {
            val base = Nc4Tally(words = 10, fixed = 2, wrong = 2, unknownRightChanged = 1)

            assertThat(row(base).accepted).isTrue()
            assertThat(row(base, base.copy(fixed = 0, wrong = 1, unknownRightChanged = 0)).accepted).isTrue()
        }

        @Test
        fun `les réglages les plus petits sont acceptés`() {
            val config = Nc4Config(sentences = 1, unknownSentences = 0, sigmas = listOf(0.0), threads = 1, prudences = listOf(Prudence.BOLD))

            assertThat(config.sentences).isEqualTo(1)
            assertThat(config.unknownSentences).isZero()
        }

        @Test
        fun `sans faute tirée, les frappes voulues sont les lettres du mot`() {
            assertThat(intentions("chat", StructureRates(0.0, 0.0, 0.0), Script(listOf(0.0, 0.0, 0.0, 0.0)))).isEqualTo("chat")
        }

        @Test
        fun `chaque faute de structure occupe son intervalle de tirage`() {
            val rates = StructureRates(0.25, 0.25, 0.25)

            assertThat(intentions("chat", rates, Script(listOf(0.0)))).isEqualTo("hat")
            assertThat(intentions("chat", rates, Script(listOf(0.25)))).isEqualTo("cdhat")
            assertThat(intentions("chat", rates, Script(listOf(0.25), up = false))).isEqualTo("cbhat")
            assertThat(intentions("chat", rates, Script(listOf(0.5)))).isEqualTo("hcat")
            assertThat(intentions("chat", rates, Script(listOf(0.75)))).isEqualTo("chat")
        }

        @Test
        fun `au bord de la grille, la frappe en trop répète la lettre`() {
            val rates = StructureRates(0.0, 0.5, 0.0)

            assertThat(intentions("ab", rates, Script(listOf(0.0), up = false))).isEqualTo("aab")
            assertThat(intentions("za", rates, Script(listOf(0.0)))).isEqualTo("zza")
        }

        @Test
        fun `la frappe en trop peut atteindre la première et la dernière lettre`() {
            val rates = StructureRates(0.0, 0.5, 0.0)

            assertThat(intentions("bc", rates, Script(listOf(0.0), up = false))).isEqualTo("bac")
            assertThat(intentions("ya", rates, Script(listOf(0.0)))).isEqualTo("yza")
        }

        @Test
        fun `un mot vide ne demande aucune frappe`() {
            assertThat(intentions("", StructureRates(), Script(emptyList()))).isEmpty()
        }

        @Test
        fun `des frappes très dispersées hors des lettres sont visées de nouveau`() {
            val log = ArrayList<String>()

            noisy().replay(noisySentences.take(3), ExtremeLayoutKind.entries.first(), Prudence.CAUTIOUS, 1.5, true) { typed, _ ->
                log.add(typed)
            }

            assertThat(log).containsExactly(
                *"je rkie kyodhlque ver wel dortpw chat suis le thebi alway house".split(' ').toTypedArray(),
            )
        }

        @Test
        fun `la dernière lettre ne s'inverse pas et un mot d'une lettre n'a pas de faute`() {
            val rates = StructureRates(0.0, 0.0, 0.5)

            assertThat(intentions("ab", rates, Script(listOf(0.9, 0.0)))).isEqualTo("ab")
            assertThat(intentions("a", StructureRates(0.5, 0.0, 0.0), Script(listOf(0.0)))).isEqualTo("a")
        }
    }
}
