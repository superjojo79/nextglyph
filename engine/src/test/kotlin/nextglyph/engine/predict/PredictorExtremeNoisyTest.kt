package nextglyph.engine.predict

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.noisy.NoisyConfig
import nextglyph.engine.predict.noisy.NoisyCorrector
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Décision de la correction sûre sur des frappes du mode extrême (issue #104, NC4). */
class PredictorExtremeNoisyTest {

    private val french = listOf(
        "bonjour" to 40_000L, "bon" to 8_000L, "jour" to 8_000L, "c'est" to 90_000L, "le" to 200_000L, "chat" to 3_000L,
        "de" to 1_000_000L, "je" to 100_000L, "monsieur" to 10_000L,
    )
    private val set = LexiconSet(LexiconFixtures.lexicon(french, "fr"))
    private val surface = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)

    private fun predictor(noisy: NoisyConfig = NoisyConfig()) =
        Predictor(mapOf("fr" to set), KeyboardLayouts.AZERTY, PredictionConfig(noisy = noisy))

    private val engine = predictor()

    /** Prédicteur dont le décodeur peut corriger seul en mode extrême, à partir de [threshold]. */
    private fun solo(threshold: Double) = predictor(NoisyConfig(extremeSoloThreshold = threshold))

    /** Frappes du mode extrême au centre des cases, sauf aux positions de [shifted] (index → décalage en cases). */
    private fun taps(word: String, shifted: Map<Int, Double> = emptyMap()) =
        WordTaps(word.mapIndexed { i, c -> TypedTap(c, shifted[i] ?: 0.0, 0.0) }, TapSpatialModel.NONE, surface)

    private fun Predictor.at(text: String, taps: WordTaps?) = predict(text, initialLanguageState("fr"), PredictionSettings(), taps)

    private fun posterior(text: String, taps: WordTaps): Double =
        NoisyCorrector(listOf(set), KeyboardLayouts.AZERTY, NoisyConfig())
            .judge(text, taps.taps, TapSpatialModel.NONE, null, doubleArrayOf(1.0), taps.surface)?.posterior ?: 0.0

    /** Décalages vers « o » (à gauche de « p ») pour lesquels la probabilité est entre 0,97 et 0,999999. */
    private fun doubtful(text: String, at: List<Int>): Map<Int, Double> = (30..100).map { d -> at.associateWith { -d / 100.0 } }
        .first { posterior(text, taps(text, it)) in 0.97..0.999999 }

    @Nested
    inner class HappyPath {
        @Test
        fun `avec un seuil réglé, une quasi-certitude suffit au décodeur seul`() {
            val typed = taps("bpnjpur", mapOf(1 to -1.0, 4 to -1.0))

            val p = solo(0.999999).at("bpnjpur", typed)

            assertThat(p.case).isEqualTo(SpaceCase.DOMINANT)
            assertThat(p.inserted).isEqualTo("bonjour")
        }

        @Test
        fun `le mot que le moteur propose aussi n'exige que le seuil de la prudence`() {
            val shifts = doubtful("bonjpur", listOf(4))
            val typed = taps("bonjpur", shifts)

            assertThat(engine.at("bonjpur", null).inserted).isEqualTo("bonjour")
            assertThat(engine.at("bonjpur", typed).inserted).isEqualTo("bonjour")
        }

        @Test
        fun `les positions sont jugées sur les cases de la disposition extrême`() {
            val corrector = NoisyCorrector(listOf(set), KeyboardLayouts.AZERTY, NoisyConfig())
            // Sur la grille alphabétique, « o » est une case sous « f » ; en AZERTY, ce point est loin de « o ».
            val typed = taps("bfnjour")
            val below = listOf(typed.taps[0], TypedTap('f', 0.0, 1.0)) + typed.taps.drop(2)

            val onGrid = corrector.judge("bfnjour", below, TapSpatialModel.NONE, null, doubleArrayOf(1.0), surface)!!
            val onAzerty = corrector.judge("bfnjour", below, TapSpatialModel.NONE, null, doubleArrayOf(1.0))!!

            assertThat(onGrid.posterior).isGreaterThan(0.99)
            assertThat(onAzerty.posterior).isLessThan(onGrid.posterior)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `par défaut, le décodeur ne corrige jamais seul en mode extrême, même certain`() {
            val typed = taps("bpnjpur", mapOf(1 to -1.0, 4 to -1.0))

            val p = engine.at("bpnjpur", typed)

            assertThat(p.case).isEqualTo(SpaceCase.LITERAL)
            assertThat(p.inserted).isEqualTo("bpnjpur")
        }

        @Test
        fun `une faute que le décodeur voit sans la corriger est retenue avant d'être apprise`() {
            val typed = taps("bpnjpur", mapOf(1 to -1.0, 4 to -1.0))
            val off = predictor(NoisyConfig(extreme = false))

            assertThat(engine.at("bpnjpur", typed).held).isTrue()
            assertThat(off.at("bpnjpur", typed).held).isFalse()
        }

        @Test
        fun `sous le seuil réglé, le décodeur seul ne corrige pas`() {
            val shifts = doubtful("bpnjpur", listOf(1, 4))
            val typed = taps("bpnjpur", shifts)

            assertThat(solo(0.999999).at("bpnjpur", typed).case).isEqualTo(SpaceCase.LITERAL)
            assertThat(solo(0.0).at("bpnjpur", typed).inserted).isEqualTo("bonjour")
        }

        @Test
        fun `une correction du moteur que le point touché dément n'est pas faite`() {
            val centered = taps("bonjpur")

            assertThat(engine.at("bonjpur", null).case).isEqualTo(SpaceCase.DOMINANT)
            assertThat(engine.at("bonjpur", centered).case).isEqualTo(SpaceCase.LITERAL)
        }

        @Test
        fun `désactivée en mode extrême, la correction laisse le moteur décider sans les positions`() {
            val off = predictor(NoisyConfig(extreme = false))
            val typed = taps("bpnjpur", mapOf(1 to -1.0, 4 to -1.0))

            assertThat(off.at("bpnjpur", typed)).usingRecursiveComparison().isEqualTo(off.at("bpnjpur", null))
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les positions du mode extrême ne changent pas les candidats du moteur`() {
            val typed = taps("bonj")

            assertThat(engine.at("bonj", typed).candidates).isEqualTo(engine.at("bonj", null).candidates)
        }

        @Test
        fun `un même texte est jugé à nouveau quand la disposition change`() {
            val corrector = NoisyCorrector(listOf(set), KeyboardLayouts.AZERTY, NoisyConfig())
            val taps = listOf(TypedTap('b', 0.0, 0.0), TypedTap('f', 0.0, 1.0)) + "njour".map { TypedTap(it, 0.0, 0.0) }

            val first = corrector.judge("bfnjour", taps, TapSpatialModel.NONE, null, doubleArrayOf(1.0))!!
            val second = corrector.judge("bfnjour", taps, TapSpatialModel.NONE, null, doubleArrayOf(1.0), surface)!!

            assertThat(second.posterior).isGreaterThan(first.posterior)
        }
    }
}
