package nextglyph.tools.analysis.glide

import nextglyph.tools.wordlists.Language
import nextglyph.engine.glide.GlideLayout
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class GlidePreparationTest {

    private val lexicons = GlideFixtures.set("fr", "été" to 10L, "amie" to 10L, "l'" to 10L, "tu" to 3L, "a" to 100L)
    private val preparation = GlidePreparation(lexicons, GlideFixtures.layout, GlideConfig(points = 32))

    private fun record(word: String, traced: String = "ete", sentence: String = word, index: Int = 0, dual: Int = 0) =
        GlideReader.parse(GlideFixtures.line(word, traced, sentence = sentence, index = index, dual = dual), 1, GlideConfig())

    private fun previous(sentence: String, index: Int) = preparation.previous(record("x", sentence = sentence, index = index), Language.FR)

    @Nested
    inner class HappyPath {
        @Test
        fun `une saisie garde la clé attendue, le mot précédent et un tracé rééchantillonné`() {
            val group = GlideGroup("g", Language.FR)

            preparation.add(group, record("Été,", sentence = "Une amie Été,", index = 2))

            val sample = group.samples.single()
            assertThat(sample.target).isEqualTo("ete")
            assertThat(sample.previous).isEqualTo("amie")
            assertThat(sample.session).isEqualTo("s1")
            assertThat(sample.length).isEqualTo(3)
            assertThat(sample.trace).hasSize(32)
            assertThat(sample.plausible).isTrue()
        }

        @Test
        fun `un tracé d'un autre mot n'est pas plausible`() {
            val group = GlideGroup("g", Language.FR)

            preparation.add(group, record("amie", traced = "plop"))

            assertThat(group.samples.single().plausible).isFalse()
        }

        @Test
        fun `le mot précédent est le dernier après une élision`() {
            assertThat(previous("de l’amie x", 2)).isEqualTo("amie")
        }

        @Test
        fun `une élision suivie d'un mot connu est connue`() {
            assertThat(preparation.known("l'amie")).isTrue()
            assertThat(preparation.known("amie")).isTrue()
        }

        @Test
        fun `un mot de deux touches est retenu et les exclusions s'additionnent`() {
            val set = GlideFixtures.set("fr", "as" to 1L)
            val preparation = GlidePreparation(set, GlideFixtures.layout, GlideConfig())
            val group = GlideGroup("g", Language.FR)

            for (word in listOf("as", "a", "a", "a")) preparation.add(group, record(word, traced = "as"))

            assertThat(group.samples.map { it.target }).containsExactly("as")
            assertThat(group.excluded).containsEntry(Exclusion.SINGLE_KEY, 3)
            assertThat(preparation.targetKey("a")).isEqualTo("a")
            assertThat(preparation.targetKey("z")).isEqualTo("z")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `chaque motif d'exclusion est compté`() {
            val group = GlideGroup("g", Language.FR)

            preparation.add(group, record("été", dual = 1))
            preparation.add(group, record("1984"))
            preparation.add(group, record("a"))
            preparation.add(group, record("zorglub"))
            preparation.add(group, record("été"))

            assertThat(group.excluded).containsExactlyEntriesOf(Exclusion.entries.associateWith { 1 })
            assertThat(group.total).isEqualTo(5)
            assertThat(group.outOfLexiconRate).isEqualTo(0.5)
        }

        @Test
        fun `une élision devant une consonne ou un mot inconnu n'est pas connue`() {
            assertThat(preparation.known("l'tu")).isFalse()
            assertThat(preparation.known("l'ane")).isFalse()
            assertThat(preparation.known("x'amie")).isFalse()
            assertThat(preparation.known("zz")).isFalse()
        }

        @Test
        fun `une disposition incomplète est refusée avant toute préparation`() {
            assertThatThrownBy { GlidePreparation(lexicons, GlideLayout(emptyMap()), GlideConfig()) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `pas de mot précédent en tête, après une fin de phrase ou après un nombre`() {
            assertThat(previous("amie x", 0)).isNull()
            assertThat(previous("fin. x", 1)).isNull()
            assertThat(previous("« fin ! » x", 3)).isNull()
            assertThat(previous("1984 x", 1)).isNull()
            assertThat(previous("x", 5)).isNull()
            assertThat(previous("  amie  x", 1)).isEqualTo("amie")
        }

        @Test
        fun `un groupe vide n'a pas de taux hors lexique`() {
            assertThat(GlideGroup("g", Language.EN).outOfLexiconRate).isZero()
            assertThat(GlideGroup("g", Language.EN).total).isZero()
        }

        @Test
        fun `la ponctuation seule n'est pas une cible`() {
            assertThat(preparation.targetKey("...")).isNull()
            assertThat(preparation.targetKey("\"Amie!\"")).isEqualTo("amie")
        }
    }
}
