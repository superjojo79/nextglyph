package nextglyph.tools.wordlists

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ListStatsTest {

    private val coverage = CoverageAnalysis.Result(Coverage(1, 2), Coverage(3, 4), 5)
    private val stats = ListStats(Language.FR, 11, 12, mapOf("a" to 13), mapOf("b" to 14), 15, 16, 17, 18, coverage, 20, 19)

    @Nested
    inner class HappyPath {
        @Test
        fun `chaque statistique est lisible telle qu'elle a été comptée`() {
            assertThat(listOf(stats.entries, stats.distinctKeys, stats.trainSentences, stats.testSentences))
                .containsExactly(11, 12, 15, 16)
            assertThat(listOf(stats.duplicateSentences, stats.ignoredCorpusLines)).containsExactly(17, 18)
            assertThat(listOf(stats.maxFrequency, stats.minFrequency)).containsExactly(20L, 19L)
            assertThat(stats.exclusions).containsExactly(org.assertj.core.api.Assertions.entry("a", 13))
            assertThat(stats.counters).containsExactly(org.assertj.core.api.Assertions.entry("b", 14))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une couverture sans occurrence ne divise pas par zéro`() {
            assertThat(Coverage(0, 0).percent).isZero()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans exclusion le total rendu est zéro`() {
            assertThat(stats.copy(exclusions = emptyMap()).render()).contains("exclusions : 0")
        }
    }
}
