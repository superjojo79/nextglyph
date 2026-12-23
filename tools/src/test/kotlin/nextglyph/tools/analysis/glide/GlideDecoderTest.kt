package nextglyph.tools.analysis.glide

import nextglyph.engine.lexicon.LexiconSet
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.ln

class GlideDecoderTest {

    private companion object {
        const val S = 32.0 / 3
    }

    private fun decoder(set: LexiconSet, config: GlideConfig = GlideConfig(), nodeLimit: Int = 1_000) =
        GlideDecoder(set, GlideFixtures.layout, config, nodeLimit)

    private val english = GlideFixtures.set("en", "hello" to 100L, "help" to 50L, "hero" to 20L, "he" to 500L, "a" to 900L)

    private val french = GlideFixtures.set("fr", "l'" to 1_000L, "amie" to 100L, "tu" to 100L, "c'est" to 500L, "cet" to 100L, "lamie" to 1L)

    private fun GlideDecoder.keys(word: String) = decode(GlideFixtures.ideal(word)).map { it.key }

    /** Disposition réduite à trois touches utiles : a (0,0), b (2,0), c (2,2). */
    private val triangle = GlideLayout(
        ('a'..'z').associateWith { Point(100.0, 100.0) } + mapOf('a' to Point(0.0, 0.0), 'b' to Point(2.0, 0.0), 'c' to Point(2.0, 2.0)),
    )

    /** a et b alignées, c un peu à côté du trajet direct a-b. */
    private val bend = GlideLayout(
        ('a'..'z').associateWith { Point(100.0, 100.0) } + mapOf('a' to Point(0.0, 0.0), 'b' to Point(4.0, 0.0), 'c' to Point(2.0, 0.2)),
    )

    private val corner = listOf(Point(0.0, 0.0), Point(1.0, 1.0), Point(2.0, 0.0))

    private val close = Comparator<Double> { x, y -> if (x == y || abs(x - y) < 1e-9) 0 else x.compareTo(y) }

