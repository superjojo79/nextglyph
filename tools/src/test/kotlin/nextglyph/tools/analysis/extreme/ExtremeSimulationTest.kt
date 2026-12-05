package nextglyph.tools.analysis.extreme

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.LanguageState
import nextglyph.engine.predict.Predictor
import nextglyph.tools.analysis.WordListLoader
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Tokenizer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeSimulationTest {

    private val config = ExtremeConfig(sigmas = listOf(0.2, 0.35), cacheSize = 100)

    // « a » est presque toujours suivi de « b » : après « a », seule « b » est active (ε ≥ 0,1 %) ; « ac » est bloqué.
    private val frList = listOf("ab\t100000", "ac\t1", "il\t5000", "voit\t3000", "paris\t100", "l'\t900", "ecole\t800")
    private val enList = listOf("the\t1000", "cat\t300")

    private fun frScenario(): Pair<ExtremeScenario, LanguageState> {
        val lexicon = WordListLoader.load(frList.asSequence(), "fr")
        val predictor = Predictor(mapOf("fr" to LexiconSet(lexicon)), KeyboardLayouts.AZERTY, cacheSize = 100)
        return ExtremeScenario("fr", predictor, LayoutKind.AZERTY, stateful = false, config = config) to predictor.initialLanguageState("fr")
    }

    private fun play(text: String): ScenarioStats {
        val (scenario, state) = frScenario()
        scenario.sentence(text, Tokenizer(Language.FR), state)
        return scenario.stats
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `un mot complété dès sa première lettre s'arrête là`() {
            val stats = play("ab")

            // « a » seul : « ab » domine ; la lettre tapée puis l'espace.
            assertThat(stats.typedWords).isEqualTo(1)
            assertThat(stats.letters).isEqualTo(2)
            assertThat(stats.typedLetters).isEqualTo(1)
            assertThat(stats.stoppedEarly).isEqualTo(1)
            assertThat(stats.compact.taps).isEqualTo(2)
            assertThat(stats.extreme[0].taps).isEqualTo(2)
            assertThat(stats.extreme[0].words).isEqualTo(1)
            assertThat(stats.calm.words).isEqualTo(1)
        }

        @Test
        fun `la première lettre n'est jamais filtrée`() {
            val stats = play("il")

            val first = stats.active[0][0]
            assertThat(first.count).isEqualTo(1)
            assertThat(first.mean).isEqualTo(27.0)
        }

        @Test
        fun `après une lettre quasi certaine une seule lettre reste active et sa zone est toute la grille`() {
            val stats = play("ab")

            // Position 2 : seule « b » reste active, à ε ≥ 0,1 %.
            assertThat(stats.active[0][1].mean).isEqualTo(1.0)
            assertThat(stats.active[3][1].mean).isEqualTo(1.0)
            assertThat(stats.zoneArea[0][PositionedHistogram.ALL].count).isEqualTo(1)
            assertThat(stats.zoneArea[0][0].mean).isGreaterThan(0.0)
        }

        @Test
        fun `un mot du dictionnaire dont une lettre est sous epsilon est bloqué et fait appuyer sur la touche d'échappatoire`() {
            val stats = play("ac")

            for (e in config.epsilons.indices) {
                assertThat(stats.blocked[e].totalOccurrences).isEqualTo(1)
                assertThat(stats.blocked[e].occurrences(WordKind.OTHER)).isEqualTo(1)
                assertThat(stats.blockedBeforeStop[e].totalOccurrences).isEqualTo(1)
                assertThat(stats.wordsWithEscape[e]).isEqualTo(1)
                assertThat(stats.extreme[e].escapes).isEqualTo(1)
            }
            assertThat(stats.outOfDictionary.totalOccurrences).isZero()
        }

        @Test
        fun `un mot hors dictionnaire dont la lettre est impossible est compté et bloque`() {
            val stats = play("ad")

            assertThat(stats.outOfDictionary.totalOccurrences).isEqualTo(1)
            assertThat(stats.outOfDictionary.occurrences(WordKind.OTHER)).isEqualTo(1)
            assertThat(stats.outOfDictionaryWithEscape[0]).isEqualTo(1)
            assertThat(stats.blocked[0].totalOccurrences).isZero()
        }

        @Test
        fun `un nom propre en milieu de phrase hors dictionnaire est ventilé à part et ouvre la grille sans échappatoire`() {
            val stats = play("Il voit Xyz")

            assertThat(stats.outOfDictionary.occurrences(WordKind.CAPITALIZED)).isEqualTo(1)
            assertThat(stats.outOfDictionary.types(WordKind.CAPITALIZED)).isEqualTo(1)
            // Aucun mot ne commence par « x » : le préfixe est inconnu et les 27 cases sont actives.
            assertThat(stats.wordsWithEscape[0]).isZero()
            assertThat(stats.words).isEqualTo(3)
        }

        @Test
        fun `un nom propre en début de phrase est dans la catégorie autres`() {
            val stats = play("Xyz voit")

            assertThat(stats.outOfDictionary.occurrences(WordKind.OTHER)).isEqualTo(1)
            assertThat(stats.outOfDictionary.occurrences(WordKind.CAPITALIZED)).isZero()
        }

        @Test
        fun `les segments à chiffre et les mots hors alphabet sont des mots hors dictionnaire non tapés`() {
            val stats = play("Il a 2 chats, straße")

            assertThat(stats.outOfDictionary.occurrences(WordKind.DIGIT_OR_SYMBOL)).isEqualTo(1)
            assertThat(stats.outOfDictionary.occurrences(WordKind.OTHER)).isGreaterThanOrEqualTo(1)
            assertThat(stats.words).isGreaterThan(stats.typedWords)
            assertThat(stats.types).contains("2", "straße")
        }

        @Test
        fun `les élisions françaises sont tapées avec l'apostrophe de la grille`() {
            val stats = play("L'ecole")

            assertThat(stats.typedWords).isEqualTo(2)
            assertThat(stats.outOfDictionary.totalOccurrences).isZero()
            assertThat(stats.letters).isEqualTo(2 + 5)
        }

        @Test
        fun `les taps bruités sont comptés pour chaque disposition et chaque sigma`() {
            val stats = play("il il il il")

            for (s in config.sigmas.indices) {
                val noise = stats.noise[0][s]
                assertThat(noise.taps).isGreaterThan(0)
                assertThat(noise.wrongExtreme).isLessThanOrEqualTo(noise.taps)
                assertThat(noise.wrongCompact).isLessThanOrEqualTo(noise.taps)
                assertThat(noise.wrongCalm).isLessThanOrEqualTo(noise.taps)
            }
        }

        @Test
        fun `la simulation est déterministe pour une graine donnée`() {
            val first = play("il voit paris il voit paris")
            val second = play("il voit paris il voit paris")

            assertThat(first.noise[0][0].wrongExtreme).isEqualTo(second.noise[0][0].wrongExtreme)
            assertThat(first.noise[0][0].taps).isEqualTo(second.noise[0][0].taps)
            assertThat(first.extreme[0].idSum).isEqualTo(second.extreme[0].idSum)
        }

        @Test
        fun `une grille moins filtrée donne des zones plus étroites pour un epsilon plus petit`() {
            val stats = play("voit voit voit")

            // ε 0,1 % garde au moins autant de lettres actives qu'ε 1 %.
            assertThat(stats.active[0][PositionedHistogram.ALL].mean).isGreaterThanOrEqualTo(stats.active[3][PositionedHistogram.ALL].mean)
            assertThat(stats.zoneArea[0][PositionedHistogram.ALL].mean).isLessThanOrEqualTo(stats.zoneArea[3][PositionedHistogram.ALL].mean + 1e-9)
        }

        @Test
        fun `le score de langue du corpus mixte évolue avec les mots`() {
            val fr = WordListLoader.load(frList.asSequence(), "fr")
            val en = WordListLoader.load(enList.asSequence(), "en")
            val predictor = Predictor(mapOf("fr" to LexiconSet(fr), "en" to LexiconSet(en)), KeyboardLayouts.AZERTY, cacheSize = 100)
            val scenario = ExtremeScenario("mixte", predictor, LayoutKind.AZERTY, stateful = true, config = config)
            val start = predictor.initialLanguageState("fr")

            val state = scenario.sentence("The cat the cat the cat", Tokenizer(Language.EN), start)

            assertThat(state.weight("en")).isGreaterThan(start.weight("en"))
            assertThat(scenario.stats.sentences).isEqualTo(1)
            assertThat(scenario.stats.typedWords).isEqualTo(6)
        }

        @Test
        fun `un scénario sans état rend l'état de départ`() {
            val (scenario, state) = frScenario()

            val next = scenario.sentence("il voit", Tokenizer(Language.FR), state)

            assertThat(next).isSameAs(state)
        }

        @Test
        fun `la touche espace et la touche d'échappatoire sont dans la rangée du bas de la grille`() {
            assertThat(ExtremeScenario.SPACE.x).isCloseTo(171.0, Offset.offset(1e-9))
            assertThat(ExtremeScenario.SPACE.w).isCloseTo(162.0, Offset.offset(1e-9))
            assertThat(ExtremeScenario.ESCAPE.x).isCloseTo(68.4, Offset.offset(1e-9))
            assertThat(ExtremeScenario.ESCAPE.w).isCloseTo(43.2, Offset.offset(1e-9))
            assertThat(ExtremeScenario.SPACE.y).isCloseTo(133.0, Offset.offset(1e-9))
        }
    }

    /** Valeurs de non-régression d'un petit corpus rejoué cinq fois (graine par défaut, σ = 0,35 puis 1). */
    private fun golden(infoCacheSize: Int): ScenarioStats {
        val goldenConfig = ExtremeConfig(sigmas = listOf(0.35, 1.0), cacheSize = 100)
        val lexicon = WordListLoader.load(frList.asSequence(), "fr")
        val predictor = Predictor(mapOf("fr" to LexiconSet(lexicon)), KeyboardLayouts.AZERTY, cacheSize = 100)
        val scenario = ExtremeScenario("fr", predictor, LayoutKind.AZERTY, false, goldenConfig, infoCacheSize)
        val state = predictor.initialLanguageState("fr")
        repeat(5) { scenario.sentence("il voit paris ab ac ad L'ecole Il voit", Tokenizer(Language.FR), state) }
        return scenario.stats
    }

    @Nested
    inner class GoldenValues {
        @Test
        fun `les cumuls de frappes, de difficulté et de recherche sont ceux attendus`() {
            val s = golden(100_000)

            assertThat(listOf(s.words, s.typedWords, s.letters, s.typedLetters, s.stoppedEarly)).containsExactly(50L, 50L, 150L, 70L, 40L)
            assertThat(s.extreme[1].taps).isEqualTo(130)
            assertThat(s.extreme[1].idSum).isCloseTo(225.03366192097343, Offset.offset(1e-9))
            assertThat(s.extreme[1].hickSum).isCloseTo(298.44129532345625, Offset.offset(1e-9))
            assertThat(s.extreme[1].escapes).isEqualTo(10)
            assertThat(s.compact.taps).isEqualTo(120)
            assertThat(s.compact.idSum).isCloseTo(250.9254962807412, Offset.offset(1e-9))
            assertThat(s.compact.hickSum).isCloseTo(332.8421251514423, Offset.offset(1e-9))
            assertThat(s.calm.idSum).isCloseTo(244.7347506559955, Offset.offset(1e-9))
        }

        @Test
        fun `les zones et les difficultés par lettre sont celles attendues`() {
            val s = golden(100_000)

            assertThat(s.zoneArea[1][PositionedHistogram.ALL].mean).isCloseTo(5.462239583333333, Offset.offset(1e-9))
            assertThat(s.zoneWidth[1][PositionedHistogram.ALL].value).isCloseTo(68.50575511082769, Offset.offset(1e-9))
            assertThat(s.idExtreme[1][PositionedHistogram.ALL].value).isCloseTo(1.908726850776906, Offset.offset(1e-9))
            assertThat(s.idCompact[1][PositionedHistogram.ALL].value).isCloseTo(2.2916360827416726, Offset.offset(1e-9))
            assertThat(s.idCalm[1][PositionedHistogram.ALL].value).isCloseTo(2.2001517331859786, Offset.offset(1e-9))
            assertThat(s.active[1][PositionedHistogram.ALL].mean).isCloseTo(9.666666666666666, Offset.offset(1e-9))
        }

        @Test
        fun `les taps bruités donnent les mêmes lettres fausses`() {
            val s = golden(100_000)

            assertThat(listOf(s.noise[1][0].taps, s.noise[1][0].wrongExtreme, s.noise[1][0].wrongCompact, s.noise[1][0].wrongCalm))
                .containsExactly(60L, 9L, 11L, 7L)
            assertThat(listOf(s.noise[1][1].taps, s.noise[1][1].wrongExtreme, s.noise[1][1].wrongCompact, s.noise[1][1].wrongCalm))
                .containsExactly(60L, 30L, 39L, 34L)
        }

        @Test
        fun `les mots bloqués et hors dictionnaire sont ceux attendus`() {
            val s = golden(100_000)

            assertThat(s.blocked[1].totalOccurrences).isEqualTo(5)
            assertThat(s.outOfDictionary.totalOccurrences).isEqualTo(5)
            assertThat(s.wordsWithEscape[1]).isEqualTo(10)
            assertThat(s.outOfDictionaryWithEscape[1]).isEqualTo(5)
        }

        @Test
        fun `les aires des zones pondérées sont celles attendues`() {
            val relative = DoubleArray(ExtremeGrid.SIZE) { 0.05 + (it * 37 % 20) / 20.0 }
            val m = listOf('a', 'e', 'k', 'o', 'p', 't', 'z').fold(0) { acc, c -> acc or (1 shl ExtremeGrid.indexOf(c)) }

            val withCore = ZoneDecoder().areas(m, relative)
            val withoutCore = ZoneDecoder(ZoneConfig(coreFraction = 0.0, resolution = 3)).areas(m, relative)

            assertThat(withCore.withIndex().filter { it.value > 0 }.associate { it.index to it.value }).containsExactlyInAnyOrderEntriesOf(
                mapOf(0 to 1.640625, 4 to 3.9375, 10 to 4.828125, 14 to 4.4375, 15 to 4.6875, 19 to 3.15625, 25 to 4.3125),
            )
            assertThat(withoutCore[0]).isCloseTo(1.6666666666666667, Offset.offset(1e-12))
            assertThat(withoutCore[4]).isCloseTo(3.6666666666666665, Offset.offset(1e-12))
            assertThat(withoutCore[15]).isEqualTo(5.0)
            assertThat(withoutCore[25]).isEqualTo(4.0)
        }

        @Test
        fun `le corpus mixte rejoué avec un score de langue évolutif donne les valeurs attendues`() {
            val fr = WordListLoader.load(listOf("ab\t100000", "ac\t1", "il\t5000", "voit\t3000", "l'\t900").asSequence(), "fr")
            val en = WordListLoader.load(listOf("the\t1000", "cat\t300", "tab\t5", "tac\t1").asSequence(), "en")
            val predictor = Predictor(mapOf("fr" to LexiconSet(fr), "en" to LexiconSet(en)), KeyboardLayouts.AZERTY, cacheSize = 100)
            val scenario = ExtremeScenario("mixte", predictor, LayoutKind.AZERTY, true, ExtremeConfig(sigmas = listOf(0.35, 1.0), cacheSize = 100))
            var state = predictor.initialLanguageState("fr")
            state = scenario.sentence("The cat tab tac ab ac il voit", Tokenizer(Language.EN), state)
            state = scenario.sentence("the cat tab tac Ab ac il voit", Tokenizer(Language.EN), state)
            val s = scenario.stats

            assertThat(listOf(s.words, s.typedLetters, s.stoppedEarly)).containsExactly(16L, 26L, 10L)
            assertThat(s.extreme[1].idSum).isCloseTo(68.10697602357081, Offset.offset(1e-9))
            assertThat(s.extreme[1].hickSum).isCloseTo(99.21208860280612, Offset.offset(1e-9))
            assertThat(s.extreme[1].escapes).isEqualTo(2)
            assertThat(s.zoneArea[1][PositionedHistogram.ALL].mean).isCloseTo(5.123697916666667, Offset.offset(1e-9))
            assertThat(listOf(s.noise[1][0].taps, s.noise[1][0].wrongExtreme, s.noise[1][1].wrongExtreme)).containsExactly(24L, 2L, 10L)
            assertThat(state.weight("en")).isCloseTo(0.05, Offset.offset(0.01))
        }

        @Test
        fun `une mémoire de préfixes minuscule ne change aucun résultat`() {
            val big = golden(100_000)
            val tiny = golden(1)

            assertThat(tiny.extreme[1].idSum).isEqualTo(big.extreme[1].idSum)
            assertThat(tiny.noise[1][1].wrongExtreme).isEqualTo(big.noise[1][1].wrongExtreme)
            assertThat(tiny.zoneArea[1][PositionedHistogram.ALL].mean).isEqualTo(big.zoneArea[1][PositionedHistogram.ALL].mean)
        }

        @Test
        fun `la touche d'échappatoire et l'espace ont la hauteur d'une rangée`() {
            assertThat(ExtremeScenario.ESCAPE.h).isEqualTo(38.0)
            assertThat(ExtremeScenario.SPACE.h).isEqualTo(38.0)
            assertThat(ExtremeScenario.ESCAPE.y).isCloseTo(133.0, Offset.offset(1e-9))
        }

        @Test
        fun `les frontières des paramètres sont acceptées`() {
            assertThat(ExtremeConfig(epsilons = listOf(0.0, 0.999), normalEpsilon = 0.0, sigmas = listOf(0.0), samplePercent = 1, mixedSamplePercent = 100)).isNotNull
            assertThat(ZoneConfig(minPrior = 1.0, coreFraction = 1.0, resolution = 1, lambda = 0.0)).isNotNull
            assertThat(ZoneConfig(coreFraction = 0.0)).isNotNull
            assertThat(SpeedCoefficients(0.0, 0.0, 0.0, 0.0, 0.0)).isNotNull
            assertThat(Histogram(1.0, 1).also { it.add(0.0) }.count).isEqualTo(1)
            assertThat(Fitts.indexOfDifficulty(0.0, 1e-9)).isEqualTo(0.0)
        }

        @Test
        fun `l'échantillon déterministe garde environ la part demandée des phrases`() {
            val lexicon = WordListLoader.load(frList.asSequence(), "fr")
            val sentences = List(400) { "il voit" }
            val input = nextglyph.tools.analysis.LanguageInput(Language.FR, lexicon, nextglyph.tools.analysis.KeyboardLayout.AZERTY, sentences)
            val en = nextglyph.tools.analysis.LanguageInput(
                Language.EN, WordListLoader.load(enList.asSequence(), "en"), nextglyph.tools.analysis.KeyboardLayout.QWERTY, emptyList(),
            )
            fun frSentences(percent: Int): Int {
                val report = ExtremeAnalysis(ExtremeConfig(samplePercent = percent, mixedSamplePercent = 1, sigmas = listOf(0.2), cacheSize = 10))
                    .run(input, en, emptyList(), emptyList())
                return Regex("### fr : (\\d+) mots").find(report)!!.groupValues[1].toInt() / 2
            }

            assertThat(frSentences(100)).isEqualTo(400)
            assertThat(frSentences(50)).isBetween(150, 250)
            assertThat(frSentences(10)).isBetween(10, 80)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un epsilon normal absent de la liste est refusé`() {
            assertThatThrownBy { ExtremeConfig(epsilons = listOf(0.001), normalEpsilon = 0.002) }.hasMessageContaining("ε Normale")
        }

        @Test
        fun `une configuration invalide est refusée`() {
            assertThatThrownBy { ExtremeConfig(epsilons = emptyList()) }.hasMessageContaining("ε")
            assertThatThrownBy { ExtremeConfig(epsilons = listOf(0.002, 1.0)) }.hasMessageContaining("ε")
            assertThatThrownBy { ExtremeConfig(sigmas = emptyList()) }.hasMessageContaining("écarts types")
            assertThatThrownBy { ExtremeConfig(sigmas = listOf(-0.1)) }.hasMessageContaining("écarts types")
            assertThatThrownBy { ExtremeConfig(samplePercent = 0) }.hasMessageContaining("échantillons")
            assertThatThrownBy { ExtremeConfig(mixedSamplePercent = 101) }.hasMessageContaining("échantillons")
        }

        @Test
        fun `une phrase vide ne produit aucun mot`() {
            val stats = play("")

            assertThat(stats.words).isZero()
            assertThat(stats.sentences).isEqualTo(1)
        }

        @Test
        fun `une ponctuation seule ne produit aucun mot`() {
            assertThat(play("... !?").words).isZero()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `l'index de l'epsilon normal est celui de la liste`() {
            assertThat(ExtremeConfig().normalIndex).isEqualTo(1)
            assertThat(ExtremeConfig(epsilons = listOf(0.002), normalEpsilon = 0.002).normalIndex).isEqualTo(0)
        }

        @Test
        fun `un mot d'une seule lettre est tapé en entier`() {
            val lexicon = WordListLoader.load(listOf("a\t100", "ab\t1").asSequence(), "fr")
            val predictor = Predictor(mapOf("fr" to LexiconSet(lexicon)), KeyboardLayouts.AZERTY, cacheSize = 10)
            val scenario = ExtremeScenario("fr", predictor, LayoutKind.AZERTY, stateful = false, config = config)

            scenario.sentence("a", Tokenizer(Language.FR), predictor.initialLanguageState("fr"))

            assertThat(scenario.stats.letters).isEqualTo(1)
            assertThat(scenario.stats.typedLetters).isEqualTo(1)
            assertThat(scenario.stats.stoppedEarly).isZero()
        }

        @Test
        fun `un trait d'union reste dans le préfixe sans être tapé sur la grille`() {
            val lexicon = WordListLoader.load(listOf("peut-etre\t100", "peu\t1000").asSequence(), "fr")
            val predictor = Predictor(mapOf("fr" to LexiconSet(lexicon)), KeyboardLayouts.AZERTY, cacheSize = 10)
            val scenario = ExtremeScenario("fr", predictor, LayoutKind.AZERTY, stateful = false, config = config)

            scenario.sentence("peut-etre", Tokenizer(Language.FR), predictor.initialLanguageState("fr"))

            assertThat(scenario.stats.letters).isEqualTo(9)
            assertThat(scenario.stats.outOfDictionary.totalOccurrences).isZero()
            assertThat(scenario.stats.active[0][PositionedHistogram.ALL].count).isEqualTo(8)
        }

        @Test
        fun `la mémoire des préfixes borne son effectif sans changer les résultats`() {
            val (scenario, state) = frScenario()
            val tokenizer = Tokenizer(Language.FR)

            repeat(3) { scenario.sentence("il voit paris", tokenizer, state) }

            assertThat(scenario.stats.typedWords).isEqualTo(9)
            assertThat(scenario.stats.noise[0][0].taps % 3).isZero()
        }

        @Test
        fun `les mots hors dictionnaire à plusieurs lettres inconnues comptent un seul appui d'échappatoire`() {
            val stats = play("adxyz")

            assertThat(stats.extreme[0].escapes).isEqualTo(1)
            assertThat(stats.outOfDictionaryWithEscape[0]).isEqualTo(1)
        }
    }
}
