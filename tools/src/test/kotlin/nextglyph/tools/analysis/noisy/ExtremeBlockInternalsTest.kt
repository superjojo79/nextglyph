package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyRow
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Les trois étapes du mode extrême simulé, une à une : masses de lettres, ensemble actif, décodage de la frappe. */
class ExtremeBlockInternalsTest {

    private fun lexicon(vararg forms: Pair<String, Long>): LexiconSet {
        val builder = LexiconBuilder("en")
        for ((form, frequency) in forms) builder.add(form, frequency)
        return LexiconSet(builder.build())
    }

    private val words = lexicon("dog" to 1000L, "fog" to 400L, "cat" to 300L)

    private fun simulation(epsilon: Double = 0.2, lambda: Double = 0.6, minPrior: Double = 0.05, lexicons: LexiconSet = words) =
        ExtremeBlockSimulation(lexicons, KeyboardLayouts.QWERTY, 0.3, epsilon, 0.35, lambda, minPrior)

    private fun probabilities(vararg masses: Pair<Char, Double>): DoubleArray {
        val result = DoubleArray(26)
        for ((c, mass) in masses) result[c - 'a'] = mass
        return result
    }

    private fun active(set: BooleanArray): String = ('a'..'z').filter { set[it - 'a'] }.joinToString("")

