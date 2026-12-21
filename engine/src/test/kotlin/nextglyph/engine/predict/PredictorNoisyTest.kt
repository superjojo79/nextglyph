package nextglyph.engine.predict

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.noisy.NoisyConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Correction automatique sûre (issue #104, §10.4) : le décodeur à canal bruité décide des fautes à la validation. */
class PredictorNoisyTest {

    private val french = listOf(
        "bonjour" to 40_000L, "bon" to 8_000L, "jour" to 8_000L, "c'est" to 90_000L, "le" to 200_000L, "chat" to 3_000L,
        "de" to 1_000_000L, "je" to 100_000L, "monsieur" to 10_000L,
    )
    private val set = LexiconSet(LexiconFixtures.lexicon(french, "fr"))

    private fun predictor(
        noisy: NoisyConfig = NoisyConfig(),
        rejections: RejectionStore = InMemoryRejectionStore(),
        blocked: (String) -> Boolean = { false },
    ) = Predictor(mapOf("fr" to set), KeyboardLayouts.AZERTY, PredictionConfig(noisy = noisy), rejections, blockedAutocommit = blocked)

    private val engine = predictor()
    private val before = predictor(NoisyConfig(enabled = false))
    private val state = engine.initialLanguageState("fr")

    /** Frappes au centre des touches tapées, sauf aux positions de [shifted] (index → décalage horizontal). */
    private fun taps(word: String, shifted: Map<Int, Double> = emptyMap()) =
        WordTaps(word.map { c -> if (c in 'a'..'z') TypedTap(c, 0.0, 0.0) else null }.mapIndexed { i, t -> t?.let { TypedTap(it.letter, shifted[i] ?: 0.0, 0.0) } })

    private fun Predictor.at(text: String, taps: WordTaps?, settings: PredictionSettings = PredictionSettings()) =
        predict(text, state, settings, taps)

    /** Frappe sur `p` déplacée vers `o` de [dx] (négatif : vers la gauche). */
    private fun towardO(dx: Double) = taps("bonjpur", mapOf(4 to dx))

    @Nested
    inner class HappyPath {
        @Test
        fun `deux fautes hors de portée du moteur sont corrigées`() {
            val typo = taps("bpnjpur", mapOf(1 to -0.45, 4 to -0.45))

            assertThat(before.at("bpnjpur", typo).case).isEqualTo(SpaceCase.LITERAL)
            val p = engine.at("bpnjpur", typo)
            assertThat(p.case).isEqualTo(SpaceCase.DOMINANT)
            assertThat(p.inserted).isEqualTo("bonjour")
            assertThat(p.candidates.first().key).isEqualTo("bonjour")
            assertThat(p.bar.center?.text).isEqualTo("bonjour")
            assertThat(p.bar.center?.highlighted).isTrue()
        }

        @Test
        fun `une faute tapée près de la lettre voulue est corrigée`() {
            val p = engine.at("bonjpur", towardO(-0.45))

            assertThat(p.case).isEqualTo(SpaceCase.DOMINANT)
            assertThat(p.inserted).isEqualTo("bonjour")
        }

        @Test
        fun `une correction douteuse du moteur est retenue et seulement proposée`() {
            // Frappe au centre du `p` : rien ne dit que l'utilisateur voulait `o`.
            val centered = towardO(0.0)

            assertThat(before.at("bonjpur", centered).case).isEqualTo(SpaceCase.DOMINANT)
            val p = engine.at("bonjpur", centered)
            assertThat(p.case).isEqualTo(SpaceCase.LITERAL)
            assertThat(p.inserted).isEqualTo("bonjpur")
            assertThat(p.bar.slots.map { it.text }).contains("bonjour")
        }

        @Test
        fun `une complétion n'est pas jugée par le décodeur`() {
            val typed = taps("bonjo")

            assertThat(engine.at("bonjo", typed).case).isEqualTo(before.at("bonjo", typed).case)
            assertThat(engine.at("bonjo", typed).inserted).isEqualTo(before.at("bonjo", typed).inserted)
        }

        @Test
        fun `une apostrophe rétablie n'est pas jugée par le décodeur`() {
            val typed = taps("cest")

            assertThat(engine.at("cest", typed).inserted).isEqualTo(before.at("cest", typed).inserted).isEqualTo("c'est")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans position de frappe, le moteur décide comme avant`() {
            assertThat(engine.at("bonjpur", null).case).isEqualTo(SpaceCase.DOMINANT)
            assertThat(engine.at("bonjpur", null).inserted).isEqualTo("bonjour")
        }

        @Test
        fun `une correction refusée deux fois n'est plus faite`() {
            val rejections = InMemoryRejectionStore()
            repeat(2) { rejections.recordRejection("bonjpur", "bonjour") }

            assertThat(predictor(rejections = rejections).at("bonjpur", towardO(-0.45)).case).isEqualTo(SpaceCase.LITERAL)
        }

        @Test
        fun `un mot bloqué n'est jamais inséré par le décodeur`() {
            assertThat(predictor(blocked = { it == "bonjour" }).at("bonjpur", towardO(-0.45)).case).isEqualTo(SpaceCase.LITERAL)
        }

        @Test
        fun `sans validation par espace, rien n'est corrigé`() {
            assertThat(engine.at("bonjpur", towardO(-0.45), PredictionSettings(autocommit = false)).case).isEqualTo(SpaceCase.LITERAL)
        }

        @Test
        fun `un sigle n'est jamais corrigé`() {
            assertThat(engine.at("BONJPUR", towardO(-0.45)).inserted).isEqualTo("BONJPUR")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le seuil dépend de la prudence`() {
            val corrector = nextglyph.engine.predict.noisy.NoisyCorrector(listOf(set), KeyboardLayouts.AZERTY, NoisyConfig())
            // Décalage pour lequel le mot corrigé a une probabilité entre 0,90 (Audacieuse) et 0,97 (Prudente).
            val dx = (0..50).map { -it / 100.0 }.firstOrNull {
                val p = corrector.judge("bonjpur", towardO(it).taps, nextglyph.engine.adapt.TapSpatialModel.NONE, null, doubleArrayOf(1.0))?.posterior ?: 0.0
                p > 0.90 && p < 0.97
            }
            assertThat(dx).isNotNull()

            assertThat(engine.at("bonjpur", towardO(dx!!), PredictionSettings(prudence = Prudence.BOLD)).case).isEqualTo(SpaceCase.DOMINANT)
            assertThat(engine.at("bonjpur", towardO(dx), PredictionSettings(prudence = Prudence.CAUTIOUS)).case).isEqualTo(SpaceCase.LITERAL)
        }

        @Test
        fun `un mot connu n'est jamais jugé`() {
            assertThat(engine.at("bon", taps("bon")).case).isEqualTo(SpaceCase.WORD)
        }

        @Test
        fun `les seuils de la correction sûre suivent la prudence`() {
            assertThat(Prudence.CAUTIOUS.noisyThreshold).isEqualTo(0.97)
            assertThat(Prudence.NORMAL.noisyThreshold).isEqualTo(0.95)
            assertThat(Prudence.BOLD.noisyThreshold).isEqualTo(0.90)
        }

        @Test
        fun `désactivé, le décodeur ne change rien`() {
            val centered = towardO(0.0)

            assertThat(before.at("bonjpur", centered).inserted).isEqualTo("bonjour")
        }
    }
}
