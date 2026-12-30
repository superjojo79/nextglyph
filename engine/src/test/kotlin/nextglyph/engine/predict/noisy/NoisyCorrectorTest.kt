package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.ngram.NgramFormat
import nextglyph.engine.ngram.NgramFormatException
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.TypedTap
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.ln

/** Correction automatique sûre : mélange des langues, contexte, hypothèse « voulu tel quel » (issue #104, §10.4). */
class NoisyCorrectorTest {

    private val french = LexiconSet(
        LexiconFixtures.lexicon(
            listOf("bonjour" to 2000L, "bon" to 1000L, "jour" to 800L, "tel" to 500L, "trl" to 500L, "un" to 3000L, "le" to 3000L, "chat" to 300L),
            "fr",
        ),
    )
    private val english = LexiconSet(LexiconFixtures.lexicon(listOf("hello" to 2000L, "the" to 5000L, "cat" to 300L), "en"))
    private val none = TapSpatialModel.NONE

    private fun corrector(config: NoisyConfig = NoisyConfig(), sets: List<LexiconSet> = listOf(french)) = NoisyCorrector(sets, KeyboardLayouts.AZERTY, config)

    private fun taps(typed: String, shifted: Map<Int, Double> = emptyMap()): List<TypedTap?> =
        typed.mapIndexed { i, c -> if (c in 'a'..'z') TypedTap(c, shifted[i] ?: 0.0, 0.0) else null }

    private fun set(language: String, vararg words: Pair<String, Long>) = LexiconSet(LexiconFixtures.lexicon(words.toList(), language))

    @Nested
    inner class HappyPath {
        @Test
        fun `l'a priori mêle le bigramme et la fréquence du mot`() {
            val c = corrector()
            val tap = taps("bonjpur", mapOf(4 to -0.45))
            val alone = c.judge("bonjpur", tap, none, null, doubleArrayOf(1.0))!!.ranked.first { it.word == "bonjour" }
            val model = NgramFixtures.model(listOf("le bonjour" to 30, "le chat" to 20))
            c.models = listOf(model)

            val after = c.judge("bonjpur", tap, none, "le", doubleArrayOf(1.0))!!.ranked.first { it.word == "bonjour" }

            val follower = model.next(listOf("le"), 3000).single { it.text == "bonjour" }.probability
            assertThat(c.models).containsExactly(model)
            assertThat(after.logPrior).isCloseTo(ln(0.7 * follower + 0.3 * exp(alone.logPrior)), within(1e-9))
        }

        @Test
        fun `deux graphies d'un suivant qui donnent la même clé en britannique s'additionnent`() {
            val c = corrector(sets = listOf(set("en", "colour" to 2000L, "the" to 5000L, "cat" to 300L)))
            val tap = taps("colpur", mapOf(3 to -0.45))
            val alone = c.judge("colpur", tap, none, null, doubleArrayOf(1.0))!!.ranked.single { it.word == "colour" }
            val model = NgramFixtures.model(listOf("the Color" to 30, "the colour" to 20))
                .withSpelling(SpellingVariants.parse(sequenceOf("color\tcolour")))
            c.models = listOf(model)

            val after = c.judge("colpur", tap, none, "the", doubleArrayOf(1.0))!!.ranked.single { it.word == "colour" }

            val followers = model.next(listOf("the"), 3000)
            assertThat(followers.map { it.text }).containsExactlyInAnyOrder("Colour", "colour")
            assertThat(after.logPrior).isCloseTo(ln(0.7 * followers.sumOf { it.probability } + 0.3 * exp(alone.logPrior)), within(1e-9))
        }

        @Test
        fun `un mot des deux langues cumule leurs a priori selon leur poids`() {
            val c = corrector(sets = listOf(set("fr", "nation" to 100L, "le" to 100L), set("en", "nation" to 100L, "the" to 300L)))

            for (weights in listOf(doubleArrayOf(0.5, 0.5), doubleArrayOf(2.0, 2.0))) {
                val nation = c.judge("natiob", taps("natiob"), none, null, weights)!!.ranked.single { it.word == "nation" }

                assertThat(nation.logPrior).isCloseTo(ln(0.5 * 0.5 + 0.5 * 0.25), within(1e-6))
            }
        }

        @Test
        fun `au-delà des mots soumis au juge, la masse des autres reste comptée`() {
            val many = ('a'..'z').map { "b$it" to 100L }.toTypedArray()
            val verdict = corrector(sets = listOf(set("fr", *many))).judge("bq", taps("bq"), none, null, doubleArrayOf(1.0))!!

            val again = verdict.withContext(emptyMap(), 0.5)

            assertThat(verdict.ranked).hasSize(NoisyCorrector.JUDGED)
            assertThat(verdict.ranked.sumOf { it.posterior }).isLessThan(0.999)
            again.ranked.zip(verdict.ranked).forEach { (a, b) -> assertThat(a.posterior).isCloseTo(b.posterior, within(1e-9)) }
        }

        @Test
        fun `l'échelle déjà mesurée est reprise d'un correcteur des mêmes lexiques`() {
            val source = corrector(sets = listOf(english)).also { it.prepare() }
            val own = corrector().natsPerLetter(0)

            val prepared = corrector().also { it.prepare(source) }

            assertThat(source.natsPerLetter(0)).isNotEqualTo(own)
            assertThat(prepared.natsPerLetter(0)).isEqualTo(source.natsPerLetter(0))
        }
        @Test
        fun `une faute nette est corrigée avec une forte probabilité`() {
            val verdict = corrector().judge("bonjpur", taps("bonjpur", mapOf(4 to -0.45)), none, null, doubleArrayOf(1.0))!!

            assertThat(verdict.word).isEqualTo("bonjour")
            assertThat(verdict.posterior).isGreaterThan(0.95)
        }

        @Test
        fun `une frappe nette loin de tout mot laisse le texte tel quel probable`() {
            val verdict = corrector().judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))!!