    @Nested
    inner class HappyPath {
        @Test
        fun `sans élargissement les masses sont celles du lexique après le préfixe`() {
            val result = simulation().probabilities("d", listOf(TypedTap('d', 0.0, 0.0)), 0.0)

            assertThat(result['o' - 'a']).isCloseTo(1000.0, offset(1.0))
            assertThat(result.sum()).isCloseTo(1000.0, offset(1.0))
        }

        @Test
        fun `une frappe entre deux touches ajoute les continuations du préfixe voisin`() {
            // d tapé à mi-chemin de f : « fo » est aussi plausible, ses continuations s'ajoutent au poids κ.
            val result = simulation().probabilities("d", listOf(TypedTap('d', 0.5, 0.0)), 1.0)

            assertThat(result['o' - 'a']).isCloseTo(1400.0, offset(1.0))
        }

        @Test
        fun `kappa pondère la contribution du préfixe voisin`() {
            val half = simulation().probabilities("d", listOf(TypedTap('d', 0.5, 0.0)), 0.5)

            assertThat(half['o' - 'a']).isCloseTo(1200.0, offset(1.0))
        }

        @Test
        fun `une frappe pile sur la touche n'ajoute rien car le voisin est trop peu vraisemblable`() {
            val result = simulation().probabilities("d", listOf(TypedTap('d', 0.0, 0.0)), 1.0)

            assertThat(result['o' - 'a']).isCloseTo(1000.0, offset(1.0))
        }

        @Test
        fun `un préfixe tapé inconnu n'a pas de masse propre mais reçoit celle des voisins`() {
            // « g » n'est le début d'aucun mot ; tapé à mi-chemin de f, il emprunte les continuations de « f ».
            val result = simulation().probabilities("g", listOf(TypedTap('g', -0.5, 0.0)), 1.0)

            assertThat(result['o' - 'a']).isCloseTo(400.0, offset(1.0))
        }

        @Test
        fun `l'ensemble actif prend les lettres les plus massives jusqu'à un moins epsilon`() {
            val set = simulation(epsilon = 0.2).activeSet(probabilities('a' to 0.5, 'b' to 0.3, 'c' to 0.19, 'd' to 0.01), first = false)

            assertThat(active(set)).isEqualTo("ab")
        }

        @Test
        fun `le noyau de la case touchée active donne cette lettre sans regarder les masses`() {
            val set = BooleanArray(26) { true }
            val masses = probabilities('g' to 1.0, 'f' to 0.0001)

            assertThat(simulation(lambda = 2.0).decode(TypedTap('f', 0.2, 0.2), set, masses)).isEqualTo('f')
        }

        @Test
        fun `hors du noyau la lettre la plus massive peut l'emporter sur la touche touchée`() {
            val set = BooleanArray(26) { true }
            val masses = probabilities('g' to 1.0, 'f' to 0.0001)

            assertThat(simulation(lambda = 2.0).decode(TypedTap('f', 0.3, 0.0), set, masses)).isEqualTo('g')
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une case touchée inactive redistribue le tap à une lettre active`() {
            val set = BooleanArray(26)
            set['g' - 'a'] = true
            set['h' - 'a'] = true

            assertThat(simulation().decode(TypedTap('f', 0.0, 0.0), set, probabilities('g' to 1.0, 'h' to 1.0))).isEqualTo('g')
        }

        @Test
        fun `une frappe sur un caractère hors de a à z ne lève pas d'exception`() {
            val set = BooleanArray(26) { true }

            assertThat(simulation().decode(TypedTap('{', 0.0, 0.0), set, DoubleArray(26))).isEqualTo('a')
            assertThat(simulation().decode(TypedTap('`', 0.0, 0.0), set, DoubleArray(26))).isEqualTo('a')
        }

        @Test
        fun `un mot avec une lettre hors de la disposition n'est pas compté`() {
            val tiny = KeyboardLayout(
                LayoutKind.QWERTY,
                listOf(KeyRow(listOf(Key.letter('a', 1f), Key.letter('b', 1f), Key(KeyKind.SPACE, "", 8f)))),
            )
            val counters = ExtremeBlockCounters()

            ExtremeBlockSimulation(lexicon("ab" to 10L, "ac" to 10L), tiny, 0.1).play("ac", ExtremeVariant("spec", 0.0), 1L, counters)

            assertThat(counters.words).isZero()
        }

        @Test
        fun `les mots avec un caractère juste avant a ou juste après z sont refusés`() {
            assertThatThrownBy { simulation().play("a`", ExtremeVariant("x", 0.0), 1L, ExtremeBlockCounters()) }
                .isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { simulation().play("z{", ExtremeVariant("x", 0.0), 1L, ExtremeBlockCounters()) }
                .isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `kappa infini ou indéfini est refusé`() {
            assertThatThrownBy { ExtremeVariant("x", Double.POSITIVE_INFINITY) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { ExtremeVariant("x", Double.NaN) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la masse cumulée exactement égale à un moins epsilon suffit`() {
            val set = simulation(epsilon = 0.2).activeSet(probabilities('a' to 0.5, 'b' to 0.3, 'c' to 0.2), first = false)

            assertThat(active(set)).isEqualTo("ab")
        }

        @Test
        fun `epsilon nul garde toutes les lettres de masse non nulle`() {
            val set = simulation(epsilon = 0.0).activeSet(probabilities('a' to 0.5, 'b' to 0.3, 'c' to 0.0001), first = false)

            assertThat(active(set)).isEqualTo("abc")
        }

        @Test
        fun `une lettre de masse nulle n'est jamais active`() {
            val set = simulation(epsilon = 0.0).activeSet(probabilities('a' to 1.0), first = false)

            assertThat(active(set)).isEqualTo("a")
        }

        @Test
        fun `au premier rang et sans masse toutes les lettres sont actives`() {
            assertThat(active(simulation().activeSet(probabilities('a' to 1.0), first = true))).hasSize(26)
            assertThat(active(simulation().activeSet(DoubleArray(26), first = false))).hasSize(26)
        }

        @Test
        fun `une lettre active de masse minuscule est limitée par la masse minimale`() {
            val set = BooleanArray(26)
            set['f' - 'a'] = true
            set['g' - 'a'] = true
            // g est bien plus massif, mais minPrior = 1 supprime tout avantage : la frappe la plus proche (f) gagne.
            val decoded = simulation(minPrior = 1.0, lambda = 5.0).decode(TypedTap('f', 0.3, 0.0), set, probabilities('g' to 1.0, 'f' to 0.001))

            assertThat(decoded).isEqualTo('f')
        }

        @Test
        fun `sans masse aucune la frappe seule décide`() {
            val set = BooleanArray(26) { true }

            assertThat(simulation().decode(TypedTap('f', 0.6, 0.0), set, DoubleArray(26))).isEqualTo('g')
        }

        @Test
        fun `le noyau s'arrête exactement à un quart de case`() {
            val set = BooleanArray(26) { true }
            val masses = probabilities('g' to 1.0, 'f' to 0.0001)
            val sim = simulation(lambda = 2.0)

            assertThat(sim.decode(TypedTap('f', 0.25, 0.0), set, masses)).isEqualTo('f')
            assertThat(sim.decode(TypedTap('f', 0.0, 0.25), set, masses)).isEqualTo('f')
            assertThat(sim.decode(TypedTap('f', 0.26, 0.0), set, masses)).isEqualTo('g')
        }

        @Test
        fun `epsilon à zéro et à presque un sont acceptés`() {
            assertThat(simulation(epsilon = 0.0)).isNotNull
            assertThat(simulation(epsilon = 0.999)).isNotNull
        }

        @Test
        fun `la somme des lettres actives s'accumule`() {
            val counters = ExtremeBlockCounters()

            counters.active(3)
            counters.active(4)

            assertThat(counters.activeSum).isEqualTo(7)
            assertThat(counters.activeSteps).isEqualTo(2)
            assertThat(counters.meanActive).isEqualTo(3.5)
        }

        @Test
        fun `la masse d'un préfixe voisin trop peu vraisemblable est ignorée`() {
            val result = simulation().probabilities("d", listOf(TypedTap('d', 0.0, 0.0)), 1.0)
            val strict = simulation().probabilities("d", listOf(TypedTap('d', 0.0, 0.0)), 0.0)

            assertThat(result).isEqualTo(strict)
        }

        @Test
        fun `le premier rang n'a pas d'élargissement car il n'y a pas de frappe précédente`() {
            val result = simulation().probabilities("", emptyList(), 1.0)

            assertThat(result.sum()).isCloseTo(1700.0, offset(1.0))
        }
    }
}
