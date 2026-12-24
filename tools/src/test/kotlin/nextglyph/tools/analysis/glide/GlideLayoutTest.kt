package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideLayout
import nextglyph.engine.glide.Point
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
            val layout = GlideFutoLayout.read(file(GlideFixtures.layoutJson()), GlideConfig())

            assertThat(layout.centre(0).x).isCloseTo(1.0, offset(1e-6))
            assertThat(layout.centre(0).y).isCloseTo(1.8, offset(1e-6))
            assertThat(layout.apostrophe).isNull()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `signale un fichier absent ou invalide`() {
            assertThatThrownBy { GlideFutoLayout.read(dir.resolve("absent.json"), GlideConfig()) }
                .isInstanceOf(AnalysisException::class.java).hasMessageContaining("illisible")
            assertThatThrownBy { GlideFutoLayout.read(file("{"), GlideConfig()) }
                .isInstanceOf(AnalysisException::class.java).hasMessageContaining("invalide")
            assertThatThrownBy { GlideFutoLayout.read(file("""{"keys":[]}"""), GlideConfig()) }
                .isInstanceOf(AnalysisException::class.java).hasMessageContaining("absentes")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `refuse une coordonnée non finie`() {
            assertThatThrownBy { GlideFutoLayout.scaled(Double.NaN, 0.0, GlideConfig()) }.hasMessageContaining("non finie")
            assertThatThrownBy { GlideFutoLayout.scaled(0.0, Double.POSITIVE_INFINITY, GlideConfig()) }.hasMessageContaining("non finie")
        }
    }
}