    @Nested
    inner class HappyPath {
        @Test
        fun `la récurrence des colonnes suit le calcul à la main`() {
            val trace = GlideDecoder(english, triangle, GlideConfig(keyWeight = 2.0, keyBonus = 0.0)).Trace(corner)

            val first = trace.first(0)
            val second = trace.extend(first, 0, 1)
            val third = trace.extend(second, 1, 2)

            assertThat(first).containsExactly(0.0, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)
            // Facteur 32/3 = s. Segment a-b : 0, 1, 0 (cumul 0, s, s) ; distances au voisinage de b : 2,5 ; 0,5 ; 0.
            assertThat(second.toList()).usingElementComparator(close).containsExactly(5.0, S + 1, S)
            // Segment b-c : 4, 1, 0 (cumul 4s, 5s, 5s) ; min(D − C) : 5-4s, 1-4s, -4s ; voisinage de c : 4,5 ; 2 ; 2,5.
            assertThat(third.toList()).usingElementComparator(close).containsExactly(14.0, S + 5, S + 5)
        }

        @Test
        fun `le mot tracé est proposé en premier avec son coût et son a priori`() {
            val best = decoder(english).decode(GlideFixtures.ideal("hello")).first()

            assertThat(best.key).isEqualTo("hello")
            assertThat(best.elision).isEmpty()
            assertThat(best.logUnigram).isCloseTo(ln(100.0 / 1_570), offset(0.01))
            assertThat(best.spatial).isLessThan(2.0)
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

            val found = decoder.decode(GlideFixtures.ideal("lamie")).associateBy { it.key }

            val elided = found.getValue("l'amie")
            assertThat(elided.elision).isEqualTo("l'")
            val weight = 0.5 * 1_000 / 100.0
            assertThat(decoder.elisions.single().second).isCloseTo(ln(minOf(1.0, weight)), offset(1e-9))
            assertThat(elided.logUnigram).isCloseTo(ln(100.0 / 1_801), offset(0.01))
            assertThat(elided.spatial).isCloseTo(found.getValue("lamie").spatial, offset(1e-9))
            assertThat(found.keys.first()).isEqualTo("l'amie")
        }

        @Test
        fun `le classement sans contexte suit le score des hypothèses`() {
            val decoder = decoder(english, GlideConfig(spatialScale = 0.6, priorWeight = 0.5))
            val candidates = decoder.decode(GlideFixtures.ideal("help"))

            val ranked = decoder.rank(candidates)

            assertThat(ranked.map { it.key }).containsExactlyElementsOf(candidates.map { it.key })
            val first = candidates.first()
            assertThat(ranked.first().score).isCloseTo(-0.6 * first.spatial + 0.5 * first.logUnigram, offset(1e-9))
        }

        @Test
        fun `le contexte reclasse les mots au tracé identique`() {
            val set = GlideFixtures.set("en", "as" to 100L, "ass" to 10L)
            val decoder = decoder(set)
            val candidates = decoder.decode(GlideFixtures.ideal("as"))
            val context = GlideContext(GlideFixtures.model("big ass", "big ass"))

            assertThat(decoder.rank(candidates).first().key).isEqualTo("as")
            assertThat(decoder.rank(candidates, "big", context).first().key).isEqualTo("ass")
            assertThat(decoder.rank(candidates, null, context).first().key).isEqualTo("as")
            assertThat(decoder.rank(candidates, "big", null).first().key).isEqualTo("as")
        }

        @Test
        fun `le bonus de touche favorise le mot le plus long quand les deux passent`() {
            val set = GlideFixtures.set("en", "ab" to 10L, "acb" to 10L)
            val trace = GlideGeometry.resample(listOf(Point(0.0, 0.0), Point(4.0, 0.0)), 32)
            val keys = { bonus: Double -> GlideDecoder(set, bend, GlideConfig(keyBonus = bonus)).decode(trace).map { it.key } }

            assertThat(keys(0.0)).containsExactly("ab", "acb")
            assertThat(keys(0.7)).containsExactly("acb", "ab")
        }

        @Test
        fun `le bonus est retiré une fois par touche atteinte après la première`() {
            val spatial = { bonus: Double -> decoder(english, GlideConfig(keyBonus = bonus)).decode(GlideFixtures.ideal("hello")).first().spatial }

            // h, e, l, o : trois passages, la lettre répétée ne compte pas.
            assertThat(spatial(0.0) - spatial(0.5)).isCloseTo(3 * 0.5, offset(1e-9))
        }

        @Test
        fun `le coût du trajet ne dépend pas du nombre de points`() {
            val cost = { n: Int ->
                val trace = GlideGeometry.resample(listOf(Point(0.0, 1.0), Point(2.0, 1.0)), n)
                GlideDecoder(english, triangle).Trace(trace).segment(0, 1).last()
            }

            for (n in listOf(5, 32, 64)) assertThat(cost(n)).isCloseTo(32.0, offset(1e-9))
        }

        @Test
        fun `une touche franchie entre deux points n'est pas manquée`() {
            val trace = listOf(Point(1.0, 0.0), Point(3.0, 0.0), Point(5.0, 0.0))

            val kd = GlideDecoder(english, bend).Trace(trace).key(2)

            // c (2 ; 0,2) : le demi-segment 1→2 du premier point passe dessous.
            assertThat(kd.toList()).usingElementComparator(close).containsExactly(0.04, 0.04, 4.04)
        }

        @Test
        fun `une clé atteinte par le lexique et par élision garde le meilleur a priori`() {
            val best = { listed: Long ->
                val set = GlideFixtures.set("fr", "l'" to 100L, "amie" to 100L, "l'amie" to listed)
                decoder(set).decode(GlideFixtures.ideal("lamie")).single { it.key == "l'amie" }
            }

            assertThat(best(10_000).elision).isEmpty()
            assertThat(best(10_000).logUnigram).isCloseTo(ln(10_000.0 / 10_200), offset(0.01))
            assertThat(best(1).elision).isEqualTo("l'")
        }

        @Test
        fun `le poids d'une élision rare est sa part des initiales admises`() {
            val set = GlideFixtures.set("fr", "l'" to 10L, "amie" to 100L, "tu" to 300L)

            assertThat(decoder(set).elisions.single().second).isCloseTo(ln(0.1), offset(0.01))
        }

        @Test
        fun `les lettres a et z sont tracées, une apostrophe en tête ne l'est pas`() {
            val set = GlideFixtures.set("en", "az" to 10L, "'as" to 10L)

            assertThat(decoder(set).keys("az").first()).isEqualTo("az")
            assertThat(decoder(set).keys("as").first()).isEqualTo("'as")
        }

        @Test
        fun `un préfixe qui n'est pas un mot n'est pas proposé`() {
            val set = GlideFixtures.set("en", "asd" to 10L)

            assertThat(decoder(set).keys("as")).containsExactly("asd")
        }

        @Test
        fun `chaque segment a ses propres sommes`() {
            val trace = GlideDecoder(english, triangle).Trace(corner)

            val direct = trace.segment(0, 1).toList()

            assertThat(trace.segment(2, 1).toList()).isNotEqualTo(direct)
            assertThat(trace.segment(0, 2).toList()).isNotEqualTo(direct)
            assertThat(trace.segment(0, 1).toList()).isEqualTo(direct)
        }

        @Test
        fun `un budget tout juste suffisant n'est pas épuisé`() {
            val set = GlideFixtures.set("en", "as" to 10L)
            val decoder = decoder(set, GlideConfig(budget = 2))

            assertThat(decoder.keys("as")).containsExactly("as")
            assertThat(decoder.exhausted).isFalse()
        }

        @Test
        fun `les rayons sont inclus`() {
            val set = GlideFixtures.set("en", "ab" to 10L)
            val trace = listOf(Point(-2.0, 0.0), Point(1.0, 0.0), Point(4.0, 0.0))

            assertThat(GlideDecoder(set, triangle).decode(trace).map { it.key }).containsExactly("ab")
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

        @Test
        fun `un mot qui commence par une apostrophe survit à l'élagage selon son a priori`() {
            val set = GlideFixtures.set("en", "'as" to 10L, "as" to 10L)

            assertThat(decoder(set, GlideConfig(margin = 0.5)).keys("as")).containsExactlyInAnyOrder("'as", "as")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse un tracé d'un seul point`() {
            assertThatThrownBy { decoder(english).decode(listOf(Point(0.0, 0.0))) }.hasMessageContaining("deux points")
        }

        @Test
        fun `refuse un cache sans nœud`() {
            assertThatThrownBy { decoder(english, nodeLimit = 0) }.hasMessageContaining("nœud")
        }

        @Test
        fun `un tracé loin de tout mot ne propose rien`() {
            assertThat(decoder(english).decode(List(4) { Point(50.0, 50.0) })).isEmpty()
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
        fun `une lettre répétée reprend la colonne sans coût`() {
            val set = GlideFixtures.set("en", "as" to 10L, "ass" to 10L)

            val found = decoder(set).decode(GlideFixtures.ideal("as"))

            assertThat(found.map { it.key }).containsExactlyInAnyOrder("as", "ass")
            assertThat(found[0].spatial).isEqualTo(found[1].spatial)
        }

        @Test
        fun `la première et la dernière lettre doivent être dans les rayons`() {
            val set = GlideFixtures.set("en", "as" to 10L)
            val trace = GlideFixtures.ideal("as")
            val shifted = { dx: Double, index: Int -> trace.mapIndexed { i, p -> if (i == index) Point(p.x + dx, p.y) else p } }

            assertThat(decoder(set).decode(shifted(-1.99, 0))).isNotEmpty()
            assertThat(decoder(set).decode(shifted(-2.01, 0))).isEmpty()
            assertThat(decoder(set).decode(shifted(1.99, 31))).isNotEmpty()
            assertThat(decoder(set).decode(shifted(2.01, 31))).isEmpty()
        }

        @Test
        fun `une élision tracée trop loin n'est pas ouverte`() {
            assertThat(decoder(french).keys("amie")).contains("amie").doesNotContain("l'amie")
        }

        @Test
        fun `une élision n'est ouverte que devant une initiale admise`() {
            val set = GlideFixtures.set("fr", "l'" to 100L, "tu" to 100L, "ami" to 100L)

            assertThat(decoder(set).keys("ltu")).doesNotContain("l'tu")
            assertThat(decoder(set).keys("lami")).contains("l'ami")
        }

        @Test
        fun `sans élision dans la langue ni dans le lexique aucune n'est ajoutée`() {
            assertThat(decoder(english).elisions).isEmpty()
            assertThat(decoder(GlideFixtures.set("fr", "ami" to 10L)).elisions).isEmpty()
            assertThat(decoder(GlideFixtures.set("fr", "tu" to 10L, "d'" to 1L)).elisions).isEmpty()
        }

        @Test
        fun `le faisceau, la marge, le budget et le reclassement bornent la recherche`() {
            val all = decoder(english).keys("help")

            assertThat(all.size).isGreaterThan(1)
            assertThat(decoder(english, GlideConfig(rescored = 1)).keys("help")).containsExactly("help")
            assertThat(decoder(english, GlideConfig(beam = 1)).keys("help").size).isLessThan(all.size)
            val near = GlideFixtures.set("en", "as" to 1_000L, "asd" to 1L)
            assertThat(decoder(near).keys("as")).containsExactly("as", "asd")
            assertThat(decoder(near, GlideConfig(margin = 0.001)).keys("as")).containsExactly("as")
        }

        @Test
        fun `le budget épuisé est signalé puis remis à zéro`() {
            val short = decoder(english, GlideConfig(budget = 1))

            assertThat(short.keys("help")).isEmpty()
            assertThat(short.exhausted).isTrue()

            val enough = decoder(english)
            enough.keys("help")
            assertThat(enough.exhausted).isFalse()
        }

        @Test
        fun `le cache du trie est vidé au delà de sa limite`() {
            val small = decoder(english, nodeLimit = 3)
            small.keys("hello")
            val filled = small.cachedNodes

            val again = small.keys("hello")

            assertThat(filled).isGreaterThan(3)
            assertThat(small.cachedNodes).isEqualTo(filled)
            assertThat(again.first()).isEqualTo("hello")
        }

        @Test
        fun `le cache du trie est gardé sous sa limite`() {
            val decoder = decoder(english)
            decoder.keys("hello")
            val filled = decoder.cachedNodes
            decoder.keys("hero")

            assertThat(decoder.cachedNodes).isGreaterThanOrEqualTo(filled)
        }
    }
}
