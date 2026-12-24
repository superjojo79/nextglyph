package nextglyph.engine.glide

import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import kotlin.math.ln

/** Points bruts d'un tracé, en unités de touche, et la disposition sur laquelle il a été fait. */
class GlideTrace(val points: List<Point>, val layout: GlideLayout)

/**
 * Ce que le décodage sait du texte : [previous] est le mot précédent en minuscules (`null` s'il est inconnu), [weights]
 * le poids de chaque langue.
 */
data class GlideRequest(val previous: String?, val weights: Map<String, Double>)

/**
 * Mot lu dans un tracé.
 *
 * @property key clé du lexique ; pour une élision, elle la comprend (`l'homme`).
 * @property elision élision en tête de [key] (`l'`), ou vide.
 * @property language langue du lexique qui le propose.
 * @property score plus grand = meilleur, poids de la langue compris.
 * @property logUnigram `ln P(mot)` d'après le lexique.
 * @property keys nombre de touches tracées (lettres répétées fusionnées).
 */
data class GlideWord(
    val key: String,
    val elision: String,
    val language: String,
    val score: Double,
    val logUnigram: Double,
    val keys: Int,
)

/**
 * Lit les mots d'un tracé : le modèle appris est évalué une fois, puis chaque langue de poids non nul est décodée sur
 * son lexique, avec les bigrammes de sa langue s'ils existent. Rien du tracé n'est gardé d'un appel à l'autre ; les
 * caches des tries le sont, jusqu'à [forget]. Pas thread-safe.
 *
 * @param lexicons lexiques par code de langue.
 * @param ngrams modèles de mot suivant par code de langue.
 * @param nodeLimit nœuds de trie gardés par langue.
 */
class GlideTyper(
    private val network: GlideNetwork,
    private val lexicons: Map<String, LexiconSet>,
    private val ngrams: Map<String, NgramModel> = emptyMap(),
    private val config: GlideDecoding = GlideDecoding(),
    private val nodeLimit: Int = NODE_LIMIT,
) {
    init {
        require(nodeLimit >= 1) { "Le cache du trie garde au moins un nœud ($nodeLimit)." }
    }

    /** Codes des langues des lexiques. */
    val languages: Set<String> get() = lexicons.keys

    private val decoders = HashMap<String, GlideDecoder>()

    /**
     * Les [limit] meilleurs mots pour [trace], du meilleur au moins bon ; une même clé proposée par deux langues garde son
     * meilleur score.
     *
     * @throws IllegalArgumentException si [trace] est vide ou [limit] inférieur à 1.
     */
    fun read(trace: GlideTrace, request: GlideRequest, limit: Int = LIMIT): List<GlideWord> {
        require(limit >= 1) { "Au moins un mot est demandé ($limit)." }
        val languages = lexicons.keys.filter { (request.weights[it] ?: 0.0) > 0.0 }
        if (languages.isEmpty()) return emptyList()
        val points = GlideGeometry.resample(trace.points, config.points)
        val columns = LearnedColumns(network.logProbabilities(points, trace.layout.letterCentres), config.keyBonus)
        val best = HashMap<String, GlideWord>()
        for (language in languages) {
            val decoder = decoders.getOrPut(language) { GlideDecoder(lexicons.getValue(language), config, nodeLimit) }
            val candidates = decoder.decode(points, columns, trace.layout)
            val context = ngrams[language]?.let { GlideContext(it, config.lambda) }
            val byKey = candidates.associateBy { it.key }
            val prior = config.priorWeight * ln(request.weights.getValue(language))
            for (result in decoder.rank(candidates, request.previous, context)) {
                val candidate = byKey.getValue(result.key)
                val word = GlideWord(
                    result.key,
                    candidate.elision,
                    language,
                    result.score + prior,
                    candidate.logUnigram,
                    GlideLayout.keysOf(result.key).size,
                )
                val old = best[word.key]
                if (old == null || word.score > old.score) best[word.key] = word
            }
        }
        return best.values.sortedWith(compareByDescending<GlideWord> { it.score }.thenBy { it.key }).take(limit)
    }

    /** Vide les caches des tries. */
    fun forget() = decoders.values.forEach { it.forget() }

    companion object {
        /** Nombre de nœuds de trie gardés par langue sur le téléphone (mémoire). */
        const val NODE_LIMIT: Int = 20_000

        /** Nombre de mots rendus par défaut. */
        const val LIMIT: Int = 4

        private const val SHORT_WORD_KEYS = 2
        private val SHORT_WORD_LOG_UNIGRAM = ln(1e-3)

        /** Vrai si [word] est assez court et fréquent pour qu'un simple geste vers le haut puisse le vouloir (`de`). */
        fun isUpStrokeWord(word: GlideWord): Boolean = word.keys == SHORT_WORD_KEYS && word.logUnigram >= SHORT_WORD_LOG_UNIGRAM
    }
}
