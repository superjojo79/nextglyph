package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * Le décodeur optimisé (issue #104, coût) rend ce que rendait l'ancien ([ReferenceEditDecoder]) : mêmes mots, même
 * ordre, mêmes scores à 1e-9 près, même renoncement. La saisie est rejouée frappe par frappe sur la même instance,
 * avec effacements, frappes déplacées et modèle spatial changé, pour exercer la reprise des couches.
 */
class EditDecoderEquivalenceTest {

    private val letters = "aeinorst"

    /** Mots tirés d'un petit alphabet, aux fréquences souvent égales : beaucoup de voisins et d'ex æquo. */
    private fun lexicon(seed: Int, size: Int = 600): LexiconSet {
        val random = Random(seed)
        fun words(count: Int) = List(count) {
            val word = String(CharArray(1 + random.nextInt(7)) { letters.random(random) })
            val marked = when (random.nextInt(20)) {
                0 -> "${word.take(1)}'$word"
                1 -> "$word-${word.take(2)}"
                else -> word
            }
            marked to (1L shl random.nextInt(4))
        }.distinctBy { it.first }
        return LexiconSet(listOf(LexiconFixtures.lexicon(words(size), "fr"), LexiconFixtures.lexicon(words(size / 3), "fr")))
    }

    private class Shifted(val shift: Float) : TapSpatialModel {
        override fun offsetX(letter: Char) = if (letter in "aio") shift else 0f
        override fun offsetY(letter: Char) = 0f
        override fun sigmaScaleX(letter: Char) = 1f
        override fun sigmaScaleY(letter: Char) = 1f
    }

    /** Nombre d'appels comparés, dont renoncements, et couches reprises. */
    private class Tally {
        var calls = 0
        var refused = 0
        var hypotheses = 0
        var reused = 0

        /** Appels suivis d'un élagage qui garde des préfixes : le cache a diminué sans être vidé. */
        var pruned = 0
    }

    /** Compare un décodeur gardé d'une frappe à l'autre à l'ancien décodeur, ou, si [fresh], à un décodeur neuf à chaque appel. */
    private fun replay(
        config: NoisyConfig,
        seed: Int,
        sequences: Int = 60,
        size: Int = 600,
        fresh: Boolean = false,
        maxErrors: (Random) -> Int = { 2 },
    ): Tally {
        val lexicon = lexicon(seed, size)
        val tapModel = NoisyTapModel(KeyboardLayouts.AZERTY, config.sigma)
        val decoder = EditDecoder(lexicon, tapModel, config)
        val random = Random(seed * 31)
        val tally = Tally()
        var spatial: TapSpatialModel = TapSpatialModel.NONE
        repeat(sequences) {
            val typed = StringBuilder()
            val taps = ArrayList<TypedTap?>()
            val errors = maxErrors(random)
            repeat(14) {
                when (val action = random.nextInt(12)) {
                    0 -> if (typed.isNotEmpty()) {
                        typed.setLength(typed.length - 1)
                        taps.removeAt(taps.lastIndex)
                    }
                    // Une frappe du début change : les couches qui en dépendent sont refaites.
                    1 -> if (typed.isNotEmpty()) {
                        val at = random.nextInt(typed.length)
                        taps[at] = tap(typed[at], random)
                    }
                    2 -> spatial = Shifted(random.nextInt(-3, 4) / 10f)
                    else -> {
                        val c = if (action == 3) "'-".random(random) else (letters + "pzq").random(random)
                        typed.append(c)
                        taps += tap(c, random)
                    }
                }
                if (typed.isNotEmpty()) {
                    val text = typed.toString()
                    val expected = if (fresh) {
                        EditDecoder(lexicon, tapModel, config).decode(text, taps.toList(), spatial, errors)
                    } else {
                        ReferenceEditDecoder(lexicon, tapModel, config).decode(text, taps.toList(), spatial, errors)
                    }
                    val cached = decoder.cacheSize
                    compare(decoder, expected, text, taps, spatial, errors, tally)
                    if (decoder.cacheSize in 1 until cached) tally.pruned++
                }
            }
        }
        return tally
    }

    private fun tap(c: Char, random: Random): TypedTap? =
        if (c !in 'a'..'z' || random.nextInt(15) == 0) null else TypedTap(c, (random.nextInt(-5, 6)) / 10.0, (random.nextInt(-5, 6)) / 10.0)

    private fun compare(decoder: EditDecoder, expected: List<NoisyHypothesis>?, typed: String, taps: List<TypedTap?>, spatial: TapSpatialModel, maxErrors: Int, tally: Tally) {
        val actual = decoder.decode(typed, taps.toList(), spatial, maxErrors)
        tally.calls++
        tally.reused += decoder.reused
        if (expected == null) {
            tally.refused++
            assertThat(actual).`as`("renoncement pour « $typed »").isNull()
            return
        }
        assertThat(actual).`as`("réponse pour « $typed »").isNotNull
        assertThat(actual!!.map { it.word }).`as`("classement pour « $typed »").isEqualTo(expected.map { it.word })
        for ((a, e) in actual.zip(expected)) {
            tally.hypotheses++
            assertThat(a.errors).isEqualTo(e.errors)
            assertThat(a.logLikelihood).isCloseTo(e.logLikelihood, within(1e-9))
            assertThat(a.logPrior).isCloseTo(e.logPrior, within(1e-9))
        }
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le classement et les scores sont ceux de l'ancien décodeur`() {
            val tally = replay(NoisyConfig(), seed = 1)

            assertThat(tally.calls).isGreaterThan(600)
            assertThat(tally.hypotheses).isGreaterThan(3000)
            assertThat(tally.reused).`as`("des couches sont reprises").isGreaterThan(tally.calls)
            assertThat(tally.refused).isZero()
        }

        @Test
        fun `avec un faisceau étroit, les ex aequo sont départagés comme par un tri stable`() {
            for (beam in listOf(1, 3, 8)) {
                val tally = replay(NoisyConfig(beam = beam), seed = 2 + beam)

                assertThat(tally.hypotheses).isGreaterThan(100)
            }
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `le budget fait renoncer aux mêmes frappes, couches reprises comprises`() {
            for (budget in listOf(150, 250, 400)) {
                val tally = replay(NoisyConfig(nodeBudget = budget), seed = 7)

                assertThat(tally.refused).`as`("budget $budget").isGreaterThan(0).isLessThan(tally.calls)
            }
        }

        @Test
        fun `les mêmes arguments invalides sont refusés`() {
            val decoder = EditDecoder(lexicon(1), NoisyTapModel(KeyboardLayouts.AZERTY, 0.3), NoisyConfig())

            assertThatThrownBy { decoder.decode("", emptyList(), TapSpatialModel.NONE, 2) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { decoder.decode("a", emptyList(), TapSpatialModel.NONE, 2) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { decoder.decode("a", listOf(null), TapSpatialModel.NONE, -1) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un cache minuscule, vidé entre deux frappes, ne change rien`() {
            for (limit in listOf(1, 40, 300)) assertThat(replay(NoisyConfig(cacheLimit = limit), seed = 11, sequences = 30).hypotheses).isGreaterThan(500)
        }

        /**
         * Après un élagage partiel, les préfixes gardés portent encore les marques des fusions passées : aucune fusion
         * suivante ne doit les prendre pour les siennes. Il faut des centaines d'élagages pour que deux marques se
         * rencontrent, d'où la longueur des relectures, comparées à un décodeur neuf.
         */
        @Test
        fun `un cache de 300 distributions, élagué à répétition, rend ce que rend un décodeur neuf`() {
            val tally = replay(NoisyConfig(cacheLimit = 300), seed = 17, sequences = 400, fresh = true)

            assertThat(tally.pruned).`as`("élagages partiels").isGreaterThan(20)
            assertThat(tally.hypotheses).isGreaterThan(5000)
        }

        @Test
        fun `aux réglages par défaut, un cache élagué à répétition rend ce que rend un décodeur neuf`() {
            val tally = replay(NoisyConfig(), seed = 6, sequences = 2000, size = 20_000, fresh = true)

            assertThat(tally.pruned).`as`("élagages partiels").isGreaterThan(20)
            assertThat(tally.hypotheses).isGreaterThan(5000)
        }

        @Test
        fun `le nombre de fautes permis peut changer d'un mot à l'autre`() {
            val tally = replay(NoisyConfig(), seed = 13) { it.nextInt(3) }

            assertThat(tally.hypotheses).isGreaterThan(500)
        }

        @Test
        fun `après l'oubli, la même frappe est recalculée avec le même résultat`() {
            val lexicon = lexicon(5)
            val tapModel = NoisyTapModel(KeyboardLayouts.AZERTY, 0.3)
            val decoder = EditDecoder(lexicon, tapModel, NoisyConfig())
            val taps = "ainsrt".map { TypedTap(it, 0.1, 0.0) }
            val first = decoder.decode("ainsrt", taps, TapSpatialModel.NONE, 2)!!.map { it.word to it.score }
            decoder.forget()

            assertThat(decoder.cacheSize).isZero()
            assertThat(decoder.decode("ainsrt", taps, TapSpatialModel.NONE, 2)!!.map { it.word to it.score }).isEqualTo(first)
            assertThat(decoder.reused).isZero()
            decoder.decode("ainsrt", taps, TapSpatialModel.NONE, 2)
            assertThat(decoder.reused).isEqualTo(7)
        }
    }
}
