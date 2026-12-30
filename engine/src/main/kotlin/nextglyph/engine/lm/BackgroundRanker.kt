package nextglyph.engine.lm

import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.predict.Candidate
import nextglyph.engine.predict.CandidateRanker
import java.util.concurrent.Executor

/**
 * Calcule l'avis du modèle hors du fil de saisie. Tant que l'avis n'est pas arrivé, le moteur décide seul ; à son
 * arrivée, [onReady] redemande l'affichage. L'espace insère donc toujours ce que la barre montre (§5.5) : l'avis
 * n'est rendu visible que sur le fil de saisie, juste avant ce rafraîchissement.
 *
 * Tout l'état public se manipule depuis le fil de saisie. Rien n'est gardé au-delà du dernier mot demandé.
 *
 * @param worker exécuteur **à un seul fil** pour le calcul.
 * @param deliver exécute une action sur le fil de saisie.
 * @param judge probabilités des mots après le contexte, pour le juge de la correction automatique (issue #105) ;
 *   appelé sur [worker] ; `null` : pas de juge.
 * @param compute reclassement des candidats après le contexte donné ; appelé sur [worker].
 */
class BackgroundRanker(
    private val worker: Executor,
    private val deliver: (() -> Unit) -> Unit,
    /** Efface, sur [worker], ce que [compute] et [judge] gardent du texte. */
    private val forget: () -> Unit = {},
    private val judge: ((context: String, texts: List<String>) -> List<Double>)? = null,
    private val compute: (context: String, candidates: List<Candidate>) -> List<Candidate>,
) {
    /** Prévenu, sur le fil de saisie, quand un avis attendu est disponible. */
    var onReady: () -> Unit = {}

    /** Les deux avis d'un même mot (reclassement et juge) s'attendent sans s'annuler : une file chacun. */
    private val ranking = Channel(compute)
    private val judging = judge?.let { Channel(it) }

    /** Avis pour le mot qui suit [context]. */
    fun forContext(context: String): CandidateRanker {
        // Le mot suivant ne consulte pas forcément le juge : son avis sur un mot passé n'est ni gardé ni calculé.
        judging?.keepOnly(context)
        return object : CandidateRanker {
            override fun rank(candidates: List<Candidate>): List<Candidate>? = ranking.ask(context, candidates)

            override fun contextProbabilities(texts: List<String>): List<Double>? = judging?.ask(context, texts)
        }
    }

    /** Oublie tout (changement de champ). */
    fun clear() {
        ranking.clear()
        judging?.clear()
        runCatching { worker.execute(forget) }
    }

    private inner class Channel<I, O>(private val answer: (String, I) -> O) {
        @Volatile
        private var wanted: Pair<String, I>? = null
        private var answered: Pair<Pair<String, I>, O>? = null

        fun ask(context: String, input: I): O? {
            val request = context to input
            val known = answered?.takeIf { it.first == request }
            if (known != null) {
                // Le calcul d'une demande plus récente, devenue inutile, ne doit pas remplacer cet avis.
                wanted = known.first
                return known.second
            }
            if (wanted != request) submit(request)
            return null
        }

        fun clear() {
            wanted = null
            answered = null
        }

        /** Oublie la demande et l'avis d'un autre contexte que [context]. */
        fun keepOnly(context: String) {
            if (wanted?.first != context) wanted = null
            if (answered?.first?.first != context) answered = null
        }

        private fun submit(request: Pair<String, I>) {
            wanted = request
            // Exécuteur arrêté : le moteur décide seul, et la demande sera refaite.
            if (runCatching { worker.execute { work(request) } }.isFailure) wanted = null
        }

        private fun work(request: Pair<String, I>) {
            // Une frappe plus récente rend ce calcul inutile.
            if (wanted !== request) return
            // Un modèle en échec ne doit jamais arrêter le clavier : le moteur décide alors seul.
            val result = runCatching { answer(request.first, request.second) }.getOrNull() ?: return
            deliver {
                if (wanted === request) {
                    answered = request to result
                    onReady()
                }
            }
        }
    }

    companion object {
        /** Reclasseur neuronal en arrière-plan avec le modèle [model] (voir [NeuralReranker] pour [spelling]). */
        fun neural(
            model: NeuralLm,
            worker: Executor,
            deliver: (() -> Unit) -> Unit,
            spelling: SpellingVariants? = null,
        ): BackgroundRanker {
            // Propre au fil de calcul : le contexte n'est lu qu'une fois pour toutes les lettres d'un mot.
            var last: Pair<String, NeuralReranker>? = null
            fun reranker(context: String): NeuralReranker {
                val known = last?.takeIf { it.first == context } ?: (context to NeuralReranker(model, context, spelling = spelling))
                last = known
                return known.second
            }
            return BackgroundRanker(worker, deliver, { last = null }, { context, texts -> reranker(context).contextProbabilities(texts) }) { context, candidates ->
                reranker(context).rerank(candidates)
            }
        }
    }
}
