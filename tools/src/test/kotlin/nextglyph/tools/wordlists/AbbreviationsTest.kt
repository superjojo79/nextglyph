package nextglyph.tools.wordlists

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class AbbreviationsTest {

    private fun parse(vararg lines: String) = Abbreviations.parse(lines.toList(), "test.txt")

    @Nested
    inner class HappyPath {
        @Test
        fun `lecture - formes et fréquences, commentaires et lignes vides ignorés`() {
            val entries = parse("# commentaire", "", "mdr\t120", "stp\t60", "   ")

            assertThat(entries).containsExactly(WordEntry("mdr", 120), WordEntry("stp", 60))
        }

        @Test
        fun `lecture - un fichier sur disque`(@TempDir dir: Path) {
            val file = dir.resolve("abbreviations-fr.txt")
            Files.writeString(file, "# en-tête\nmdr\t120\n")

            assertThat(Abbreviations.read(file)).containsExactly(WordEntry("mdr", 120))
        }

        @Test
        fun `fusion - une forme nouvelle est ajoutée et une forme présente garde la plus grande fréquence`() {
            val entries = listOf(WordEntry("je", 2000), WordEntry("cc", 10), WordEntry("sa", 5))
            val abbreviations = listOf(WordEntry("cc", 120), WordEntry("je", 30), WordEntry("mdr", 60))

            val merged = Abbreviations.merge(entries, abbreviations)

            assertThat(merged).containsExactly(
                WordEntry("je", 2000), WordEntry("cc", 120), WordEntry("sa", 5), WordEntry("mdr", 60),
            )
        }

        @Test
        fun `fichiers versionnés du projet - valides, modérés et sans doublon`() {
            for (language in listOf("fr", "en")) {
                val entries = Abbreviations.read(Paths.get("data/abbreviations-$language.txt"))

                assertThat(entries.size).isBetween(30, 100)
                assertThat(entries.map { it.display }).doesNotHaveDuplicates()
                assertThat(entries).allSatisfy { assertThat(it.frequency).isBetween(1L, Abbreviations.MAX_FREQUENCY) }
            }
        }

        @Test
        fun `fichiers versionnés du projet - abréviations attendues présentes`() {
            val fr = Abbreviations.read(Paths.get("data/abbreviations-fr.txt")).map { it.display }
            val en = Abbreviations.read(Paths.get("data/abbreviations-en.txt")).map { it.display }

            assertThat(fr).contains("stp", "svp", "mdr", "jsp", "tkt", "bjr", "cc", "slt", "rdv", "bcp", "tjrs", "qqn", "qqch", "mtn")
            assertThat(en).contains("lol", "btw", "idk", "imo", "tbh", "brb", "omw", "thx", "pls", "asap", "fyi")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `lecture - fichier absent`(@TempDir dir: Path) {
            assertThatThrownBy { Abbreviations.read(dir.resolve("absent.txt")) }
                .isInstanceOf(WordListException::class.java)
                .hasMessageContaining("Fichier d'abréviations absent")
        }

        @Test
        fun `lecture - ligne sans tabulation`() {
            assertThatThrownBy { parse("# c", "mdr 120") }
                .isInstanceOf(WordListException::class.java)
                .hasMessageContaining("test.txt, ligne 2")
                .hasMessageContaining("tabulation")
        }

        @Test
        fun `lecture - trois champs`() {
            assertThatThrownBy { parse("mdr\t120\tx") }
                .isInstanceOf(WordListException::class.java)
                .hasMessageContaining("ligne 1")
        }

        @Test
        fun `lecture - forme hors alphabet`() {
            assertThatThrownBy { parse("l0l\t30") }
                .isInstanceOf(WordListException::class.java)
                .hasMessageContaining("forme inutilisable « l0l »")
        }

        @Test
        fun `lecture - fréquence illisible, nulle ou trop grande`() {
            for (bad in listOf("abc", "0", "-3", "1001")) {
                assertThatThrownBy { parse("mdr\t$bad") }
                    .isInstanceOf(WordListException::class.java)
                    .hasMessageContaining("hors de 1 à ${Abbreviations.MAX_FREQUENCY}")
            }
        }

        @Test
        fun `lecture - doublon à la casse près`() {
            assertThatThrownBy { parse("lol\t30", "", "LOL\t30") }
                .isInstanceOf(WordListException::class.java)
                .hasMessageContaining("ligne 3")
                .hasMessageContaining("en double")
        }

        @Test
        fun `lecture - abréviation trop longue`() {
            assertThatThrownBy { parse("abcdefghi\t30") }
                .isInstanceOf(WordListException::class.java)
                .hasMessageContaining("plus de ${Abbreviations.MAX_LENGTH} caractères")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `lecture - fréquences extrêmes admises`() {
            assertThat(parse("aa\t1", "bb\t${Abbreviations.MAX_FREQUENCY}"))
                .containsExactly(WordEntry("aa", 1), WordEntry("bb", Abbreviations.MAX_FREQUENCY))
        }

        @Test
        fun `lecture - longueur maximale admise`() {
            val form = "a".repeat(Abbreviations.MAX_LENGTH)

            assertThat(parse("$form\t5")).containsExactly(WordEntry(form, 5))
        }

        @Test
        fun `lecture - fichier vide ou seulement des commentaires`() {
            assertThat(parse()).isEmpty()
            assertThat(parse("# rien")).isEmpty()
        }

        @Test
        fun `fusion - listes vides`() {
            assertThat(Abbreviations.merge(emptyList(), emptyList())).isEmpty()
            assertThat(Abbreviations.merge(listOf(WordEntry("a", 1)), emptyList())).containsExactly(WordEntry("a", 1))
            assertThat(Abbreviations.merge(emptyList(), listOf(WordEntry("a", 1)))).containsExactly(WordEntry("a", 1))
        }

        @Test
        fun `fusion - fréquence égale conservée et casse distincte non fusionnée`() {
            val merged = Abbreviations.merge(listOf(WordEntry("cc", 30), WordEntry("CC", 7)), listOf(WordEntry("cc", 30)))

            assertThat(merged).containsExactly(WordEntry("cc", 30), WordEntry("CC", 7))
        }
    }
}
