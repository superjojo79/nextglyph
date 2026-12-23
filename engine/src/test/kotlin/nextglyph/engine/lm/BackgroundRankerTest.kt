package nextglyph.engine.lm

import nextglyph.engine.predict.Candidate
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.concurrent.RejectedExecutionException

class BackgroundRankerTest {

    private val a = Candidate("a", "a", 0.6)
    private val ab = Candidate("ab", "ab", 0.3)
    private val work = ArrayDeque<Runnable>()
    private var computed = 0
    private var ready = 0

    private fun ranker() = BackgroundRanker({ work += it }, { it() }) { _, c -> computed++; c.reversed() }
        .also { it.onReady = { ready++ } }

    private fun compute() {
        while (work.isNotEmpty()) work.removeFirst().run()
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le reclasseur neuronal répond après calcul`() {
            val model = NeuralLm.load(tinyModel(intArrayOf(0, 0, 0, 0, 0, 0, 3)))
            val neural = BackgroundRanker.neural(model, { work += it }, { it() })

            for (context in listOf("a", "a", "ab")) {
                val opinion = neural.forContext(context)
                opinion.rank(listOf(a, ab))
                compute()
                assertThat(opinion.rank(listOf(a, ab))!!.map { it.key }).containsExactly("ab", "a")
            }
        }
    }

    @Nested
    inner class Judging {
        private var judged = 0

        private fun judging() = BackgroundRanker({ work += it }, { it() }, judge = { _, texts -> judged++; texts.map { 0.5 } }) { _, c -> computed++; c.reversed() }
            .also { it.onReady = { ready++ } }

        @Test
        fun `le reclassement et le juge d'un même mot ne s'annulent pas`() {
            val opinion = judging().forContext("x")
            assertThat(opinion.rank(listOf(a, ab))).isNull()
            assertThat(opinion.contextProbabilities(listOf("a"))).isNull()
            compute()

            assertThat(opinion.rank(listOf(a, ab))).containsExactly(ab, a)
            assertThat(opinion.contextProbabilities(listOf("a"))).containsExactly(0.5)
            assertThat(listOf(computed, judged, ready)).containsExactly(1, 1, 2)
        }

        @Test
        fun `un mot suivant qui ne consulte pas le juge efface son avis et annule son calcul`() {
            val ranker = judging()
            ranker.forContext("x").contextProbabilities(listOf("a"))
            compute()
            ranker.forContext("x y")

            assertThat(ranker.forContext("x").contextProbabilities(listOf("a"))).isNull()
            ranker.forContext("x y")
            compute()
            assertThat(judged).isEqualTo(1)
        }

        @Test
        fun `un oubli efface aussi l'avis du juge et sans juge il n'y en a jamais`() {
            val ranker = judging()
            ranker.forContext("x").contextProbabilities(listOf("a"))
            compute()
            ranker.clear()

            assertThat(ranker.forContext("x").contextProbabilities(listOf("a"))).isNull()
            assertThat(ranker().forContext("x").contextProbabilities(listOf("a"))).isNull()
        }

        @Test
        fun `le juge neuronal répond après calcul`() {
            val model = NeuralLm.load(tinyModel(intArrayOf(0, 0, 0, 0, 0, 0, 3)))
            val opinion = BackgroundRanker.neural(model, { work += it }, { it() }).forContext("a")
            opinion.contextProbabilities(listOf("a", "ab"))
            compute()

            val (pa, pab) = opinion.contextProbabilities(listOf("a", "ab"))!!
            assertThat(pab).isGreaterThan(pa)
        }
    }

    @Nested
    inner class Forgetting {
        @Test
        fun `un oubli efface aussi ce que le calcul garde, sur son fil`() {
            var forgotten = 0
            val ranker = BackgroundRanker({ work += it }, { it() }, { forgotten++ }) { _, c -> c }

            ranker.clear()
            assertThat(forgotten).isZero()
            compute()

            assertThat(forgotten).isEqualTo(1)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un exécuteur arrêté ne fait pas échouer la saisie et la demande est refaite`() {
            var attempts = 0
            val ranker = BackgroundRanker({ attempts++; throw RejectedExecutionException() }, { it() }) { _, c -> c }

            assertThat(ranker.forContext("").rank(listOf(a, ab))).isNull()
            assertThat(ranker.forContext("").rank(listOf(a, ab))).isNull()
            assertThat(attempts).isEqualTo(2)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un avis repris du dernier calcul annule la demande plus récente`() {
            val ranker = ranker()
            val first = ranker.forContext("x")
            first.rank(listOf(a, ab))
            compute()
            ranker.forContext("xy").rank(listOf(a, ab))

            assertThat(first.rank(listOf(a, ab))).containsExactly(ab, a)
            compute()

            assertThat(computed).isEqualTo(1)
            assertThat(ready).isEqualTo(1)
            assertThat(first.rank(listOf(a, ab))).containsExactly(ab, a)
        }

        @Test
        fun `la même demande en attente n'est soumise qu'une fois`() {
            val opinion = ranker().forContext("x")
            opinion.rank(listOf(a, ab))
            opinion.rank(listOf(a, ab))

            assertThat(work).hasSize(1)
        }

        @Test
        fun `après un oubli l'avis est redemandé`() {
            val ranker = ranker()
            ranker.forContext("x").rank(listOf(a, ab))
            compute()
            ranker.clear()

            assertThat(ranker.forContext("x").rank(listOf(a, ab))).isNull()
        }
    }
}
