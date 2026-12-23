package nextglyph.engine.lm

import java.nio.ByteBuffer
import nextglyph.engine.lexicon.LexiconLanguage
import java.nio.ByteOrder

/** Fichier de modèle `.nglm` illisible. */
class NeuralLmFormatException(message: String) : RuntimeException("Modèle neuronal invalide : $message.")

/** Matrice `rows × cols` en int8 avec une échelle par ligne. */
class QuantizedMatrix(val rows: Int, val cols: Int, private val scales: FloatArray, private val values: ByteArray) {
    /** Ajoute à `out[row]` le produit de la ligne `row` de la matrice par [vector]. */
    fun addTimes(vector: FloatArray, out: FloatArray) {
        val blocks = cols - cols % UNROLL
        for (row in 0 until rows) {
            val base = row * cols
            // Quatre cumuls indépendants : la boucle n'attend plus le résultat de l'addition précédente.
            var s0 = 0f
            var s1 = 0f
            var s2 = 0f
            var s3 = 0f
            var col = 0
            while (col < blocks) {
                s0 += values[base + col] * vector[col]
                s1 += values[base + col + 1] * vector[col + 1]
                s2 += values[base + col + 2] * vector[col + 2]
                s3 += values[base + col + 3] * vector[col + 3]
                col += UNROLL
            }
            while (col < cols) {
                s0 += values[base + col] * vector[col]
                col++
            }
            out[row] += (s0 + s1 + s2 + s3) * scales[row]
        }
    }

    private companion object {
        const val UNROLL = 4
    }

    /** Ligne [row] dé-quantifiée. */
    fun row(row: Int): FloatArray = FloatArray(cols) { values[row * cols + it] * scales[row] }
}

/** Découpage d'un mot en sous-mots (BPE), identique à `tools/lm/bpe.py`. */
class BpeEncoder(private val vocabulary: List<String>, merges: List<Pair<Int, Int>>) {
    private val ids: Map<String, Int> = vocabulary.withIndex().associate { it.value to it.index }
    private val ranks: Map<Pair<String, String>, Int> =
        merges.withIndex().associate { (rank, pair) -> (vocabulary[pair.first] to vocabulary[pair.second]) to rank }

    fun encode(word: String): IntArray {
        require(word.isNotEmpty()) { "Le mot à découper est vide." }
        if (word == NUMBER_TOKEN) return intArrayOf(NUMBER)
        // Aucun cache : les mots tapés ne doivent pas rester en mémoire (§9). Un mot démesuré n'est pas découpé.
        return if (word.length > MAX_WORD) intArrayOf(UNKNOWN) else split(word)
    }

    private fun split(word: String): IntArray {
        // Points de code Unicode, comme `list(word)` de bpe.py (pas des unités UTF-16).
        val symbols = word.codePoints().toArray().map { String(Character.toChars(it)) }.toMutableList()
        symbols[symbols.lastIndex] = symbols.last() + END
        while (symbols.size > 1) {
            var best = -1
            var bestRank = Int.MAX_VALUE
            for (i in 0 until symbols.size - 1) {
                val rank = ranks[symbols[i] to symbols[i + 1]] ?: continue
                if (rank < bestRank) {
                    best = i
                    bestRank = rank
                }
            }
            if (best < 0) break
            symbols[best] = symbols[best] + symbols.removeAt(best + 1)
        }
        return IntArray(symbols.size) { ids[symbols[it]] ?: UNKNOWN }
    }

    companion object {
        const val START = 0
        const val UNKNOWN = 1
        const val NUMBER = 2
        const val NUMBER_TOKEN = "<num>"
        const val MAX_WORD = 48
        private const val END = "_"
    }
}

/** État après une suite de sous-mots : mémoire du LSTM et log-probabilités du sous-mot suivant. */
class LmState(internal val hidden: FloatArray, internal val cell: FloatArray, val logProbs: FloatArray)

/**
 * Modèle de langage à une couche LSTM, plongements d'entrée et de sortie partagés, poids int8.
 * Inférence en Kotlin pur, sans bibliothèque native (voir `tools/lm/train.py` pour le format).
 */
