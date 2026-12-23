package nextglyph.tools.analysis.glide

import nextglyph.engine.lm.QuantizedMatrix
import nextglyph.tools.analysis.AnalysisException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.sqrt

/**
 * Encodeur de glissement appris (`tools/glide/train.py`, format `NGGM1`), poids int8, calcul en Kotlin pur. Il reçoit
 * le tracé rééchantillonné et les centres des touches ; pour chaque point il donne la probabilité que le doigt vise
 * chaque touche, ou aucune (le « blanc » de la méthode CTC). Il ne connaît que des positions, pas des lettres.
 */
class GlideNetwork private constructor(
    private val sizes: Sizes,
    private val input: Layer,
    private val blocks: List<Block>,
    private val output: Layer,
    private val keyLayers: List<Layer>,
) {
    private class Sizes(val features: Int, val width: Int, val hidden: Int, val query: Int, val keyHidden: Int, val kernel: Int)

    private class Layer(private val weight: QuantizedMatrix, private val bias: FloatArray) {
        fun apply(vector: FloatArray): FloatArray = bias.copyOf().also { weight.addTimes(vector, it) }
    }

    /** Bloc résiduel : convolution par canal dilatée, puis deux couches point par point. */
    private class Block(val dilation: Int, val depth: List<FloatArray>, val depthBias: FloatArray, val up: Layer, val down: Layer) {
        fun apply(x: List<FloatArray>): List<FloatArray> = x.indices.map { t ->
            val mixed = FloatArray(depthBias.size) { c ->
                val kernel = depth[c]
                var sum = depthBias[c]
                for (k in kernel.indices) {
                    val source = t + (k - kernel.size / 2) * dilation
                    if (source in x.indices) sum += kernel[k] * x[source][c]
                }
                sum
            }
            down.apply(relu(up.apply(mixed))).also { for (c in it.indices) it[c] += x[t][c] }
        }
    }

    /**
     * Log-probabilités pour chaque point de [trace] : indice 0 pour le blanc, puis une valeur par touche de [centres].
     *
     * @throws IllegalArgumentException si [trace] a moins de deux points ou si [centres] est vide.
     */
    fun logProbabilities(trace: List<Point>, centres: List<Point>): List<DoubleArray> {
        require(trace.size >= 2) { "Le tracé compte au moins deux points (${trace.size})." }
        require(centres.isNotEmpty()) { "La disposition n'a aucune touche." }
        var x = features(trace).map(input::apply)
        for (block in blocks) x = block.apply(x)
        val keys = centres.map { centre ->
            keyLayers[2].apply(relu(keyLayers[1].apply(relu(keyLayers[0].apply(centred(centre))))))
        }
        return x.mapIndexed { t, vector -> scores(output.apply(vector), trace[t], centres, keys) }
    }

    private fun scores(out: FloatArray, point: Point, centres: List<Point>, keys: List<FloatArray>): DoubleArray {
        val stiffness = ln1p(exp(out[sizes.query].toDouble()))
        val result = DoubleArray(centres.size + 1)
        result[0] = out[sizes.query + 1].toDouble()
        for (k in centres.indices) {
            var dot = 0.0
            for (i in 0 until sizes.query) dot += out[i] * keys[k][i]
            result[k + 1] = dot / sqrt(sizes.query.toDouble()) - stiffness * GlideGeometry.squaredToSegment(point, centres[k], centres[k])
        }
        val top = result.max()
        val total = top + ln(result.sumOf { exp(it - top) })
        for (i in result.indices) result[i] -= total
        return result
    }

    companion object {
        private const val MAGIC = "NGGM1"
        private const val MAX_SIZE = 4096
        private const val FEATURES = 5
        private const val EXTRA_OUTPUTS = 2
        private const val KEY_LAYERS = 3
        private const val CENTRE_X = 5.0
        private const val CENTRE_Y = 1.8
        private const val UNIT = 2.5
        private const val SMALLEST_STEP = 1e-6

        private fun relu(v: FloatArray): FloatArray = v.also { for (i in it.indices) if (it[i] < 0f) it[i] = 0f }

        private fun centred(p: Point) = floatArrayOf(((p.x - CENTRE_X) / UNIT).toFloat(), ((p.y - CENTRE_Y) / UNIT).toFloat())

        /** Mêmes entrées que `features` dans `train.py` : position centrée, direction, longueur du tracé. */
        internal fun features(trace: List<Point>): List<FloatArray> {
            val length = ln1p((1 until trace.size).sumOf { GlideGeometry.distance(trace[it - 1], trace[it]) }).toFloat()
            return trace.mapIndexed { t, p ->
                val from = if (t == trace.lastIndex) trace[t - 1] else p
                val to = if (t == trace.lastIndex) p else trace[t + 1]
                val size = GlideGeometry.distance(from, to).coerceAtLeast(SMALLEST_STEP)
                centred(p) + floatArrayOf(((to.x - from.x) / size).toFloat(), ((to.y - from.y) / size).toFloat(), length)
            }
        }

        /** @throws AnalysisException si [bytes] n'est pas un modèle valide. */
        fun load(bytes: ByteArray): GlideNetwork {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            try {
                val magic = ByteArray(MAGIC.length).also { buffer.get(it) }
                if (String(magic, Charsets.US_ASCII) != MAGIC) throw invalid("en-tête inconnu")
                val sizes = Sizes(size(buffer), size(buffer), size(buffer), size(buffer), size(buffer), size(buffer))
                if (sizes.features != FEATURES) throw invalid("${sizes.features} entrées au lieu de $FEATURES")
                if (sizes.kernel % 2 == 0) throw invalid("noyau pair (${sizes.kernel})")
                val dilations = List(size(buffer)) { size(buffer) }
                val input = layer(buffer, sizes.width, sizes.features)
                val blocks = dilations.map { dilation ->
                    val depth = matrix(buffer, sizes.width, sizes.kernel)
                    val depthBias = floats(buffer, sizes.width)
                    val up = layer(buffer, sizes.hidden, sizes.width)
                    Block(dilation, List(sizes.width, depth::row), depthBias, up, layer(buffer, sizes.width, sizes.hidden))
                }
                val output = layer(buffer, sizes.query + EXTRA_OUTPUTS, sizes.width)
                val keyLayers = List(KEY_LAYERS) { i ->
                    layer(buffer, if (i == KEY_LAYERS - 1) sizes.query else sizes.keyHidden, if (i == 0) 2 else sizes.keyHidden)
                }
                if (buffer.hasRemaining()) throw invalid("octets en trop")
                return GlideNetwork(sizes, input, blocks, output, keyLayers)
            } catch (e: BufferUnderflowException) {
                throw invalid("fichier tronqué").apply { initCause(e) }
            }
        }

        private fun invalid(reason: String) = AnalysisException("Modèle de glissement invalide : $reason.")

        private fun size(buffer: ByteBuffer): Int = buffer.int.also { if (it !in 1..MAX_SIZE) throw invalid("taille $it") }

        private fun floats(buffer: ByteBuffer, count: Int) = FloatArray(count) { buffer.float }

        private fun matrix(buffer: ByteBuffer, rows: Int, cols: Int): QuantizedMatrix {
            val foundRows = buffer.int
            val foundCols = buffer.int
            if (foundRows != rows || foundCols != cols) throw invalid("matrice $foundRows × $foundCols au lieu de $rows × $cols")
            val scales = floats(buffer, rows)
            if (rows * cols > buffer.remaining()) throw invalid("fichier tronqué")
            return QuantizedMatrix(rows, cols, scales, ByteArray(rows * cols).also { buffer.get(it) })
        }

        private fun layer(buffer: ByteBuffer, rows: Int, cols: Int) = Layer(matrix(buffer, rows, cols), floats(buffer, rows))
    }
}
