package nextglyph.engine.training

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class TextComparisonTest {

    private fun folded(raw: String) = FoldedText.of(raw).text

    private fun kinds(alignment: Alignment) = alignment.steps.map { it.kind }

    @Nested
    inner class HappyPath {
        @Test
        fun `majuscules, accents, ponctuation et apostrophes ne comptent pas`() {
            assertThat(folded("L'été, c’est fini !")).isEqualTo("lete cest fini ")
            assertThat(folded("Peut-être 2 fois")).isEqualTo("peutetre 2 fois")
        }

        @Test
        fun `chaque caractère comparé connaît son caractère d'origine`() {
            val text = FoldedText.of("A, œ")

            assertThat(text.text).isEqualTo("a oe")
            assertThat((0 until 4).map { text.sourceOf(it) }).containsExactly(0, 1, 3, 3)
        }

        @Test
        fun `deux textes égaux s'alignent sans erreur`() {
            val alignment = Alignment.whole("abc", "abc")

            assertThat(alignment.distance).isZero()
            assertThat(alignment.steps).containsExactly(
                EditStep(EditKind.MATCH, 0, 0),
                EditStep(EditKind.MATCH, 1, 1),
                EditStep(EditKind.MATCH, 2, 2),
            )
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `substitution, oubli et ajout sont distingués`() {
            assertThat(kinds(Alignment.whole("abc", "abd"))).containsExactly(EditKind.MATCH, EditKind.MATCH, EditKind.SUBSTITUTION)
            assertThat(Alignment.whole("abc", "ac").steps[1]).isEqualTo(EditStep(EditKind.OMISSION, 1, 1))
            assertThat(Alignment.whole("abc", "abxc").steps[2]).isEqualTo(EditStep(EditKind.INSERTION, -1, 2))
        }

        @Test
        fun `ce qui reste à taper n'est pas une erreur d'une saisie en cours`() {
            val prefix = Alignment.prefix("bonjour", "bon")

            assertThat(prefix.distance).isZero()
            assertThat(prefix.steps).hasSize(3)
            assertThat(Alignment.whole("bonjour", "bon").distance).isEqualTo(4)
        }

        @Test
        fun `à coût égal, le début retenu a la longueur la plus proche de la saisie`() {
            val prefix = Alignment.prefix("abcd", "ax")

            assertThat(prefix.distance).isEqualTo(1)
            assertThat(kinds(prefix)).containsExactly(EditKind.MATCH, EditKind.SUBSTITUTION)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la ponctuation en tête ne laisse pas d'espace`() {
            assertThat(folded("« Oui »")).isEqualTo("oui ")
            assertThat(folded("  ?! ")).isEmpty()
        }

        @Test
        fun `un accent combinant ne coupe pas le mot`() {
            assertThat(folded("e\u0301te\u0301")).isEqualTo("ete")
        }

        @Test
        fun `des textes vides s'alignent`() {
            assertThat(Alignment.whole("", "").steps).isEmpty()
            assertThat(kinds(Alignment.whole("ab", ""))).containsExactly(EditKind.OMISSION, EditKind.OMISSION)
            assertThat(kinds(Alignment.whole("", "a"))).containsExactly(EditKind.INSERTION)
            assertThat(Alignment.prefix("ab", "").steps).isEmpty()
        }
    }
}
