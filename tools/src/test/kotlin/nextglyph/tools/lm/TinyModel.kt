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
