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

class GlideLayoutTest {

    @TempDir
    lateinit var dir: Path

    private fun file(content: String): Path = dir.resolve("layout.json").also { Files.writeString(it, content) }

    @Nested
    inner class HappyPath {
        @Test
        fun `lit les centres en unités de touche`() {
            val layout = GlideLayout.read(file(GlideFixtures.layoutJson()), GlideConfig())

            assertThat(layout.centre(0).x).isCloseTo(1.0, offset(1e-6))
            assertThat(layout.centre(0).y).isCloseTo(1.8, offset(1e-6))
            assertThat(layout.apostrophe).isNull()
        }

        @Test
        fun `le chemin ignore apostrophe et trait d'union et fusionne les lettres répétées`() {
            assertThat(GlideLayout.keysOf("l'allee-")).containsExactly(11, 0, 11, 4)
            assertThat(GlideFixtures.layout.path("a'a")).containsExactly(GlideFixtures.centres.getValue('a'))
        }

        @Test
        fun `la touche apostrophe est gardée`() {
            val layout = GlideLayout(GlideFixtures.centres + ('\'' to Point(9.0, 3.0)))

            assertThat(layout.apostrophe).isEqualTo(Point(9.0, 3.0))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse une disposition incomplète`() {
            assertThatThrownBy { GlideLayout(GlideFixtures.centres - 'z') }.hasMessageContaining("z")
        }

        @Test
        fun `signale un fichier absent ou invalide`() {
            assertThatThrownBy { GlideLayout.read(dir.resolve("absent.json"), GlideConfig()) }
                .isInstanceOf(AnalysisException::class.java).hasMessageContaining("illisible")
            assertThatThrownBy { GlideLayout.read(file("{"), GlideConfig()) }
                .isInstanceOf(AnalysisException::class.java).hasMessageContaining("invalide")
            assertThatThrownBy { GlideLayout.read(file("""{"keys":[]}"""), GlideConfig()) }
                .isInstanceOf(AnalysisException::class.java).hasMessageContaining("absentes")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `refuse une coordonnée non finie`() {
            assertThatThrownBy { GlideLayout.scaled(Double.NaN, 0.0, GlideConfig()) }.hasMessageContaining("non finie")
            assertThatThrownBy { GlideLayout.scaled(0.0, Double.POSITIVE_INFINITY, GlideConfig()) }.hasMessageContaining("non finie")
        }

        @Test
        fun `un mot sans lettre n'a pas de touche`() {
            assertThat(GlideLayout.keysOf("'-")).isEmpty()
        }
    }
}
