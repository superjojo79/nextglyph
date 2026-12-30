package nextglyph.engine.lexicon

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class AcceptedSpellingsTest {

    private val table = AcceptedSpellings.parse(sequenceOf("Realize\tRealise", "", "organize\torganise"))
    private val common = listOf("the" to 10L)
    private val set = LexiconSet(listOf(LexiconFixtures.lexicon(listOf("organise" to 10L), "en")), accepted = table)

    @Nested
    inner class HappyPath {
        @Test
        fun `une graphie admise renvoie à sa forme proposée, sans casse`() {
            assertThat(table.preferredOf("realize")).isEqualTo("realise")
            assertThat(table.isPreferred("organise")).isTrue()
            assertThat(table.respell("organizr")).isEqualTo("organisr")
        }

        @Test
        fun `l'ajout d'un lexique personnel garde les graphies admises`() {
            val merged = set + LexiconFixtures.lexicon(listOf("nextglyph" to 1L), "en")

            assertThat(merged.containsKey("organize")).isTrue()
            assertThat(merged.accepts("organize")).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @ParameterizedTest
        @ValueSource(strings = ["realize", "\trealise"])
        fun `une ligne incomplète est refusée`(line: String) {
            assertThatThrownBy { AcceptedSpellings.parse(sequenceOf(line)) }
                .isInstanceOf(SpellingVariantsException::class.java)
                .hasMessageContaining("ligne 1")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans table, rien n'est admis ni récrit`() {
            assertThat(AcceptedSpellings.NONE.preferredOf("organize")).isNull()
            assertThat(AcceptedSpellings.NONE.respell("organize")).isNull()
        }

        @Test
        fun `une graphie sans forme proposée est admise`() {
            val table = AcceptedSpellings.parse(sequenceOf("advisor\t", "judgment\tjudgement"))
            val set = LexiconSet(listOf(LexiconFixtures.lexicon(common, "en")), accepted = table)

            assertThat(set.containsKey("advisor")).isTrue()
            assertThat(table.preferredOf("advisor")).isNull()
            assertThat(table.isPreferred("judgement")).isFalse()
            assertThat(table.respell("siz")).isNull()
        }

        @Test
        fun `la fréquence américaine est lue, 0 sans elle`() {
            val table = AcceptedSpellings.parse(sequenceOf("advisor\t\t1", "honor\thonour\t0", "gray\tgrey"))

            assertThat(listOf("advisor", "honor", "gray", "the").map(table::frequencyOf)).containsExactly(1L, 0L, 0L, 0L)
        }

        @ParameterizedTest
        @ValueSource(strings = ["beaucoup", "-1", "", "99999999999999999999"])
        fun `une fréquence illisible vaut 0, la graphie reste admise`(frequency: String) {
            val table = AcceptedSpellings.parse(sequenceOf("advisor\tadviser\t$frequency"))

            assertThat(table.frequencyOf("advisor")).isZero()
            assertThat(table.preferredOf("advisor")).isEqualTo("adviser")
        }

        @Test
        fun `sans z, rien n'est récrit`() {
            assertThat(table.respell("organise")).isNull()
        }

        @Test
        fun `la forme proposée absente du lexique ne rend pas la graphie admise`() {
            assertThat(set.accepts("realize")).isFalse()
        }
    }
}
