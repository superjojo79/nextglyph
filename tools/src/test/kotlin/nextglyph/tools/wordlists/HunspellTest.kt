package nextglyph.tools.wordlists

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class HunspellTest {

    private fun affixes(vararg lines: String): HunspellAffixes = HunspellAffixes.parse(lines.asSequence())

    private val spanish = affixes(
        "SET UTF-8",
        "FLAG UTF-8",
        "# commentaire",
        "SFX S Y 3",
        "SFX S 0 s [aeiou]",
        "SFX S 0 es [^aeiou]",
        "SFX S z ces z",
        "PFX R Y 1",
        "PFX R 0 re .",
        "SFX A N 1",
        "SFX A ar ando ar",
    )

    @Nested
    inner class HappyPath {
        @Test
        fun `suffixe sous condition - la règle dont la condition est vraie s'applique seule`() {
            assertThat(HunspellExpander.expand("casa/S", spanish)).containsExactly("casa", "casas")
            assertThat(HunspellExpander.expand("papel/S", spanish)).containsExactly("papel", "papeles")
        }

        @Test
        fun `retrait puis ajout - z devient ces`() {
            assertThat(HunspellExpander.expand("luz/S", spanish)).containsExactly("luz", "luzes", "luces")
        }

        @Test
        fun `préfixe et suffixe combinés quand les deux groupes se croisent`() {
            assertThat(HunspellExpander.expand("casa/SR", spanish))
                .containsExactly("casa", "casas", "recasa", "recasas")
        }

        @Test
        fun `sans croisement les formes préfixées et suffixées restent séparées`() {
            assertThat(HunspellExpander.expand("amar/AR", spanish)).containsExactly("amar", "amando", "reamar")
        }

        @Test
        fun `mot sans drapeau - une seule forme et les accents sont conservés`() {
            assertThat(HunspellExpander.expand("canción", spanish)).containsExactly("canción")
        }

        @Test
        fun `développement d'un dictionnaire - commentaires ignorés, doublons fusionnés`() {
            val forms = HunspellExpander.expandAll(sequenceOf("# titre", "", "casa/S", "casas", "papel/S"), spanish)

            assertThat(forms).containsExactly("casa", "casas", "papel", "papeles")
        }

        @Test
        fun `lecture des règles - groupes, croisement et commentaires de fin de ligne`() {
            val parsed = affixes("SFX S Y 1 # entête", "SFX S 0 s . # règle")

            assertThat(parsed.suffixes.getValue('S').crossProduct).isTrue()
            assertThat(parsed.suffixes.getValue('S').rules).hasSize(1)
            assertThat(parsed.prefixes).isEmpty()
        }

        @Test
        fun `un ajout peut porter des drapeaux supplémentaires, ignorés`() {
            val parsed = affixes("SFX B Y 1", "SFX B 0 ito/S .")

            assertThat(HunspellExpander.expand("casa/B", parsed)).containsExactly("casa", "casaito")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `numéro de ligne - cité pour chaque erreur de lecture`() {
            assertThatThrownBy { affixes("# a", "", "SFX S 0 s .") }.hasMessageContaining("ligne 3")
            assertThatThrownBy { affixes("SFX S Y 1", "SFX S 0 s .", "SFX S Y 1") }.hasMessageContaining("ligne 3")
            assertThatThrownBy { affixes("SFX S Y 1", "SFX S 0 s") }.hasMessageContaining("ligne 2")
            assertThatThrownBy { affixes("SFX SS Y 1") }.hasMessageContaining("ligne 1")
            assertThatThrownBy { affixes("SFX S Y") }.isInstanceOf(WordListException::class.java).hasMessageContaining("ligne 1")
        }

        @Test
        fun `drapeaux inconnus - comptés par drapeau et par occurrence`() {
            val unknown = LinkedHashMap<Char, Int>()

            HunspellExpander.expandAll(sequenceOf("a/QQ", "b/Q", "c/XS"), spanish, unknown)

            assertThat(unknown).containsEntry('Q', 3).containsEntry('X', 1).hasSize(2)
        }

        @Test
        fun `drapeau inconnu - ignoré et compté`() {
            val unknown = LinkedHashMap<Char, Int>()

            val forms = HunspellExpander.expand("casa/SQ", spanish, unknown)

            assertThat(forms).containsExactly("casa", "casas")
            assertThat(unknown).containsExactly(org.assertj.core.api.Assertions.entry('Q', 1))
        }

        @Test
        fun `règle sans en-tête - refusée`() {
            assertThatThrownBy { affixes("SFX S 0 s .") }
                .isInstanceOf(WordListException::class.java).hasMessageContaining("sans en-tête")
        }

        @Test
        fun `drapeau défini deux fois - refusé`() {
            assertThatThrownBy { affixes("SFX S Y 1", "SFX S 0 s .", "SFX S Y 1") }
                .isInstanceOf(WordListException::class.java).hasMessageContaining("défini deux fois")
        }

        @Test
        fun `règle incomplète et drapeau de plusieurs caractères - refusés`() {
            assertThatThrownBy { affixes("SFX S Y 1", "SFX S 0 s") }
                .isInstanceOf(WordListException::class.java).hasMessageContaining("incomplète")
            assertThatThrownBy { affixes("SFX SS Y 1") }
                .isInstanceOf(WordListException::class.java).hasMessageContaining("d'un seul caractère")
        }

        @Test
        fun `condition invalide - refusée avec son numéro de ligne`() {
            assertThatThrownBy { affixes("SFX S Y 1", "SFX S 0 s [a") }
                .isInstanceOf(WordListException::class.java).hasMessageContaining("ligne 2")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `préfixe avec retrait - appliqué seulement si le mot commence par le retrait`() {
            val parsed = affixes("PFX P Y 1", "PFX P a de a", "SFX S Y 1", "SFX S 0 s .")

            assertThat(HunspellExpander.expand("ama/P", parsed)).containsExactly("ama", "dema")
            assertThat(HunspellExpander.expand("bama/P", parsed)).containsExactly("bama")
            assertThat(HunspellExpander.expand("ama/PS", parsed)).containsExactly("ama", "amas", "dema", "demas")
        }

        @Test
        fun `entrée blanche ou commentaire - aucune forme`() {
            assertThat(HunspellExpander.expandAll(sequenceOf("   ", "\t", "#casa/S", " # casa"), spanish)).isEmpty()
        }

        @Test
        fun `drapeaux et morphologie après un blanc - ignorés`() {
            assertThat(HunspellExpander.expand("casa/S po:nom", spanish)).containsExactly("casa", "casas")
        }

        @Test
        fun `entrée vide ou réduite au drapeau - aucune forme`() {
            assertThat(HunspellExpander.expand("", spanish)).isEmpty()
            assertThat(HunspellExpander.expand("/S", spanish)).isEmpty()
        }

        @Test
        fun `condition de fin de mot - ne s'applique qu'à la fin et au début pour un préfixe`() {
            val parsed = affixes("SFX X Y 1", "SFX X 0 x a", "PFX Y Y 1", "PFX Y 0 y b")

            assertThat(HunspellExpander.expand("aba/XY", parsed)).containsExactly("aba", "abax")
            assertThat(HunspellExpander.expand("bab/Y", parsed)).containsExactly("bab", "ybab")
        }

        @Test
        fun `retrait sans correspondance - la règle ne s'applique pas`() {
            val parsed = affixes("SFX Z Y 1", "SFX Z ar ando .")

            assertThat(HunspellExpander.expand("casa/Z", parsed)).containsExactly("casa")
        }

        @Test
        fun `retrait zéro et ajout zéro - formes identiques fusionnées`() {
            val parsed = affixes("SFX Z Y 1", "SFX Z 0 0 .")

            assertThat(HunspellExpander.expand("casa/Z", parsed)).containsExactly("casa")
        }
    }
}
