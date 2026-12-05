package nextglyph.tools.analysis.extreme

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeGridTest {

    private fun probabilities(vararg entries: Pair<Char, Double>): DoubleArray {
        val p = DoubleArray(ExtremeGrid.SIZE)
        for ((c, v) in entries) p[ExtremeGrid.indexOf(c)] = v
        return p
    }

    private fun mask(vararg letters: Char): Int = letters.fold(0) { m, c -> m or (1 shl ExtremeGrid.indexOf(c)) }

    private val ones = DoubleArray(ExtremeGrid.SIZE) { 1.0 }

    @Nested
    inner class HappyPath {
        @Test
        fun `la grille est faite de trois rangées de neuf cases dans l'ordre alphabétique`() {
            assertThat(ExtremeGrid.SIZE).isEqualTo(27)
            assertThat(ExtremeGrid.CHARS).isEqualTo("abcdefghijklmnopqrstuvwxyz'")
            assertThat(ExtremeGrid.indexOf('a')).isEqualTo(0)
            assertThat(ExtremeGrid.indexOf('i')).isEqualTo(8)
            assertThat(ExtremeGrid.indexOf('j')).isEqualTo(9)
            assertThat(ExtremeGrid.indexOf('\'')).isEqualTo(26)
            assertThat(ExtremeGrid.column(ExtremeGrid.indexOf('k'))).isEqualTo(1)
            assertThat(ExtremeGrid.row(ExtremeGrid.indexOf('k'))).isEqualTo(1)
            assertThat(ExtremeGrid.centerX(ExtremeGrid.indexOf('k'))).isEqualTo(1.5)
            assertThat(ExtremeGrid.centerY(ExtremeGrid.indexOf('s'))).isEqualTo(2.5)
            assertThat(Integer.bitCount(ExtremeGrid.FULL_MASK)).isEqualTo(27)
        }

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

            val masks = ActiveSet.masks(p, doubleArrayOf(0.5, 0.1, 0.25))

            assertThat(masks).containsExactly(mask('a'), mask('a', 'b', 'c'), mask('a', 'b'))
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
        fun `avec une seule lettre active toute la grille la tape`() {
            val decoder = ZoneDecoder()
            val e = mask('e')

            assertThat(decoder.owner(8.9, 2.9, e, ones)).isEqualTo(ExtremeGrid.indexOf('e'))
            assertThat(decoder.owner(0.1, 0.1, e, ones)).isEqualTo(ExtremeGrid.indexOf('e'))
            assertThat(decoder.areas(e, ones)[ExtremeGrid.indexOf('e')]).isEqualTo(27.0)
        }

        @Test
        fun `deux lettres voisines de même poids se partagent la grille sur la médiatrice`() {
            val areas = ZoneDecoder().areas(mask('a', 'b'), ones)

            assertThat(areas[0]).isEqualTo(3.0)
            assertThat(areas[1]).isEqualTo(24.0)
            assertThat(areas.sum()).isEqualTo(27.0)
        }

        @Test
        fun `une lettre plus probable gagne de la surface sur sa voisine`() {
            val relative = DoubleArray(ExtremeGrid.SIZE)
            relative[0] = 1.0
            relative[1] = 0.05

            val areas = ZoneDecoder().areas(mask('a', 'b'), relative)

            assertThat(areas[0]).isGreaterThan(3.0)
            assertThat(areas[0] + areas[1]).isEqualTo(27.0)
        }

        @Test
        fun `le noyau d'une lettre active lui est garanti même face à une lettre bien plus probable`() {
            val relative = DoubleArray(ExtremeGrid.SIZE)
            relative[0] = 0.05
            relative[1] = 1.0

            val owner = ZoneDecoder(ZoneConfig(lambda = 5.0)).owner(0.7, 0.3, mask('a', 'b'), relative)

            assertThat(owner).isEqualTo(0)
        }

        @Test
        fun `hors du noyau la lettre active la plus proche reçoit le tap`() {
            val owner = ZoneDecoder().owner(1.2, 0.5, mask('a', 'c'), ones)

            // 1,2 : à 0,7 de « a » et à 1,3 de « c ».
            assertThat(owner).isEqualTo(0)
        }

        @Test
        fun `la mesure des aires est identique au décodage point par point`() {
            val relative = DoubleArray(ExtremeGrid.SIZE) { 0.05 + (it * 37 % 20) / 20.0 }
            val m = mask('a', 'e', 'k', 'o', 'p', 't', 'z', '\'')
            val decoder = ZoneDecoder(ZoneConfig(resolution = 5))
            val brute = IntArray(ExtremeGrid.SIZE)
            for (iy in 0 until 15) for (ix in 0 until 45) brute[decoder.owner((ix + 0.5) / 5, (iy + 0.5) / 5, m, relative)]++

            val areas = decoder.areas(m, relative)

            for (c in 0 until ExtremeGrid.SIZE) assertThat(areas[c]).isEqualTo(brute[c] / 25.0)
        }

        @Test
        fun `l'aire de chaque zone est mesurée en cases`() {
            val areas = ZoneDecoder(ZoneConfig(resolution = 4)).areas(mask('a', 'z'), ones)

            assertThat(areas.sum()).isCloseTo(27.0, Offset.offset(1e-9))
            assertThat(areas.count { it > 0.0 }).isEqualTo(2)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un nombre de probabilités différent de 27 est refusé`() {
            assertThatThrownBy { ActiveSet.masks(DoubleArray(26), doubleArrayOf(0.1)) }
                .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("27 probabilités")
        }

        @Test
        fun `une probabilité négative ou non finie est refusée`() {
            val negative = probabilities('a' to -0.1)
            val infinite = probabilities('a' to Double.POSITIVE_INFINITY)

            assertThatThrownBy { ActiveSet.masks(negative, doubleArrayOf(0.1)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ActiveSet.masks(infinite, doubleArrayOf(0.1)) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un epsilon hors de zéro inclus à un exclu est refusé`() {
            val p = probabilities('a' to 1.0)

            assertThatThrownBy { ActiveSet.masks(p, doubleArrayOf(-0.01)) }.hasMessageContaining("ε")
            assertThatThrownBy { ActiveSet.masks(p, doubleArrayOf(1.0)) }.hasMessageContaining("ε")
        }

        @Test
        fun `un ensemble actif vide ou hors grille est refusé`() {
            val decoder = ZoneDecoder()

            assertThatThrownBy { decoder.owner(1.0, 1.0, 0, ones) }.hasMessageContaining("au moins une lettre")
            assertThatThrownBy { decoder.areas(0, ones) }.hasMessageContaining("au moins une lettre")
            assertThatThrownBy { decoder.owner(1.0, 1.0, 1 shl 27, ones) }.hasMessageContaining("au moins une lettre")
        }

        @Test
        fun `un nombre de poids relatifs différent de 27 est refusé`() {
            assertThatThrownBy { ZoneDecoder().owner(1.0, 1.0, mask('a'), DoubleArray(3)) }
                .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("27 poids")
        }

        @Test
        fun `des paramètres de zone invalides sont refusés`() {
            assertThatThrownBy { ZoneConfig(sigma = 0.0) }.hasMessageContaining("σ")
            assertThatThrownBy { ZoneConfig(lambda = -1.0) }.hasMessageContaining("λ")
            assertThatThrownBy { ZoneConfig(minPrior = 0.0) }.hasMessageContaining("plancher")
            assertThatThrownBy { ZoneConfig(minPrior = 1.1) }.hasMessageContaining("plancher")
            assertThatThrownBy { ZoneConfig(coreFraction = 1.1) }.hasMessageContaining("noyau")
            assertThatThrownBy { ZoneConfig(coreFraction = -0.1) }.hasMessageContaining("noyau")
            assertThatThrownBy { ZoneConfig(resolution = 0) }.hasMessageContaining("résolution")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un caractère hors de la grille n'a pas d'index`() {
            assertThat(ExtremeGrid.indexOf('-')).isEqualTo(-1)
            assertThat(ExtremeGrid.indexOf('é')).isEqualTo(-1)
        }

        @Test
        fun `une masse nulle active toute la grille`() {
            assertThat(ActiveSet.masks(DoubleArray(27), doubleArrayOf(0.002, 0.5))).containsExactly(ExtremeGrid.FULL_MASK, ExtremeGrid.FULL_MASK)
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
        fun `à score égal la case sous le doigt l'emporte`() {
            // x = 1,0 : sur la médiatrice de « a » et « b », hors des deux noyaux ; la case touchée est « b ».
            assertThat(ZoneDecoder().owner(1.0, 0.5, mask('a', 'b'), ones)).isEqualTo(1)
            // x = 0,999 : la case touchée est « a ».
            assertThat(ZoneDecoder().owner(0.999, 0.5, mask('a', 'b'), ones)).isEqualTo(0)
        }

        @Test
        fun `le bord du noyau appartient au noyau`() {
            val relative = DoubleArray(ExtremeGrid.SIZE)
            relative[0] = 0.05
            relative[1] = 1.0
            val decoder = ZoneDecoder(ZoneConfig(lambda = 5.0))

            // Noyau de « a » : [0,25 ; 0,75] × [0,25 ; 0,75].
            assertThat(decoder.owner(0.75, 0.75, mask('a', 'b'), relative)).isEqualTo(0)
            assertThat(decoder.owner(0.76, 0.5, mask('a', 'b'), relative)).isEqualTo(1)
        }

        @Test
        fun `un point hors de la grille est ramené au bord`() {
            val decoder = ZoneDecoder()

            assertThat(decoder.owner(-3.0, -3.0, mask('a', 'z'), ones)).isEqualTo(0)
            assertThat(decoder.owner(30.0, 30.0, mask('a', 'z'), ones)).isEqualTo(ExtremeGrid.indexOf('z'))
        }

        @Test
        fun `sans noyau la lettre la plus proche gagne même dans la case d'une lettre peu probable`() {
            val relative = DoubleArray(ExtremeGrid.SIZE)
            relative[0] = 0.05
            relative[1] = 1.0

            val owner = ZoneDecoder(ZoneConfig(coreFraction = 0.0, lambda = 5.0)).owner(0.5, 0.5, mask('a', 'b'), relative)

            assertThat(owner).isEqualTo(1)
        }

        @Test
        fun `la lettre voulue inactive n'a aucune zone`() {
            val areas = ZoneDecoder().areas(mask('a', 'b'), ones)

            assertThat(areas[2]).isEqualTo(0.0)
            assertThat(ExtremeGrid.isActive(mask('a'), 1)).isFalse()
            assertThat(ExtremeGrid.isActive(mask('a'), 0)).isTrue()
        }
    }
}