class NeuralLm private constructor(
    /** Langue apprise, qui fixe le découpage en mots ([LmWords]) : le fichier ne la porte pas. */
    val language: String,
    val encoder: BpeEncoder,
    private val embedding: QuantizedMatrix,
    private val input: QuantizedMatrix,
    private val recurrent: QuantizedMatrix,
    private val gateBias: FloatArray,
    private val projection: QuantizedMatrix,
    private val projectionBias: FloatArray,
    private val outputBias: FloatArray,
) {
    private val hiddenSize = recurrent.cols

    /** État au début d'une phrase. */
    fun start(): LmState = step(FloatArray(hiddenSize), FloatArray(hiddenSize), BpeEncoder.START)

    /** État après le sous-mot [token]. */
    fun advance(state: LmState, token: Int): LmState = step(state.hidden, state.cell, token)

    private fun step(hidden: FloatArray, cell: FloatArray, token: Int): LmState {
        val gates = gateBias.copyOf()
        input.addTimes(embedding.row(token), gates)
        recurrent.addTimes(hidden, gates)
        val newHidden = FloatArray(hiddenSize)
        val newCell = FloatArray(hiddenSize)
        // Ordre de PyTorch : porte d'entrée, d'oubli, candidat, porte de sortie.
        for (i in 0 until hiddenSize) {
            val keep = sigmoid(gates[hiddenSize + i]) * cell[i]
            newCell[i] = keep + sigmoid(gates[i]) * kotlin.math.tanh(gates[2 * hiddenSize + i])
            newHidden[i] = sigmoid(gates[3 * hiddenSize + i]) * kotlin.math.tanh(newCell[i])
        }
        val projected = projectionBias.copyOf()
        projection.addTimes(newHidden, projected)
        val logits = outputBias.copyOf()
        embedding.addTimes(projected, logits)
        return LmState(newHidden, newCell, logSoftmax(logits))
    }

    companion object {
        private const val MAGIC = "NGLM1"
        private const val MAX_SIZE = 1 shl 16

        fun load(bytes: ByteArray, language: String = LexiconLanguage.FRENCH): NeuralLm {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            try {
                val magic = ByteArray(MAGIC.length).also { buffer.get(it) }
                if (String(magic, Charsets.US_ASCII) != MAGIC) throw NeuralLmFormatException("en-tête inconnu")
                val vocabularySize = size(buffer.int, "vocabulaire")
                // Les identifiants réservés (début, inconnu, nombre) doivent exister.
                if (vocabularySize <= BpeEncoder.NUMBER) throw NeuralLmFormatException("vocabulaire trop petit ($vocabularySize)")
                val embed = size(buffer.int, "plongement")
                val hidden = size(buffer.int, "couche cachée")
                val mergeCount = buffer.int
                if (mergeCount !in 0..vocabularySize) throw NeuralLmFormatException("nombre de fusions $mergeCount")
                val vocabulary = List(vocabularySize) {
                    val raw = ByteArray(buffer.short.toInt() and 0xFFFF).also { b -> buffer.get(b) }
                    String(raw, Charsets.UTF_8)
                }
                val merges = List(mergeCount) {
                    val pair = buffer.int to buffer.int
                    if (pair.first !in 0 until vocabularySize || pair.second !in 0 until vocabularySize) {
                        throw NeuralLmFormatException("fusion hors vocabulaire")
                    }
                    pair
                }
                val embedding = matrix(buffer, vocabularySize, embed)
                val input = matrix(buffer, 4 * hidden, embed)
                val recurrent = matrix(buffer, 4 * hidden, hidden)
                val gateBias = matrix(buffer, 1, 4 * hidden).row(0)
                val projection = matrix(buffer, embed, hidden)
                val projectionBias = matrix(buffer, 1, embed).row(0)
                val outputBias = matrix(buffer, 1, vocabularySize).row(0)
                if (buffer.hasRemaining()) throw NeuralLmFormatException("octets en trop")
                val encoder = BpeEncoder(vocabulary, merges)
                return NeuralLm(language, encoder, embedding, input, recurrent, gateBias, projection, projectionBias, outputBias)
            } catch (e: java.nio.BufferUnderflowException) {
                throw NeuralLmFormatException("fichier tronqué").apply { initCause(e) }
            }
        }

        private fun size(value: Int, name: String): Int {
            if (value !in 1..MAX_SIZE) throw NeuralLmFormatException("taille de $name $value")
            return value
        }

        private fun matrix(buffer: ByteBuffer, rows: Int, cols: Int): QuantizedMatrix {
            val foundRows = buffer.int
            val foundCols = buffer.int
            if (foundRows != rows || foundCols != cols) {
                throw NeuralLmFormatException("matrice $foundRows × $foundCols au lieu de $rows × $cols")
            }
            if (rows * 4L + rows.toLong() * cols > buffer.remaining()) throw NeuralLmFormatException("fichier tronqué")
            val scales = FloatArray(rows) { buffer.float }
            val values = ByteArray(rows * cols).also { buffer.get(it) }
            return QuantizedMatrix(rows, cols, scales, values)
        }

        private fun sigmoid(x: Float): Float = 1f / (1f + kotlin.math.exp(-x))

        private fun logSoftmax(logits: FloatArray): FloatArray {
            var max = Float.NEGATIVE_INFINITY
            for (v in logits) if (v > max) max = v
            var sum = 0.0
            for (v in logits) sum += kotlin.math.exp((v - max).toDouble())
            val shift = max + kotlin.math.ln(sum).toFloat()
            for (i in logits.indices) logits[i] -= shift
            return logits
        }
    }
}

/**
 * Log-probabilités de mots après un contexte de phrase. Les états sont mis en cache par suite de
 * sous-mots : une instance par phrase et par fil d'exécution.
 */
class SentenceScorer(private val model: NeuralLm, context: List<String> = emptyList()) {
    private var state = model.start()
    private val cache = HashMap<List<Int>, LmState>()

    init {
        context.forEach(::append)
    }

    /** `ln P(mots | contexte)`, somme sur les sous-mots de la suite. */
    fun logProb(vararg words: String): Double {
        require(words.isNotEmpty()) { "Aucun mot à évaluer." }
        var current = state
        var total = 0.0
        var path = emptyList<Int>()
        val tokens = words.flatMap { model.encoder.encode(it).asList() }
        for ((i, token) in tokens.withIndex()) {
            total += current.logProbs[token]
            if (i < tokens.lastIndex) {
                val previous = current
                path = path + token
                current = cache.getOrPut(path) { model.advance(previous, token) }
            }
        }
        return total
    }

    /** Ajoute [word] au contexte. */
    fun append(word: String) {
        for (token in model.encoder.encode(word)) state = model.advance(state, token)
        cache.clear()
    }
}
