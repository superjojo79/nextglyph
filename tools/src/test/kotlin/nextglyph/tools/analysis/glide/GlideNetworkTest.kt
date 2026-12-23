package nextglyph.tools.analysis.glide

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import nextglyph.tools.analysis.AnalysisException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset.offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln1p

/** `tiny.nggm` et `tiny.json` : très petit modèle au hasard, exporté par `tools/glide/train.py` avec ses sorties. */
class GlideNetworkTest {

    private val bytes = GlideFixtures.tinyModel()
    private val network = GlideNetwork.load(bytes)
    private val expected = JsonParser.parseString(String(GlideFixtures.resource("tiny.json"))).asJsonObject

    private fun points(array: JsonArray) = array.map { Point(it.asJsonArray[0].asDouble, it.asJsonArray[1].asDouble) }

    /** Copie du modèle avec l'entier d'en-tête [index] remplacé par [value]. */
    private fun header(index: Int, value: Int) =
        bytes.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(5 + 4 * index, value) }

    private fun refused(bytes: ByteArray, reason: String) {
        assertThatThrownBy { GlideNetwork.load(bytes) }.isInstanceOf(AnalysisException::class.java).hasMessageContaining(reason)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `retrouve les log-probabilités calculées à l'entraînement`() {
            val found = network.logProbabilities(points(expected.getAsJsonArray("trace")), points(expected.getAsJsonArray("centres")))

            assertThat(found).hasSize(64)
            expected.getAsJsonArray("points").forEachIndexed { i, t ->
                val row = expected.getAsJsonArray("logProbs")[i].asJsonArray.map { it.asDouble }
                assertThat(found[t.asInt]).hasSize(row.size)
                for (k in row.indices) assertThat(found[t.asInt][k]).isCloseTo(row[k], offset(1e-3))
            }
        }

        @Test
        fun `les probabilités de chaque point ont pour somme un`() {
            val found = network.logProbabilities(GlideFixtures.ideal("hello"), listOf(Point(1.0, 1.0), Point(4.0, 2.0)))

            for (row in found) assertThat(row.sumOf { exp(it) }).isCloseTo(1.0, offset(1e-9))
        }

        @Test
        fun `les entrées sont la position centrée, la direction et la longueur`() {
            val found = GlideNetwork.features(listOf(Point(5.0, 1.8), Point(7.5, 1.8), Point(7.5, 4.3)))

            val length = ln1p(5.0).toFloat()
            assertThat(found[0]).containsExactly(floatArrayOf(0f, 0f, 1f, 0f, length), offset(1e-6f))
            assertThat(found[1]).containsExactly(floatArrayOf(1f, 0f, 0f, 1f, length), offset(1e-6f))
            assertThat(found[2]).containsExactly(floatArrayOf(1f, 1f, 0f, 1f, length), offset(1e-6f))
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse un fichier d'un autre format, tronqué ou trop long`() {
            refused("AUTRE".toByteArray() + bytes.drop(5), "en-tête inconnu")
            refused(bytes.copyOf(3), "tronqué")
            refused(bytes.copyOf(bytes.size - 1), "tronqué")
            refused(bytes.copyOf(5 + 36 + 8 + 32 + 1), "tronqué")
            refused(bytes + 0, "octets en trop")
        }

        @Test
        fun `refuse des tailles incohérentes`() {
            refused(header(0, 6), "6 entrées au lieu de 5")
            refused(header(1, 0), "taille 0")
            refused(header(1, 4097), "taille 4097")
            refused(header(1, 9), "matrice 8 × 5 au lieu de 9 × 5")
            refused(header(5, 6), "noyau pair")
            refused(header(5, 5), "matrice 8 × 7 au lieu de 8 × 5")
        }

        @Test
        fun `refuse un tracé d'un point ou une disposition vide`() {
            assertThatThrownBy { network.logProbabilities(listOf(Point(0.0, 0.0)), listOf(Point(0.0, 0.0))) }.hasMessageContaining("deux points")
            assertThatThrownBy { network.logProbabilities(GlideFixtures.ideal("as"), emptyList()) }.hasMessageContaining("aucune touche")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la plus grande taille admise passe le contrôle de taille`() {
            refused(header(1, 4096), "matrice 8 × 5 au lieu de 4096 × 5")
        }

        @Test
        fun `un tracé sans longueur et de deux points donne des valeurs finies`() {
            val found = network.logProbabilities(List(2) { Point(3.0, 1.0) }, listOf(Point(3.0, 1.0)))

            assertThat(found).hasSize(2)
            assertThat(found.flatMap { it.toList() }).allMatch { it.isFinite() }
            assertThat(GlideNetwork.features(List(2) { Point(3.0, 1.0) })[0].drop(2)).containsExactly(0f, 0f, 0f)
        }
    }
}
