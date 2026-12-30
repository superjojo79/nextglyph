package nextglyph.tools.analysis.cost

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.SpaceCase
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.predict.WordTaps
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

class CostAnalysisTest {

    private fun set(): LexiconSet {
        val builder = LexiconBuilder("fr")
        for ((word, frequency) in listOf("bonjour" to 40_000L, "bon" to 8_000L, "jour" to 8_000L, "le" to 200_000L, "de" to 1_000_000L, "chat" to 3_000L)) {
            builder.add(word, frequency)
        }
        return LexiconSet(builder.build())
    }

    private val small = CostConfig(words = 2, warmupWords = 1, warmupPasses = 1, sigma = 0.0, seed = 3)
    private val words = listOf(CostWord("bonjour", null), CostWord("chat", "le"), CostWord("jour", "de"))

    /** Horloge et compteur d'allocations factices : chaque frappe dure [nanos] ns et alloue [bytes] octets. */
    private class Meter(val step: Long) {
        var value = 0L
        var reads = 0
        fun read(): Long {
            reads++
            value += step
            return value
        }
    }

    private fun analysis(config: CostConfig = small, clock: Meter = Meter(1_000_000), memory: Meter = Meter(2048)) =
        CostAnalysis(mapOf("fr" to set()), emptyMap(), KeyboardLayouts.AZERTY, config, clock::read, memory::read)

    private fun letters(taps: List<TypedTap>) = taps.joinToString("") { it.letter.toString() }

