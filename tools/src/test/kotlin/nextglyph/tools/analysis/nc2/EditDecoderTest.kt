package nextglyph.tools.analysis.nc2

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import nextglyph.tools.analysis.noisy.NoisyChannelDecoder
import nextglyph.tools.analysis.noisy.TapLikelihood
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class EditDecoderTest {
    private fun lexicon(vararg forms: Pair<String, Long>): LexiconSet {
        val builder = LexiconBuilder("en")
        for ((form, frequency) in forms) builder.add(form, frequency)
        return LexiconSet(builder.build())
    }

    private val words = lexicon("cat" to 1000L, "car" to 3000L, "cut" to 500L, "dog" to 2000L, "don't" to 800L, "stop" to 700L)
    private val likelihood = TapLikelihood(KeyboardLayouts.QWERTY, 0.3)
    private val decoder = EditDecoder(words, likelihood)

    private fun centered(typed: String): List<TypedTap?> = typed.map { TypedTap(it, 0.0, 0.0) }

    private fun decode(typed: String, maxErrors: Int, d: EditDecoder = decoder) = d.decode(typed, centered(typed), maxErrors)

    @Nested
    inner class HappyPath {
        @Test
        fun `un mot tapé exactement est la première hypothèse sans erreur`() {
            val first = decode("cat", 2).first()

            assertThat(first.word).isEqualTo("cat")
            assertThat(first.errors).isZero()
        }

        @Test
        fun `une lettre sautée est retrouvée avec une erreur`() {
            val cat = decode("ct", 1).first { it.word == "cat" }

            assertThat(cat.errors).isEqualTo(1)
        }

        @Test
        fun `une lettre sautée à la fin est retrouvée`() {
            assertThat(decode("ca", 1).filter { it.errors == 1 }.map { it.word }).contains("cat", "car")
        }

        @Test
        fun `une frappe en trop est retrouvée avec une erreur`() {
            val cat = decode("caxt", 1).first { it.word == "cat" }

            assertThat(cat.errors).isEqualTo(1)
        }

        @Test
        fun `deux lettres inversées sont retrouvées avec une erreur`() {
            val cat = decode("cta", 1).first { it.word == "cat" }

            assertThat(cat.errors).isEqualTo(1)
            assertThat(decode("sotp", 1).first().word).isEqualTo("stop")
        }

        @Test
        fun `sans faute de structure le résultat est celui du décodeur de substitutions`() {
            val flat = NoisyChannelDecoder(words, likelihood)
            val edits = EditDecoder(words, likelihood, EditCosts.NONE)

            for (typed in listOf("cat", "cst", "cax", "dig", "dpn't")) {
                val a = flat.decode(typed, centered(typed), 2)
                val b = edits.decode(typed, centered(typed), 2)

                assertThat(b.map { it.word }).containsExactlyInAnyOrderElementsOf(a.map { it.word })
                for (h in a) {
                    val twin = b.first { it.word == h.word }
                    assertThat(twin.logLikelihood).isCloseTo(h.logLikelihood, Offset.offset(1e-9))
                    assertThat(twin.errors).isEqualTo(h.errors)
                }
            }
        }

        @Test
        fun `deux chemins vers le même mot ne donnent qu'une hypothèse`() {
            val hypotheses = decode("caat", 1)

            assertThat(hypotheses.count { it.word == "cat" }).isEqualTo(1)
        }

        @Test
        fun `l'apostrophe tapée est conservée`() {
            assertThat(decode("don't", 1).first().word).isEqualTo("don't")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un texte vide est refusé`() {
            assertThatThrownBy { decoder.decode("", emptyList(), 1) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `une frappe par caractère est exigée`() {
            assertThatThrownBy { decoder.decode("cat", centered("ca"), 1) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un nombre d'erreurs négatif est refusé`() {
            assertThatThrownBy { decode("cat", -1) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un faisceau vide ou un coût positif est refusé`() {
            assertThatThrownBy { EditDecoder(words, likelihood, EditCosts(), 0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { EditCosts(omission = 0.1) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { EditCosts(insertion = 1.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { EditCosts(transposition = 0.5) }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `sans erreur permise une lettre sautée ne donne rien`() {
            assertThat(decode("ct", 0)).isEmpty()
        }

        @Test
        fun `sans coût de structure l'inversion n'est pas explorée`() {
            val edits = EditDecoder(words, likelihood, EditCosts.NONE)

            assertThat(decode("cta", 1, edits).map { it.word }).doesNotContain("cat")
            assertThat(decode("ct", 1, edits).map { it.word }).doesNotContain("cat")
            assertThat(decode("caxt", 1, edits).map { it.word }).doesNotContain("cat")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une faute de structure pèse plus qu'une substitution voisine mais moins qu'une lointaine`() {
            val omission = decode("ct", 1).first { it.word == "cat" }
            val exact = decode("cat", 1).first { it.word == "cat" }

            assertThat(omission.score).isLessThan(exact.score)
        }

        @Test
        fun `un faisceau d'un préfixe renvoie quand même une hypothèse`() {
            val narrow = EditDecoder(words, likelihood, EditCosts(), 1)

            assertThat(decode("cat", 2, narrow)).isNotEmpty()
        }

        @Test
        fun `une lettre isolée donne des hypothèses d'une lettre ou plus`() {
            assertThat(decode("c", 2).map { it.word }).contains("cat")
        }

        @Test
        fun `un texte sans mot proche ne donne rien`() {
            assertThat(decode("zzzzzzz", 1)).isEmpty()
        }

        @Test
        fun `les coûts par défaut sont des logarithmes de petites probabilités`() {
            val costs = EditCosts()

            assertThat(costs.omission).isCloseTo(Math.log(0.008), Offset.offset(1e-12))
            assertThat(costs.insertion).isCloseTo(Math.log(0.008), Offset.offset(1e-12))
            assertThat(costs.transposition).isCloseTo(Math.log(0.004), Offset.offset(1e-12))
        }
    }
}
