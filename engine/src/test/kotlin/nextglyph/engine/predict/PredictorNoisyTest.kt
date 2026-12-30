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

    /** Second avis qui ne reclasse rien et donne [probability] au mot `bonjour` de la phrase, presque rien aux autres. */
    private class Judge(val probability: Double) : CandidateRanker {
        var asked: List<String> = emptyList()

        override fun rank(candidates: List<Candidate>): List<Candidate>? = null

        override fun contextProbabilities(texts: List<String>): List<Double> {
            asked = texts
            return texts.map { if (it.equals("bonjour", ignoreCase = true)) probability else 1e-7 }
        }
    }

    private fun Predictor.judged(ranker: CandidateRanker, taps: WordTaps, text: String = "bonjpur") =
        predict(text, state, PredictionSettings(), taps, ranker)

    @Nested
    inner class NeuralJudge {
        @Test
        fun `le juge fait corriger un mot que la phrase attend`() {
            val centered = towardO(0.0)
            val judge = Judge(0.9)

            val p = engine.judged(judge, centered)

            assertThat(engine.at("bonjpur", centered).case).isEqualTo(SpaceCase.LITERAL)
            assertThat(p.case).isEqualTo(SpaceCase.DOMINANT)
            assertThat(p.inserted).isEqualTo("bonjour")
            assertThat(judge.asked).contains("bonjour")
        }

        @Test
        fun `le juge retient un mot que la phrase n'attend pas`() {
            // La frappe la moins déplacée que le décodeur seul corrige : la confiance est au bord du seuil.
            val marginal = (1..50).map { towardO(-it / 100.0) }.first { engine.at("bonjpur", it).case == SpaceCase.DOMINANT }

            val p = engine.judged(Judge(0.0), marginal)

            assertThat(p.case).isEqualTo(SpaceCase.LITERAL)
        }

        @Test
        fun `la majuscule tapée est celle des textes soumis`() {
            val judge = Judge(0.9)

            engine.judged(judge, towardO(0.0), "Bonjpur")

            assertThat(judge.asked).contains("Bonjour")
        }

        @Test
        fun `un texte tapé que la phrase attend est laissé tel quel`() {
            val marginal = (1..50).map { towardO(-it / 100.0) }.first { engine.at("bonjpur", it).case == SpaceCase.DOMINANT }
            val expects = object : CandidateRanker {
                override fun rank(candidates: List<Candidate>): List<Candidate>? = null

                override fun contextProbabilities(texts: List<String>) = texts.map { if (it == "bonjpur") 0.9 else 1e-7 }
            }

            assertThat(engine.judged(expects, marginal).case).isEqualTo(SpaceCase.LITERAL)
        }

        @Test
        fun `un avis incomplet ou incohérent est ignoré`() {
            val typed = towardO(-0.45)
            val alone = engine.at("bonjpur", typed)

            for (answer in listOf<(List<String>) -> List<Double>?>({ null }, { emptyList() }, { t -> t.map { Double.NaN } }, { t -> t.map { 1.5 } }, { t -> t.map { -0.1 } })) {
                val ranker = object : CandidateRanker {
                    override fun rank(candidates: List<Candidate>): List<Candidate>? = null

                    override fun contextProbabilities(texts: List<String>) = answer(texts)
                }
                val p = engine.judged(ranker, typed)
                assertThat(p.case).isEqualTo(alone.case)
                assertThat(p.candidates.first().probability).isEqualTo(alone.candidates.first().probability)
            }
        }

        @Test
        fun `un reclasseur sans juge laisse le décodeur décider seul`() {
            val typed = towardO(-0.45)

            val p = engine.judged({ null }, typed)

            assertThat(p.inserted).isEqualTo(engine.at("bonjpur", typed).inserted)
        }

        @Test
        fun `les mots d'une autre langue que la phrase ne sont pas soumis au juge`() {
            val english = LexiconSet(LexiconFixtures.lexicon(listOf("bonspur" to 50_000L, "the" to 200_000L), "en"))
            val bilingual = Predictor(mapOf("fr" to set, "en" to english), KeyboardLayouts.AZERTY)
            val judge = Judge(0.9)

            bilingual.predict("bonjpur", bilingual.initialLanguageState("fr"), PredictionSettings(), towardO(0.0), judge)

            assertThat(judge.asked).contains("bonjour").doesNotContain("bonspur")
        }
    }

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
        fun `la préparation construit l'index d'un lexique anglais, correction sûre activée ou non`() {
            for (noisy in listOf(NoisyConfig(enabled = false), NoisyConfig())) {
                val lexicon = LexiconFixtures.lexicon(listOf("hello" to 40_000L, "help" to 8_000L), "en")
                val predictor = Predictor(mapOf("en" to LexiconSet(lexicon)), KeyboardLayouts.AZERTY, PredictionConfig(noisy = noisy))
                assertThat(lexicon.isIndexed).isFalse()

                predictor.prepare()

                assertThat(lexicon.isIndexed).`as`("correction sûre activée : ${noisy.enabled}").isTrue()
            }
        }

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
