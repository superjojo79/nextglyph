package nextglyph.tools.wordlists

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class OptionalLanguagesTest {

    private fun counterOf(vararg sentences: List<String>): TokenCounter =
        TokenCounter().also { counter -> sentences.forEach(counter::addSentence) }

    private fun files(vararg entries: Pair<String, String>): Map<String, ByteArray> =
        entries.associate { (name, content) -> name to content.toByteArray(Charsets.UTF_8) }

    private val affixes = "SFX S Y 1\nSFX S 0 s ."

    @Nested
    inner class HappyPath {
        @Test
        fun `fréquence - occurrences d'entraînement plus plancher`() {
            val counter = counterOf(listOf("el", "gato", "come"), listOf("el", "gato"), listOf("gato"))

            val result = CorpusWordList.build(listOf("gato", "el", "perro"), counter)

            assertThat(result.entries.associate { it.display to it.frequency })
                .containsExactlyInAnyOrderEntriesOf(mapOf("gato" to 4L, "el" to 3L, "perro" to 1L))
            assertThat(result.counters).containsEntry("formes du vocabulaire", 3).containsEntry("formes sans occurrence (plancher)", 1)
        }

        @Test
        fun `premier mot de phrase capitalisé - compté pour la forme minuscule absente en capitale`() {
            val counter = counterOf(listOf("El", "gato"), listOf("el", "gato"))

            val result = CorpusWordList.build(listOf("el", "gato"), counter)

            assertThat(result.entries.first { it.display == "el" }.frequency).isEqualTo(3L)
        }

        @Test
        fun `RLA-ES - affixes et listes de lemmes génériques, par pays et toponymes`() {
            val source = RlaEsReader.read(
                files(
                    "r/ortografia/afijos/afijos.txt" to affixes,
                    "r/ortografia/palabras/RAE/Nombres.txt" to "# licence\n\ncasa/S # fin\nmesa\n",
                    "r/ortografia/palabras/RAE/l10n/es_AR/Nombres.txt" to "che\n",
                    "r/ortografia/palabras/noRAE/Nombres.txt" to "wifi\n",
                    "r/ortografia/palabras/toponimos/toponimos-mundo.txt" to "Madrid\n",
                    "r/ortografia/palabras/RAE/Nombres.old" to "vieux\n",
                    "r/ortografia/palabras/toponimos/l10n/es_ES/LEEME.txt" to "explication\n",
                ),
            )

            assertThat(source.affixes).isEqualTo(affixes)
            assertThat(source.entries).containsExactly("casa/S", "mesa", "che", "wifi", "Madrid")
            assertThat(source.files).isEqualTo(4)
        }

        @Test
        fun `OpenTaal - un mot par ligne, apostrophes droites, lignes vides comptées`() {
            val result = PlainWordListReader.read(sequenceOf("huis", " auto’s ", "", "﻿fiets"))

            assertThat(result.words).containsExactly("huis", "auto's", "fiets")
            assertThat(result.blankLines).isEqualTo(1)
        }

        @Test
        fun `langues optionnelles - listées à part des langues embarquées`() {
            assertThat(Language.CORE).containsExactly(Language.FR, Language.EN)
            assertThat(Language.OPTIONAL).containsExactly(Language.ES, Language.NL)
            assertThat(Language.ES.tatoebaCode).isEqualTo("spa")
            assertThat(Language.NL.tatoebaCode).isEqualTo("nld")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `RLA-ES sans fichier d'affixes - refusé`() {
            assertThatThrownBy { RlaEsReader.read(files("r/ortografia/palabras/RAE/N.txt" to "casa\n")) }
                .isInstanceOf(WordListException::class.java).hasMessageContaining("afijos.txt")
        }

        @Test
        fun `RLA-ES sans liste de lemmes - refusé`() {
            assertThatThrownBy { RlaEsReader.read(files("r/ortografia/afijos/afijos.txt" to affixes)) }
                .isInstanceOf(WordListException::class.java).hasMessageContaining("aucune liste de lemmes")
        }

        @Test
        fun `formes hors alphabet - exclues et comptées`() {
            val result = CorpusWordList.build(listOf("gato", "a b", "x2"), counterOf())

            assertThat(result.entries.map { it.display }).containsExactly("gato")
            assertThat(result.exclusions.values.sum()).isEqualTo(2)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `vocabulaire vide - aucune entrée`() {
            val result = CorpusWordList.build(emptyList(), counterOf())

            assertThat(result.entries).isEmpty()
        }

        @Test
        fun `doublon - fusionné et compté`() {
            val result = CorpusWordList.build(listOf("auto's", "auto’s"), counterOf())

            assertThat(result.entries.map { it.display }).containsExactly("auto's")
            assertThat(result.exclusions).containsEntry(CorpusWordList.EXCLUSION_DUPLICATE, 1)
        }

        @Test
        fun `commentaire - seulement après un blanc, pas dans un mot`() {
            assertThat(RlaEsReader.stripComment("mot#x")).isEqualTo("mot#x")
            assertThat(RlaEsReader.stripComment("mot #x")).isEqualTo("mot")
            assertThat(RlaEsReader.stripComment("# seul")).isEmpty()
            assertThat(RlaEsReader.stripComment("   ")).isEmpty()
        }

        @Test
        fun `liste en clair vide - aucun mot`() {
            val result = PlainWordListReader.read(emptySequence())

            assertThat(result.words).isEmpty()
            assertThat(result.blankLines).isEqualTo(0)
        }
    }
}