            assertThat(verdict.posterior).isLessThan(0.95)
        }

        @Test
        fun `le mot précédent départage deux mots aussi proches de la frappe`() {
            val c = corrector()
            c.models = listOf(NgramFixtures.model(listOf("un tel" to 20, "le trl" to 20, "un bon" to 1)))
            // Frappe à cheval sur `e` et `r` : `tel` et `trl` sont aussi vraisemblables, l'a priori seul décide.
            val tap = taps("tel", mapOf(1 to 0.5))

            assertThat(c.judge("tel", tap, none, "un", doubleArrayOf(1.0))?.word).isEqualTo("tel")
            assertThat(c.judge("tel", tap, none, "le", doubleArrayOf(1.0))?.word).isEqualTo("trl")
        }

        @Test
        fun `les langues actives sont mélangées par leur poids`() {
            val c = corrector(sets = listOf(french, english))

            assertThat(c.judge("helko", taps("helko", mapOf(3 to 0.45)), none, null, doubleArrayOf(0.5, 0.5))?.word).isEqualTo("hello")
            assertThat(c.judge("helko", taps("helko", mapOf(3 to 0.45)), none, null, doubleArrayOf(1.0, 0.0))).isNull()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une échelle absente, d'un autre nombre de langues ou d'un décodeur désactivé n'est pas reprise`() {
            val own = corrector().natsPerLetter(0)
            val unprepared = corrector(sets = listOf(english))
            val bilingual = corrector(sets = listOf(english, french)).also { it.prepare() }
            val source = corrector(sets = listOf(english)).also { it.prepare() }

            assertThat(corrector().also { it.prepare(unprepared) }.natsPerLetter(0)).isEqualTo(own)
            assertThat(corrector().also { it.prepare(bilingual) }.natsPerLetter(0)).isEqualTo(own)
            assertThat(corrector(NoisyConfig(enabled = false)).also { it.prepare(source) }.natsPerLetter(0)).isEqualTo(own)
        }

        @Test
        fun `un modèle de bigrammes corrompu à la lecture laisse les unigrammes`() {
            val sentences = listOf("un tel" to 20)
            val bytes = NgramFixtures.bytes(sentences)
            val sound = NgramFixtures.model(sentences)
            // En-tête, offsets des mots, mots, offsets des bigrammes : le premier enregistrement de suivant est après.
            val tag = sound.languageTag.length
            val words = NgramFormat.FIXED_HEADER_SIZE + tag + 4 * (sound.vocabularySize + 1)
            val records = words + ByteBuffer.wrap(bytes).getInt(7 + tag + 4) + 4 * (sound.vocabularySize + 2)
            // L'identifiant du suivant de « un » est remplacé par un identifiant hors du vocabulaire.
            val corrupted = (records until bytes.size - 1).firstNotNullOf { at ->
                val copy = bytes.copyOf().also { it.fill(0xFF.toByte(), at, at + 2) }
                val model = runCatching { NgramModel.load(ByteBuffer.wrap(copy)) }.getOrNull()
                model?.takeIf { runCatching { it.next(listOf("un"), 3000) }.exceptionOrNull() is NgramFormatException }
            }
            val c = corrector()
            val tap = taps("tel", mapOf(1 to 0.5))
            val alone = c.judge("tel", tap, none, null, doubleArrayOf(1.0))!!
            c.models = listOf(corrupted)

            assertThat(c.judge("tel", tap, none, "un", doubleArrayOf(1.0))!!.posterior).isEqualTo(alone.posterior)
        }

        @Test
        fun `un mot d'une langue sans poids n'est pas proposé`() {
            val c = corrector(sets = listOf(french, english))

            val verdict = c.judge("cst", taps("cst"), none, null, doubleArrayOf(1.0, 0.0))

            assertThat(verdict?.ranked.orEmpty().map { it.word }).doesNotContain("cat")
            assertThat(c.judge("cst", taps("cst"), none, null, doubleArrayOf(0.5, 0.5))!!.ranked.map { it.word }).contains("cat")
        }

        @Test
        fun `un mot de probabilité nulle après le mot précédent est écarté`() {
            val c = corrector(NoisyConfig(contextWeight = 1.0))
            c.models = listOf(NgramFixtures.model(listOf("un tel" to 20)))

            val verdict = c.judge("tel", taps("tel", mapOf(1 to 0.5)), none, "un", doubleArrayOf(1.0))!!

            assertThat(verdict.ranked.map { it.word }).containsExactly("tel")
        }
        @Test
        fun `désactivé, le décodeur ne se prononce pas`() {
            assertThat(corrector(NoisyConfig(enabled = false)).judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isNull()
        }

        @Test
        fun `des frappes qui ne s'alignent pas sur le texte sont ignorées`() {
            assertThat(corrector().judge("bonjpur", taps("bonj"), none, null, doubleArrayOf(1.0))).isNull()
        }

        @Test
        fun `sans langue active, aucun avis`() {
            assertThat(corrector().judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(0.0))).isNull()
        }

        @Test
        fun `au-delà du budget, aucun avis`() {
            assertThat(corrector(NoisyConfig(nodeBudget = 3)).judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isNull()
        }

        @Test
        fun `un mot précédent inconnu du modèle revient aux unigrammes`() {
            val c = corrector()
            val tap = taps("tel", mapOf(1 to 0.5))
            val alone = c.judge("tel", tap, none, null, doubleArrayOf(1.0))!!
            c.models = listOf(NgramFixtures.model(listOf("un tel" to 20)))

            val unknown = c.judge("tel", tap, none, "zorglub", doubleArrayOf(1.0))!!

            assertThat(unknown.posterior).isEqualTo(alone.posterior)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un texte plus court que le minimum n'est pas jugé`() {
            assertThat(corrector(NoisyConfig(minLength = 3)).judge("bo", taps("bo"), none, null, doubleArrayOf(1.0))).isNull()
            assertThat(corrector(NoisyConfig(minLength = 3)).judge("bom", taps("bom"), none, null, doubleArrayOf(1.0))).isNotNull()
        }

        @Test
        fun `un texte plus long que le maximum n'est pas jugé`() {
            assertThat(corrector(NoisyConfig(maxLength = 6)).judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isNull()
            assertThat(corrector(NoisyConfig(maxLength = 7)).judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isNotNull()
        }

        @Test
        fun `le même texte n'est jugé qu'une fois`() {
            val c = corrector()
            val first = c.judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))

            assertThat(c.judge("bonjpur", taps("bonjpur"), none, null, doubleArrayOf(1.0))).isSameAs(first)
            assertThat(c.judge("bonjpur", taps("bonjpur"), none, "un", doubleArrayOf(1.0))).isNotSameAs(first)
        }

        @Test
        fun `l'échelle des mots hors lexique est l'information moyenne par lettre`() {
            val nats = corrector(NoisyConfig(calibrationWords = 1)).natsPerLetter(0)

            // Mot le plus fréquent : `un` ou `le` (3000 sur 11100), lu lettre à lettre puis fin de mot.
            assertThat(nats).isPositive().isLessThan(ln(26.0))
        }

        @Test
        fun `un lexique vide prend l'échelle des lettres équiprobables`() {
            assertThat(corrector(sets = listOf(set("fr"))).natsPerLetter(0)).isEqualTo(ln(26.0))
        }

        @Test
        fun `rien de tapé n'est retenu après l'oubli`() {
            val c = corrector()
            c.judge("bonjpur", taps("bonjpur"), none, "le", doubleArrayOf(1.0))
            assertThat(c.isForgotten).isFalse()

            c.models = listOf(NgramFixtures.model(listOf("le bonjour" to 3)))
            // Le dernier avis est oublié, pas encore les préfixes du décodeur.
            assertThat(c.isForgotten).isFalse()
            c.forget()

            assertThat(c.isForgotten).isTrue()
        }

        @Test
        fun `changer de modèle oublie les suivants lus`() {
            val c = corrector()
            val tap = taps("tel", mapOf(1 to 0.5))
            c.models = listOf(NgramFixtures.model(listOf("un tel" to 20)))
            assertThat(c.judge("tel", tap, none, "un", doubleArrayOf(1.0))?.word).isEqualTo("tel")

            c.models = listOf(NgramFixtures.model(listOf("un trl" to 20)))

            assertThat(c.judge("tel", tap, none, "un", doubleArrayOf(0.999))?.word).isEqualTo("trl")
        }
    }
}
