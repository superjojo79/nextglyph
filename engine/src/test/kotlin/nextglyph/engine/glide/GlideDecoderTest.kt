package nextglyph.engine.glide

import nextglyph.engine.lexicon.LexiconSet
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.ln

class GlideDecoderTest {

    private val english = GlideFixtures.set("en", "hello" to 100L, "help" to 50L, "hero" to 20L, "he" to 500L, "a" to 900L)

    private val french = GlideFixtures.set("fr", "l'" to 1_000L, "amie" to 100L, "tu" to 100L, "c'est" to 500L, "cet" to 100L, "lamie" to 1L)

    private fun decoder(set: LexiconSet, config: GlideDecoding = GlideDecoding(), nodeLimit: Int = 1_000) =
        GlideDecoder(set, config, nodeLimit)

    private fun GlideDecoder.read(trace: List<Point>) = decode(trace, GlideFixtures.columns(trace), GlideFixtures.layout)

    private fun GlideDecoder.keys(word: String) = read(GlideFixtures.ideal(word)).map { it.key }

    @Nested
    inner class HappyPath {
        @Test
        fun `le mot tracé est proposé en premier avec son coût et son a priori`() {
            val best = decoder(english).read(GlideFixtures.ideal("hello")).first()

            assertThat(best.key).isEqualTo("hello")
            assertThat(best.elision).isEmpty()
            assertThat(best.logUnigram).isCloseTo(ln(100.0 / 1_570), offset(0.01))
            val columns = GlideFixtures.columns(GlideFixtures.ideal("hello"))
            val letters = GlideLayout.keysOf("hello")
            var column = columns.first(letters[0])
            for (i in 1 until letters.size) column = columns.extend(column, letters[i - 1], letters[i])
            assertThat(best.spatial).isEqualTo(columns.cost(column))
        }

        @Test
        fun `l'apostrophe et le trait d'union ne se tracent pas`() {
            val set = GlideFixtures.set("fr", "c'est" to 10L, "est-ce" to 10L)

            assertThat(decoder(set).keys("cest").first()).isEqualTo("c'est")
            assertThat(decoder(set).keys("estce").first()).isEqualTo("est-ce")
        }

        @Test
        fun `une élision suivie d'un mot est proposée avec le poids de la validation`() {
            val decoder = decoder(french)

            val found = decoder.read(GlideFixtures.ideal("lamie")).associateBy { it.key }

            val elided = found.getValue("l'amie")
            assertThat(elided.elision).isEqualTo("l'")
            assertThat(decoder.elisions.single().second).isCloseTo(ln(minOf(1.0, 0.5 * 1_000 / 100.0)), offset(1e-9))
            assertThat(elided.logUnigram).isCloseTo(ln(100.0 / 1_801), offset(0.01))
            assertThat(elided.spatial).isEqualTo(found.getValue("lamie").spatial)
            assertThat(found.keys.first()).isEqualTo("l'amie")
        }

        @Test
        fun `le poids d'une élision rare est sa part des initiales admises`() {
            val set = GlideFixtures.set("fr", "l'" to 10L, "amie" to 100L, "tu" to 300L)

            assertThat(decoder(set).elisions.single().second).isCloseTo(ln(0.1), offset(0.01))
        }

        @Test
        fun `le classement sans contexte suit le score des hypothèses`() {
            val decoder = decoder(english, GlideDecoding(spatialScale = 0.6, priorWeight = 0.5))
            val candidates = decoder.read(GlideFixtures.ideal("help"))

            val ranked = decoder.rank(candidates)

            assertThat(ranked.map { it.key }).containsExactlyElementsOf(candidates.map { it.key })
            val first = candidates.first()
            assertThat(ranked.first().score).isCloseTo(-0.6 * first.spatial + 0.5 * first.logUnigram, offset(1e-9))
        }

        @Test
        fun `le contexte reclasse les mots au tracé identique`() {
            val decoder = decoder(GlideFixtures.set("en", "as" to 100L, "ass" to 10L))
            val candidates = decoder.read(GlideFixtures.ideal("as"))
            val context = GlideContext(GlideFixtures.model("big ass"))

            assertThat(decoder.rank(candidates).first().key).isEqualTo("as")
            assertThat(decoder.rank(candidates, "big", context).first().key).isEqualTo("ass")
            assertThat(decoder.rank(candidates, null, context).first().key).isEqualTo("as")
            assertThat(decoder.rank(candidates, "big", null).first().key).isEqualTo("as")
        }

        @Test
        fun `une clé atteinte par le lexique et par élision garde le meilleur a priori`() {
            val best = { listed: Long ->
                val set = GlideFixtures.set("fr", "l'" to 100L, "amie" to 100L, "l'amie" to listed)
                decoder(set).read(GlideFixtures.ideal("lamie")).single { it.key == "l'amie" }
            }

            assertThat(best(10_000).elision).isEmpty()
            assertThat(best(1).elision).isEqualTo("l'")
        }

        @Test
        fun `les lettres a et z sont tracées, une apostrophe en tête ne l'est pas`() {
            val set = GlideFixtures.set("en", "az" to 10L, "'as" to 10L)

            assertThat(decoder(set).keys("az").first()).isEqualTo("az")
            assertThat(decoder(set).keys("as").first()).isEqualTo("'as")
        }

        @Test
        fun `un préfixe qui n'est pas un mot n'est pas proposé`() {
            assertThat(decoder(GlideFixtures.set("en", "asd" to 10L)).keys("as")).containsExactly("asd")
        }

        @Test
        fun `un mot qui commence par une apostrophe survit à l'élagage selon son a priori`() {
            val set = GlideFixtures.set("en", "'as" to 10L, "as" to 10L)

            assertThat(decoder(set, GlideDecoding(margin = 0.5)).keys("as")).containsExactlyInAnyOrder("'as", "as")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse un tracé d'un seul point`() {
            assertThatThrownBy { decoder(english).read(listOf(Point(0.0, 0.0))) }.hasMessageContaining("deux points")
        }

        @Test
        fun `refuse un cache sans nœud`() {
            assertThatThrownBy { decoder(english, nodeLimit = 0) }.hasMessageContaining("nœud")
        }

        @Test
        fun `un tracé loin de tout mot ne propose rien`() {
            assertThat(decoder(english).read(List(4) { Point(50.0, 50.0) })).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un mot d'une seule touche n'est jamais proposé`() {
            val set = GlideFixtures.set("en", "a" to 100L, "aaa" to 100L, "as" to 1L)

            assertThat(decoder(set).keys("as")).containsExactly("as")
        }

        @Test
        fun `une lettre répétée reprend la colonne sans coût et l'égalité suit la clé`() {
            val found = decoder(GlideFixtures.set("en", "ass" to 10L, "as" to 10L)).read(GlideFixtures.ideal("as"))

            assertThat(found.map { it.key }).containsExactly("as", "ass")
            assertThat(found[0].spatial).isEqualTo(found[1].spatial)
        }

        @Test
        fun `la première et la dernière lettre doivent être dans les rayons, bords inclus`() {
            val config = GlideDecoding(startRadius = 2.0, endRadius = 2.0, margin = 1e6)
            val set = GlideFixtures.set("en", "as" to 10L)
            val a = GlideFixtures.centres.getValue('a')
            val s = GlideFixtures.centres.getValue('s')
            val between = { from: Double, to: Double ->
                listOf(Point(a.x - from, a.y), Point(a.x, a.y), Point(s.x, s.y), Point(s.x + to, s.y))
            }

            assertThat(decoder(set, config).read(between(2.0, 2.0))).isNotEmpty()
            assertThat(decoder(set, config).read(between(2.01, 0.0))).isEmpty()
            assertThat(decoder(set, config).read(between(0.0, 2.01))).isEmpty()
        }

        @Test
        fun `une élision n'est ouverte que devant une initiale admise et près du départ`() {
            val set = GlideFixtures.set("fr", "l'" to 100L, "tu" to 100L, "ami" to 100L)

            assertThat(decoder(set).keys("ltu")).doesNotContain("l'tu")
            assertThat(decoder(set).keys("lami")).contains("l'ami")
            assertThat(decoder(french).keys("amie")).contains("amie").doesNotContain("l'amie")
        }

        @Test
        fun `sans élision dans la langue ni dans le lexique aucune n'est ajoutée`() {
            assertThat(decoder(english).elisions).isEmpty()
            assertThat(decoder(GlideFixtures.set("fr", "ami" to 10L)).elisions).isEmpty()
            assertThat(decoder(GlideFixtures.set("fr", "tu" to 10L, "d'" to 1L)).elisions).isEmpty()
        }

        @Test
        fun `le faisceau, la marge et le reclassement bornent la recherche`() {
            val all = decoder(english).keys("help")

            assertThat(all.size).isGreaterThan(1)
            assertThat(decoder(english, GlideDecoding(rescored = 1)).keys("help")).containsExactly("help")
            assertThat(decoder(english, GlideDecoding(beam = 1)).keys("help").size).isLessThan(all.size)
            val near = GlideFixtures.set("en", "as" to 1_000L, "asd" to 1L)
            assertThat(decoder(near, GlideDecoding(margin = 1e3)).keys("as")).containsExactly("as", "asd")
            assertThat(decoder(near, GlideDecoding(margin = 0.001)).keys("as")).containsExactly("as")
        }

        @Test
        fun `le budget épuisé est signalé, juste suffisant il ne l'est pas`() {
            val short = decoder(english, GlideDecoding(budget = 1))

            assertThat(short.keys("help")).isEmpty()
            assertThat(short.exhausted).isTrue()

            val exact = decoder(GlideFixtures.set("en", "as" to 10L), GlideDecoding(budget = 2))
            assertThat(exact.keys("as")).containsExactly("as")
            assertThat(exact.exhausted).isFalse()
        }

        @Test
        fun `le cache du trie est vidé au delà de sa limite, ou à la demande`() {
            val small = decoder(english, nodeLimit = 3)
            small.keys("hello")
            val filled = small.cachedNodes

            val again = small.keys("hello")

            assertThat(filled).isGreaterThan(3)
            assertThat(small.cachedNodes).isEqualTo(filled)
            assertThat(again.first()).isEqualTo("hello")
            small.forget()
            assertThat(small.cachedNodes).isEqualTo(1)
        }

        @Test
        fun `un cache juste à sa limite n'est pas vidé`() {
            val probe = decoder(english)
            probe.keys("hello")
            val decoder = decoder(english, nodeLimit = probe.cachedNodes)
            decoder.keys("hello")

            decoder.keys("a")

            assertThat(decoder.cachedNodes).isGreaterThanOrEqualTo(probe.cachedNodes)
        }
    }
}
