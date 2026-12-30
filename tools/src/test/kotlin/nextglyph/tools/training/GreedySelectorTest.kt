package nextglyph.tools.training

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GreedySelectorTest {

    private val grids = TrainingGrids.all().map { PairIndex.of(it) }

    private fun pool(vararg texts: String): List<CandidatePhrase> =
        texts.mapIndexed { index, text -> CandidatePhrase(index + 1L, text, grids) }

    @Nested
    inner class HappyPath {

        @Test
        fun `la première phrase choisie couvre le plus de lettres rares`() {
            val frequent = (1..30).map { "elle est tres belle ici." }.let { pool(*it.toTypedArray()) }
            val rare = CandidatePhrase(99L, "jazz quick brown fox vzg whq.", grids)
            val selector = GreedySelector(grids, frequent + rare)

            val selection = selector.select(1)

            assertThat(selection.first().id).isEqualTo(99L)
        }

        @Test
        fun `les poids de rareté vont de 100 à 1000 selon la présence dans le bassin`() {
            val candidates = pool(
                "le chat dort ici.",
                "le chat dort la.",
                "le chat dort le.",
                "le chat dort lu.",
            )

            val weights = LetterWeights.of(candidates)

            assertThat(weights['e' - 'a']).isEqualTo(LetterWeights.MIN_WEIGHT)
            // `u` n'apparaît que dans une phrase sur quatre : 100 + 900 × 3/4.
            assertThat(weights['u' - 'a']).isEqualTo(100 + 900 * 3 / 4)
            assertThat(weights['u' - 'a']).isGreaterThan(weights['e' - 'a'])
            // Une lettre absente du bassin pèse le maximum.
            assertThat(weights['z' - 'a']).isEqualTo(LetterWeights.MAX_WEIGHT)
        }

        @Test
        fun `la sélection est déterministe et trie le bassin par identifiant`() {
            val unordered = listOf(
                CandidatePhrase(30L, "le chat dort ici vite.", grids),
                CandidatePhrase(10L, "une phrase evite le zoo.", grids),
                CandidatePhrase(20L, "que veut dire ce mot ?", grids),
            )
            val first = GreedySelector(grids, unordered).select(3)
            val second = GreedySelector(grids, unordered.reversed()).select(3)

            assertThat(first.map { it.id }).isEqualTo(second.map { it.id })
            assertThat(first).hasSize(3)
        }

        @Test
        fun `les dix premières phrases couvrent plus de lettres que dix phrases quelconques`() {
            val candidates = (1..100).map { index ->
                CandidatePhrase(index.toLong(), "le chat dort ici $index fois.", grids)
            } + listOf(
                CandidatePhrase(1000L, "the quick brown fox jumps over lazy dog.", grids),
                CandidatePhrase(1001L, "pack my box with five dozen jugs.", grids),
            )
            val selection = GreedySelector(grids, candidates).select(10)

            val coverage = SelectionCoverage.letters(selection, 10)
            val quelconques = candidates.take(10)
            assertThat(coverage).isGreaterThan(SelectionCoverage.letters(quelconques, 10))
        }

        @Test
        fun `un mot significatif ne revient que dans deux phrases choisies`() {
            val candidates = pool(
                "de stoel is daar.",
                "de stoel staat hier.",
                "een stoel is rood.",
                "mijn stoel is mooi.",
                "de kat slaapt veel.",
                "het boek is dik.",
            )

            val selection = GreedySelector(grids, candidates).select(4)

            assertThat(selection.filter { "stoel" in it.text }).hasSize(GreedySelector.MAX_WORD_REPEATS)
        }

        @Test
        fun `la troisième phrase d'un mot plafonné est écartée au profit d'une autre`() {
            val candidates = listOf(
                CandidatePhrase(1L, "stoel vjk wxyz.", grids),
                CandidatePhrase(2L, "stoel mnpq r.", grids),
                CandidatePhrase(3L, "stoel fgh i.", grids),
                CandidatePhrase(4L, "de ab.", grids),
            )

            val selection = GreedySelector(grids, candidates).select(3)

            assertThat(selection.map { it.id }).containsExactly(1L, 2L, 4L)
        }

        @Test
        fun `deux phrases de gain identique se départagent par identifiant`() {
            val a = CandidatePhrase(7L, "le chat dort ici.", grids)
            val b = CandidatePhrase(3L, "le chat dort ici.", grids)

            val selection = GreedySelector(grids, listOf(a, b)).select(1)

            assertThat(selection.single().id).isEqualTo(3L)
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `demander plus de phrases que le bassin lève une exception`() {
            val selector = GreedySelector(grids, pool("le chat dort ici vite."))

            assertThatThrownBy { selector.select(PhraseRules.PHRASES_PER_LANGUAGE) }
                .isInstanceOf(TrainingPhrasesException::class.java)
                .hasMessageContaining("Bassin trop petit")
        }

        @Test
        fun `un nombre de phrases négatif est refusé`() {
            val selector = GreedySelector(grids, pool("le chat dort ici vite."))

            assertThatThrownBy { selector.select(-1) }
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `un bassin vide donne une sélection vide et des poids au plancher`() {
            val selector = GreedySelector(grids, emptyList())

            assertThat(selector.select(0)).isEmpty()
            assertThat(LetterWeights.of(emptyList())).containsOnly(LetterWeights.MIN_WEIGHT)
        }

        @Test
        fun `le plafond de répétition est ignoré quand le bassin n'offre plus d'autre phrase`() {
            val selector = GreedySelector(grids, pool("de stoel is daar.", "de stoel staat hier.", "een stoel is rood."))

            val selection = selector.select(3)

            assertThat(selection).hasSize(3)
        }

        @Test
        fun `les mots de moins de quatre lettres ne comptent pas dans le plafond`() {
            val selector = GreedySelector(grids, pool("de kat is hier.", "de kat is daar.", "de kat is zacht."))

            val selection = selector.select(3)

            assertThat(selection).hasSize(3)
        }

        @Test
        fun `à score égal, le plus petit identifiant gagne`() {
            val a = CandidatePhrase(7L, "le chat dort ici vite.", grids)
            val b = CandidatePhrase(3L, "le chien dort ici vite.", grids)
            val selection = GreedySelector(grids, listOf(a, b)).select(2)

            assertThat(selection.map { it.id }).containsExactly(3L, 7L)
        }

        @Test
        fun `la couverture des paires se mesure par grille et par palier`() {
            val selection = GreedySelector(
                grids,
                listOf(CandidatePhrase(1L, "qwijibo zaps quickly.", grids)),
            ).select(1)

            for (grid in grids.indices) {
                assertThat(SelectionCoverage.pairs(selection, grid, 1)).isGreaterThanOrEqualTo(1)
                assertThat(SelectionCoverage.pairs(selection, grid, 0)).isZero()
            }
            assertThat(SelectionCoverage.letters(selection, 0)).isZero()
        }

        @Test
        fun `sélectionner exactement tout le bassin`() {
            val candidates = pool("le chat dort ici vite.", "une phrase evite le zoo.", "que veut dire ce mot ?")

            assertThat(GreedySelector(grids, candidates).select(3)).hasSize(3)
        }

        @Test
        fun `la couverture cumulée se mesure par palier, lettres et paires`() {
            val index = PairIndex(listOf(Pair('a', 'b'), Pair('c', 'd'), Pair('e', 'f'), Pair('g', 'h')))
            val a = CandidatePhrase(1L, "ab cd.", listOf(index))
            val b = CandidatePhrase(2L, "ef gh.", listOf(index))

            val selection = GreedySelector(listOf(index), listOf(a, b)).select(2)

            assertThat(SelectionCoverage.letters(selection, 0)).isZero()
            assertThat(SelectionCoverage.letters(selection, 1)).isEqualTo(4)
            assertThat(SelectionCoverage.letters(selection, 2)).isEqualTo(8)
            assertThat(SelectionCoverage.pairs(selection, 0, 0)).isZero()
            assertThat(SelectionCoverage.pairs(selection, 0, 1)).isEqualTo(2)
            assertThat(SelectionCoverage.pairs(selection, 0, 2)).isEqualTo(4)
        }

        @Test
        fun `une paire déjà couverte fait pencher la sélection vers une lettre nouvelle`() {
            val index = PairIndex(
                ('a'..'k').map { Pair(it, it + 1) } + listOf(Pair('b', 'm')),
            )
            val longue = CandidatePhrase(1L, "abcdefghijkl.", listOf(index))
            val avecLettreNouvelle = CandidatePhrase(2L, "m ab.", listOf(index))
            val avecPaireNouvelle = CandidatePhrase(3L, "bm.", listOf(index))

            val selection = GreedySelector(listOf(index), listOf(longue, avecLettreNouvelle, avecPaireNouvelle)).select(3)

            // La première phrase couvre a-l et leurs paires ; la deuxième doit chercher
            // la paire (b, m) encore absente, pas la lettre m seule.
            assertThat(selection.map { it.id }).containsExactly(1L, 3L, 2L)
            assertThat(SelectionCoverage.pairs(selection, 0, 3)).isEqualTo(index.size)
        }

        @Test
        fun `les mots significatifs d'une phrase excluent les mots courts`() {
            assertThat(CandidatePhrase(1L, "le chat aboie fort.", grids).words)
                .containsExactly("chat", "aboie", "fort")
            assertThat(CandidatePhrase(2L, "abc abc abd.", grids).words).isEmpty()
            assertThat(CandidatePhrase(3L, "abcd efg.", grids).words).containsExactly("abcd")
        }
    }
}
