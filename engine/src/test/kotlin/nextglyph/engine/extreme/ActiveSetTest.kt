package nextglyph.engine.extreme

import nextglyph.engine.lexicon.LexiconFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ActiveSetTest {

    private fun probabilities(vararg entries: Pair<Char, Double>): DoubleArray {
        val p = DoubleArray(AlphabeticGrid.SIZE)
        for ((c, v) in entries) p[AlphabeticGrid.indexOf(c)] = v
        return p
    }

    private fun mask(vararg letters: Char): Int = letters.fold(0) { m, c -> m or (1 shl AlphabeticGrid.indexOf(c)) }

    @Nested
    inner class HappyPath {
        @Test
        fun `l'ensemble actif est le plus petit ensemble qui atteint la masse 1 moins epsilon`() {
            val p = probabilities('a' to 0.5, 'b' to 0.3, 'c' to 0.2)

            assertThat(ActiveSet.mask(p, 0.1)).isEqualTo(mask('a', 'b', 'c'))
            assertThat(ActiveSet.mask(p, 0.25)).isEqualTo(mask('a', 'b'))
            assertThat(ActiveSet.mask(p, 0.5)).isEqualTo(mask('a'))
        }

        @Test
        fun `un masque est rendu pour chaque epsilon dans l'ordre demandé`() {
            val p = probabilities('a' to 0.5, 'b' to 0.3, 'c' to 0.2)

            assertThat(ActiveSet.masks(p, doubleArrayOf(0.5, 0.1, 0.25))).containsExactly(mask('a'), mask('a', 'b', 'c'), mask('a', 'b'))
        }

        @Test
        fun `la masse est celle des lettres seules, normalisée`() {
            // 0,02 et 0,01 : sans normalisation, 0,03 < 1 − ε ne serait jamais atteint.
            val p = probabilities('a' to 0.02, 'b' to 0.01)

            assertThat(ActiveSet.mask(p, 0.4)).isEqualTo(mask('a'))
        }

        @Test
        fun `les poids relatifs sont ramenés à la lettre la plus probable`() {
            val r = ActiveSet.relativeWeights(probabilities('a' to 0.4, 'b' to 0.1))

            assertThat(r[0]).isEqualTo(1.0)
            assertThat(r[1]).isEqualTo(0.25)
            assertThat(r[2]).isEqualTo(0.0)
        }

        @Test
        fun `les probabilités d'une distribution suivent l'ordre de la grille, apostrophe comprise`() {
            val lexicon = LexiconFixtures.lexicon(listOf("ab" to 3L, "ac" to 1L, "a'b" to 4L))
            val out = DoubleArray(AlphabeticGrid.SIZE)

            ActiveSet.probabilities(lexicon.distribution("a"), out)

            assertThat(out[AlphabeticGrid.indexOf('b')]).isEqualTo(3.0 / 8)
            assertThat(out[AlphabeticGrid.indexOf('c')]).isEqualTo(1.0 / 8)
            assertThat(out[AlphabeticGrid.indexOf('\'')]).isEqualTo(4.0 / 8)
            assertThat(out[AlphabeticGrid.indexOf('a')]).isEqualTo(0.0)
        }

        @Test
        fun `le tampon fourni est réutilisable d'un appel à l'autre`() {
            val scratch = IntArray(27)

            assertThat(ActiveSet.mask(probabilities('a' to 0.9, 'b' to 0.1), 0.5, scratch)).isEqualTo(mask('a'))
            assertThat(ActiveSet.mask(probabilities('z' to 0.6, 'y' to 0.4), 0.5, scratch)).isEqualTo(mask('z'))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un nombre de probabilités différent de 27 est refusé`() {
            assertThatThrownBy { ActiveSet.masks(DoubleArray(26), doubleArrayOf(0.1)) }
                .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("27 probabilités")
            assertThatThrownBy { ActiveSet.mask(DoubleArray(28), 0.1) }.hasMessageContaining("27 probabilités")
            assertThatThrownBy { ActiveSet.relativeWeights(DoubleArray(3)) }.hasMessageContaining("27 probabilités")
            assertThatThrownBy { ActiveSet.probabilities(LexiconFixtures.sample().distribution(""), DoubleArray(3)) }
                .hasMessageContaining("27 probabilités")
        }

        @Test
        fun `une probabilité négative ou non finie est refusée`() {
            val negative = probabilities('a' to -0.1)
            val infinite = probabilities('a' to Double.POSITIVE_INFINITY)
            val notANumber = probabilities('a' to Double.NaN)

            assertThatThrownBy { ActiveSet.masks(negative, doubleArrayOf(0.1)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ActiveSet.masks(infinite, doubleArrayOf(0.1)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ActiveSet.mask(notANumber, 0.1) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un epsilon hors de zéro inclus à un exclu est refusé`() {
            val p = probabilities('a' to 1.0)

            assertThatThrownBy { ActiveSet.masks(p, doubleArrayOf(-0.01)) }.hasMessageContaining("ε")
            assertThatThrownBy { ActiveSet.masks(p, doubleArrayOf(1.0)) }.hasMessageContaining("ε")
            assertThatThrownBy { ActiveSet.mask(p, 1.0) }.hasMessageContaining("ε")
            assertThatThrownBy { ActiveSet.mask(p, -0.5) }.hasMessageContaining("ε")
        }

        @Test
        fun `un tampon qui n'a pas 27 cases est refusé`() {
            assertThatThrownBy { ActiveSet.mask(probabilities('a' to 1.0), 0.1, IntArray(5)) }.hasMessageContaining("tampon")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une masse nulle active toute la grille`() {
            assertThat(ActiveSet.masks(DoubleArray(27), doubleArrayOf(0.002, 0.5))).containsExactly(AlphabeticGrid.FULL_MASK, AlphabeticGrid.FULL_MASK)
            assertThat(ActiveSet.mask(DoubleArray(27), 0.0)).isEqualTo(AlphabeticGrid.FULL_MASK)
            assertThat(ActiveSet.relativeWeights(DoubleArray(27))).containsOnly(1.0)
        }

        @Test
        fun `epsilon nul garde toutes les lettres de probabilité non nulle et jamais les autres`() {
            val p = probabilities('a' to 0.5, 'b' to 0.3, 'c' to 0.2)

            assertThat(ActiveSet.mask(p, 0.0)).isEqualTo(mask('a', 'b', 'c'))
        }

        @Test
        fun `la masse exacte 1 moins epsilon suffit et la lettre suivante n'est pas ajoutée`() {
            val p = probabilities('a' to 0.5, 'b' to 0.3, 'c' to 0.2)

            // Masse cumulée de a et b : 0,8 = 1 − 0,2 exactement.
            assertThat(ActiveSet.mask(p, 0.2)).isEqualTo(mask('a', 'b'))
            assertThat(ActiveSet.mask(p, 0.19)).isEqualTo(mask('a', 'b', 'c'))
        }

        @Test
        fun `à probabilité égale la lettre de plus petit index passe en premier`() {
            val p = probabilities('c' to 0.25, 'a' to 0.25, 'b' to 0.25, 'd' to 0.25)

            assertThat(ActiveSet.mask(p, 0.75)).isEqualTo(mask('a'))
            assertThat(ActiveSet.mask(p, 0.5)).isEqualTo(mask('a', 'b'))
        }

        @Test
        fun `une seule lettre possible est la seule active, même avec epsilon nul`() {
            assertThat(ActiveSet.mask(probabilities('q' to 1.0), 0.0)).isEqualTo(mask('q'))
            assertThat(ActiveSet.mask(probabilities('\'' to 0.3), 0.4)).isEqualTo(mask('\''))
        }

        @Test
        fun `la dernière case de la grille se classe comme les autres`() {
            val p = probabilities('\'' to 0.6, 'a' to 0.4)

            assertThat(ActiveSet.mask(p, 0.5)).isEqualTo(mask('\''))
        }
    }
}
