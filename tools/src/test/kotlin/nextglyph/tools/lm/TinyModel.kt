package nextglyph.tools.lm

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Écrit un modèle `.nglm` minuscule pour les tests. */
internal object TinyModelWriter {
    private val vocabulary = listOf("<s>", "<unk>", "<num>", "a", "b_", "a_", "ab_")

    private fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    private fun ByteArrayOutputStream.ints(vararg values: Int) = values.forEach { write(le(4).putInt(it).array()) }

    private fun ByteArrayOutputStream.matrix(rows: Int, cols: Int, value: (Int, Int) -> Int = { _, _ -> 0 }) {
        ints(rows, cols)
        repeat(rows) { write(le(4).putFloat(1f).array()) }
        for (r in 0 until rows) for (c in 0 until cols) write(value(r, c))
    }

    /** Modèle minuscule dont les poids sont nuls, sauf le biais de sortie : la prédiction ne dépend que de lui. */
    internal fun file(bias: IntArray = IntArray(7), magic: String = "NGLM1", embed: Int = 2, merge: Pair<Int, Int> = 3 to 4): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(magic.toByteArray())
        out.ints(vocabulary.size, embed, 3, 1)
        for (symbol in vocabulary) {
            val raw = symbol.toByteArray()
            out.write(raw.size)
            out.write(0)
            out.write(raw)
        }
        out.ints(merge.first, merge.second)
        out.matrix(vocabulary.size, 2)
        out.matrix(12, 2)
        out.matrix(12, 3)
        out.matrix(1, 12)
        out.matrix(2, 3)
        out.matrix(1, 2)
        out.matrix(1, vocabulary.size) { _, c -> bias[c] }
        return out.toByteArray()
    }
}

internal fun tinyModel(bias: IntArray = IntArray(7), magic: String = "NGLM1", embed: Int = 2, merge: Pair<Int, Int> = 3 to 4): ByteArray =
    TinyModelWriter.file(bias, magic, embed, merge)

/** Modèle à poids non nuls et sa référence en double précision, pour vérifier le calcul du LSTM. */
internal class RichModel(seed: Long = 7L) {
    val vocabulary = listOf("<s>", "<unk>", "<num>", "a", "b_", "a_", "ab_")
    val embed = 6
    val hidden = 5
    private val random = java.util.Random(seed)

    class Mat(val rows: Int, val cols: Int, random: java.util.Random) {
        val scales = FloatArray(rows) { 0.01f + random.nextFloat() * 0.05f }
        val values = ByteArray(rows * cols) { (random.nextInt(255) - 127).toByte() }
        fun at(r: Int, c: Int) = values[r * cols + c] * scales[r].toDouble()
    }

    private fun mat(rows: Int, cols: Int) = Mat(rows, cols, random)
    val embedding = mat(vocabulary.size, embed)
    val input = mat(4 * hidden, embed)
    val recurrent = mat(4 * hidden, hidden)
    val gateBias = mat(1, 4 * hidden)
    val projection = mat(embed, hidden)
    val projectionBias = mat(1, embed)
    val outputBias = mat(1, vocabulary.size)

    private fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    fun bytes(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("NGLM1".toByteArray())
        for (v in intArrayOf(vocabulary.size, embed, hidden, 1)) out.write(le(4).putInt(v).array())
        for (symbol in vocabulary) {
            val raw = symbol.toByteArray()
            out.write(raw.size)
            out.write(0)
            out.write(raw)
        }
        out.write(le(8).putInt(3).putInt(4).array())
        for (m in listOf(embedding, input, recurrent, gateBias, projection, projectionBias, outputBias)) {
            out.write(le(8).putInt(m.rows).putInt(m.cols).array())
            for (s in m.scales) out.write(le(4).putFloat(s).array())
            out.write(m.values)
        }
        return out.toByteArray()
    }

    /** Log-probabilités du sous-mot suivant après la suite [tokens] (après `<s>`). */
    fun reference(tokens: List<Int>): DoubleArray {
        var h = DoubleArray(hidden)
        var c = DoubleArray(hidden)
        var logProbs = DoubleArray(0)
        for (token in listOf(0) + tokens) {
            val gates = DoubleArray(4 * hidden) { g ->
                var s = gateBias.at(0, g)
                for (k in 0 until embed) s += input.at(g, k) * embedding.at(token, k)
                for (k in 0 until hidden) s += recurrent.at(g, k) * h[k]
                s
            }
            fun sig(x: Double) = 1 / (1 + Math.exp(-x))
            val nc = DoubleArray(hidden) { sig(gates[hidden + it]) * c[it] + sig(gates[it]) * Math.tanh(gates[2 * hidden + it]) }
            val nh = DoubleArray(hidden) { sig(gates[3 * hidden + it]) * Math.tanh(nc[it]) }
            h = nh
            c = nc
            val projected = DoubleArray(embed) { e -> projectionBias.at(0, e) + (0 until hidden).sumOf { projection.at(e, it) * h[it] } }
            val logits = DoubleArray(vocabulary.size) { v -> outputBias.at(0, v) + (0 until embed).sumOf { embedding.at(v, it) * projected[it] } }
            val max = logits.max()
            val norm = max + Math.log(logits.sumOf { Math.exp(it - max) })
            logProbs = DoubleArray(logits.size) { logits[it] - norm }
        }
        return logProbs
    }
}