    /** Frappes fautives de [word], une par graine. */
    private fun faults(word: String): List<List<TypedTap>> {
        val typist = CostTypist(KeyboardLayouts.AZERTY, 0.0)
        return (0 until 400).map { typist.typeWithFault(word, Random(it)) }
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `les centiles sont ceux du rang le plus proche, en millisecondes et en Ko`() {
            val nanos = (1..100).map { it * 1_000_000L }.reversed()
            val stats = CostStats.of(nanos, List(100) { if (it < 50) 1024L else 3072L })

            assertThat(stats.count).isEqualTo(100)
            assertThat(stats.p50Millis).isEqualTo(50.0)
            assertThat(stats.p95Millis).isEqualTo(95.0)
            assertThat(stats.p99Millis).isEqualTo(99.0)
            assertThat(stats.meanMillis).isCloseTo(50.5, within(1e-12))
            assertThat(stats.meanKilobytes).isCloseTo(2.0, within(1e-12))
        }

        @Test
        fun `une frappe sans faute vise le centre de chaque lettre`() {
            val taps = CostTypist(KeyboardLayouts.AZERTY, 0.0).type("chat", Random(1))

            assertThat(letters(taps)).isEqualTo("chat")
            assertThat(taps).allSatisfy { assertThat(it.dx).isZero(); assertThat(it.dy).isZero() }
        }

        @Test
        fun `les quatre fautes sont tirées, chacune à une seule position`() {
            val typed = faults("chat").map(::letters).toSet()

            // Lettre sautée, doublée par une voisine (ou elle-même), inversion, voisine visée.
            assertThat(typed).contains("cat", "cht", "cha")
            assertThat(typed).contains("hcat", "caht", "chta")
            assertThat(typed.filter { it.length == 5 }).isNotEmpty.allSatisfy { assertThat(it).startsWith("c") }
            assertThat(typed.filter { it.length == 4 && it.toSortedSet() != "chat".toSortedSet() }).isNotEmpty
                .allSatisfy { word -> assertThat(word.indices.count { word[it] != "chat"[it] }).isEqualTo(1) }
        }

        @Test
        fun `la voisine visée est à une touche de la lettre voulue`() {
            val substituted = faults("de").filter { it.size == 2 && letters(it) != "de" && letters(it) != "ed" }

            assertThat(substituted.map { letters(it)[1] }.toSet()).isSubsetOf('r', 'z', 's', 'd', 'f').contains('r', 'z')
        }

        @Test
        fun `chaque mot est tapé tel quel puis avec une faute, précédé de son contexte`() {
            val strokes = analysis().keystrokes("fr", listOf(CostWord("chat", "le"), CostWord("de", null)), Random(5))

            assertThat(strokes.take(4).map { it.text }).containsExactly("le c", "le ch", "le cha", "le chat")
            assertThat(strokes.take(4)).allSatisfy { assertThat(it.faulty).isFalse(); assertThat(it.language).isEqualTo("fr") }
            assertThat(strokes.take(4).map { it.taps.size }).containsExactly(1, 2, 3, 4)
            assertThat(strokes.drop(4).filter { it.faulty }).isNotEmpty
            assertThat(strokes.last().text).doesNotStartWith("le ")
            assertThat(strokes).allSatisfy { assertThat(letters(it.taps.filterNotNull())).isEqualTo(it.text.removePrefix("le ")) }
        }

        @Test
        fun `seule la variante avec décodeur corrige la faute`() {
            val analysis = analysis()
            val taps = WordTaps("bpnjpur".map { TypedTap(it, if (it == 'p') -0.45 else 0.0, 0.0) })
            fun case(decoder: Boolean): SpaceCase {
                val predictor = analysis.predictor(decoder)
                return predictor.predict("bpnjpur", predictor.initialLanguageState("fr"), PredictionSettings(), taps).case
            }

            assertThat(case(true)).isEqualTo(SpaceCase.DOMINANT)
            assertThat(case(false)).isEqualTo(SpaceCase.LITERAL)
        }

        @Test
        fun `chaque frappe est chronométrée et ses allocations comptées`() {
            val clock = Meter(3_000_000)
            val memory = Meter(512)
            val analysis = analysis(clock = clock, memory = memory)
            val strokes = analysis.keystrokes("fr", words.take(1), Random(1))

            val samples = analysis.replay(analysis.predictor(true), strokes)

            assertThat(samples.nanos).hasSize(strokes.size).containsOnly(3_000_000L)
            assertThat(samples.bytes).hasSize(strokes.size).containsOnly(512L)
            assertThat(clock.reads).isEqualTo(2 * strokes.size)
        }

        @Test
        fun `le rapport compare les deux variantes par groupe de frappes`() {
            val clock = Meter(1_500_000)
            val report = analysis(clock = clock).run(listOf(CostLanguage("fr", words)), listOf(CostLanguage("fr", words)))

            assertThat(report).contains("Graine 3, sigma 0.00, 2 mots mesurés et 1 d'échauffement par langue, 1 passes d'échauffement.")
            for (group in listOf("toutes les frappes", "frappes justes", "frappes après une faute", "langue fr")) {
                assertThat(report).contains("| sans décodeur | $group |", "| avec décodeur | $group |")
            }
            assertThat(report.lines().filter { it.startsWith("| avec") || it.startsWith("| sans") })
                .allSatisfy { assertThat(it).endsWith("| 1.50 | 1.50 | 1.50 | 1.50 | 2.00 |") }
        }

        @Test
        fun `l'échauffement précède la mesure et ne porte que sur ses mots`() {
            fun reads(passes: Int): Int {
                val clock = Meter(1)
                val config = small.copy(warmupPasses = passes)
                analysis(config, clock).run(listOf(CostLanguage("fr", words)), listOf(CostLanguage("fr", words)))
                return clock.reads
            }
            val measured = reads(0)
            val warmed = reads(1)

            // Une passe rejoue, pour chacune des deux variantes, les frappes d'un seul mot (bonjour et sa faute).
            assertThat(warmed - measured).isBetween(4 * 13, 4 * 15)
            assertThat(reads(2) - warmed).isEqualTo(warmed - measured)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `les réglages invalides sont refusés`() {
            assertThatThrownBy { CostConfig(words = 0) }.hasMessageContaining("Au moins un mot")
            assertThatThrownBy { CostConfig(warmupWords = -1) }.hasMessageContaining("d'échauffement")
            assertThatThrownBy { CostConfig(warmupPasses = -1) }.hasMessageContaining("passes")
            assertThatThrownBy { CostConfig(sigma = -0.1) }.hasMessageContaining("écart-type")
            assertThatThrownBy { CostConfig(sigma = Double.NaN) }.hasMessageContaining("écart-type")
        }

        @Test
        fun `des statistiques sans frappe ou incohérentes sont refusées`() {
            assertThatThrownBy { CostStats.of(emptyList(), emptyList()) }.hasMessageContaining("Aucune frappe")
            assertThatThrownBy { CostStats.of(listOf(1L), emptyList()) }.hasMessageContaining("allocation par durée")
        }

        @Test
        fun `un mot d'une lettre ne reçoit pas de faute et un caractère absent n'est pas tapé`() {
            val typist = CostTypist(KeyboardLayouts.AZERTY, 0.0)

            assertThatThrownBy { typist.typeWithFault("a", Random(1)) }.hasMessageContaining("au moins deux lettres")
            assertThatThrownBy { typist.type("a1", Random(1)) }.hasMessageContaining("« 1 »")
        }

        @Test
        fun `rien à mesurer est refusé`() {
            assertThatThrownBy { analysis().run(listOf(CostLanguage("fr", words)), emptyList()) }.hasMessageContaining("Aucune frappe")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un seul échantillon est à la fois tous les centiles`() {
            val stats = CostStats.of(listOf(2_000_000L), listOf(0L))

            assertThat(listOf(stats.p50Millis, stats.p95Millis, stats.p99Millis, stats.meanMillis)).containsOnly(2.0)
            assertThat(stats.meanKilobytes).isZero()
        }

        @Test
        fun `les réglages minimaux sont acceptés`() {
            val config = CostConfig(words = 1, warmupWords = 0, warmupPasses = 0, sigma = 0.0)

            val report = analysis(config).run(emptyList(), listOf(CostLanguage("fr", words)))

            // Un seul mot mesuré : « bonjour » tel quel (7 frappes) puis avec sa faute.
            val count = Regex("\\| avec décodeur \\| toutes les frappes \\| (\\d+) ").find(report)!!.groupValues[1].toInt()
            assertThat(count).isBetween(13, 15)
        }

        @Test
        fun `un groupe sans frappe n'a pas de ligne`() {
            // Aucune faute possible : sans frappe mesurée après faute, la ligne du groupe serait vide.
            val report = analysis(small.copy(words = 1)).run(emptyList(), listOf(CostLanguage("fr", listOf(CostWord("de", null)))))

            assertThat(report).contains("toutes les frappes", "frappes justes")
        }

        @Test
        fun `un mot de deux lettres reçoit sa faute à la seconde`() {
            val typed = faults("de").map(::letters).toSet()

            assertThat(typed).contains("d", "ed")
            assertThat(typed.filter { it.length == 3 }).allSatisfy { assertThat(it).startsWith("de") }
        }
    }
}
