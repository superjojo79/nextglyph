package nextglyph.engine.learn

import nextglyph.engine.session.KeyPopups
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

/** Compteurs par signe qui classent le menu de la touche dynamique (§5.15). */
class SignCountsTest {

    private val signs = KeyPopups.CONTEXT_SIGNS

    private fun reread(data: LearnedData): LearnedData {
        val out = ByteArrayOutputStream()
        LearnedDataFile.write(data, out)
        val result = LearnedDataFile.decode(out.toByteArray())
        assertThat(result.isClean).isTrue()
        return result.data
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le signe le plus tapé vient en tête, puis l'ordre d'origine`() {
            val counts = SignCounts()
            repeat(3) { counts.record("?") }
            counts.record(".")

            assertThat(counts.order(signs).take(4)).containsExactly("?", ".", "'", ",")
        }

        @Test
        fun `les compteurs survivent à l'enregistrement et s'effacent avec les données apprises`() {
            val data = LearnedData()
            data.signs.record("!")

            val read = reread(data)
            assertThat(read.signs.count("!")).isEqualTo(1)
            assertThat(read.isEmpty).isFalse()

            read.clear()
            assertThat(read.signs.isEmpty).isTrue()
            assertThat(read.isEmpty).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un signe non suivi n'est pas compté`() {
            val counts = SignCounts()

            counts.record("a")

            assertThat(counts.isEmpty).isTrue()
            assertThat(counts.revision).isZero()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `au plafond les compteurs sont divisés par deux`() {
            val counts = SignCounts()
            counts.record(".")
            counts.record(".")
            repeat(SignCounts.MAX_COUNT) { counts.record(",") }

            counts.record(",")

            assertThat(counts.count(",")).isEqualTo(SignCounts.MAX_COUNT / 2 + 1)
            assertThat(counts.count(".")).isEqualTo(1)
        }

        @Test
        fun `sans compteur le fichier reste lisible et l'ordre inchangé`() {
            assertThat(reread(LearnedData()).signs.order(signs)).isEqualTo(signs)
        }
    }
}
