package nextglyph.tools.analysis.glide

import nextglyph.tools.analysis.AnalysisException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class GlideReaderTest {

    @TempDir
    lateinit var dir: Path

    private val config = GlideConfig()

    private fun parse(line: String) = GlideReader.parse(line, 7, config)

    private fun minimal(data: String) = """{"word":"a","session":"s","sentence":"a","word_idx":0,"data":$data}"""

    @Nested
    inner class HappyPath {
        @Test
        fun `lit une saisie et met le tracé en unités de touche`() {
            val record = parse(GlideFixtures.line("as", session = "x", sentence = "un as", index = 1, language = "fr", layoutName = "azerty"))

            assertThat(listOf(record.word, record.session, record.sentence, record.language, record.layout))
                .containsExactly("as", "x", "un as", "fr", "azerty")
            assertThat(record.wordIndex).isEqualTo(1)
            assertThat(record.dualFinger).isFalse()
            assertThat(record.trace).hasSize(2)
            assertThat(record.trace[1].x).isCloseTo(2.0, offset(1e-6))
            assertThat(record.trace[1].y).isCloseTo(1.8, offset(1e-6))
        }

        @Test
        fun `lit un fichier en sautant les lignes vides`() {
            val file = dir.resolve("a.jsonl")
            Files.write(file, listOf(GlideFixtures.line("as"), "", GlideFixtures.line("is")))
            val words = ArrayList<String>()

            GlideReader.read(file, config) { words += it.word }

            assertThat(words).containsExactly("as", "is")
        }

        @Test
        fun `la lecture d'un fichier numérote les lignes à partir de un`(@TempDir folder: Path) {
            val file = Files.writeString(folder.resolve("x.jsonl"), "\n{oups\n")

            assertThatThrownBy { GlideReader.read(file, GlideConfig()) {} }.hasMessageContaining("Ligne 2")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `signale le numéro d'une ligne mal formée`() {
            assertThatThrownBy { parse("{oups") }.isInstanceOf(AnalysisException::class.java).hasMessageContaining("Ligne 7")
            assertThatThrownBy { parse("[1]") }.isInstanceOf(AnalysisException::class.java).hasMessageContaining("Ligne 7")
        }

        @Test
        fun `signale un champ absent`() {
            assertThatThrownBy { parse("""{"session":"s"}""") }.isInstanceOf(AnalysisException::class.java).hasMessageContaining("word")
            assertThatThrownBy { parse(minimal("""[{"y":0.1}]""")) }.isInstanceOf(AnalysisException::class.java).hasMessageContaining("« x »")
        }

        @Test
        fun `refuse des coordonnées non finies ou non numériques`() {
            for (value in listOf("NaN", "1e999", "\"abc\"")) {
                assertThatThrownBy { parse(minimal("""[{"x":$value,"y":0.1}]""")) }.isInstanceOf(AnalysisException::class.java)
            }
        }

        @Test
        fun `signale un fichier absent`() {
            assertThatThrownBy { GlideReader.read(dir.resolve("absent"), config) {} }
                .isInstanceOf(AnalysisException::class.java).hasMessageContaining("illisible")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une saisie à deux doigts est lue sans tracé`() {
            val record = parse("""{"word":"a","session":"s","sentence":"a","word_idx":0,"dual_finger":1,"data":{"0":[]}}""")

            assertThat(record.dualFinger).isTrue()
            assertThat(record.trace).isEmpty()
        }

        @Test
        fun `sans langue ni disposition la saisie est anglaise en QWERTY`() {
            val record = parse(GlideFixtures.line("as", language = null))

            assertThat(record.language).isEqualTo("en")
            assertThat(record.layout).isEqualTo("qwerty")
        }

        @Test
        fun `refuse un tracé vide`() {
            assertThatThrownBy { parse(minimal("[]")) }.hasMessageContaining("tracé vide")
        }
    }
}
