package nextglyph.engine.lm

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
 * @param compute reclassement des candidats après le contexte donné ; appelé sur [worker].
 */
class BackgroundRanker(
    private val worker: Executor,
    private val deliver: (() -> Unit) -> Unit,
    private val compute: (context: String, candidates: List<Candidate>) -> List<Candidate>,
) {
    private data class Request(val context: String, val candidates: List<Candidate>)

    /** Prévenu, sur le fil de saisie, quand l'avis attendu est disponible. */
    var onReady: () -> Unit = {}

    @Volatile
    private var wanted: Request? = null
    private var answered: Pair<Request, List<Candidate>>? = null

    /** Avis pour le mot qui suit [context]. */
    fun forContext(context: String): CandidateRanker = CandidateRanker { candidates ->
        val request = Request(context, candidates)
        answered?.takeIf { it.first == request }?.second ?: run {
            if (wanted != request) {
                wanted = request
                worker.execute { work(request) }
            }
            null
        }
    }

    /** Oublie tout (changement de champ). */
    fun clear() {
        wanted = null
        answered = null
    }

    private fun work(request: Request) {
        // Une frappe plus récente rend ce calcul inutile.
        if (wanted !== request) return
        // Un modèle en échec ne doit jamais arrêter le clavier : le moteur décide alors seul.
        val result = runCatching { compute(request.context, request.candidates) }.getOrNull() ?: return
        deliver {
            if (wanted === request) {
                answered = request to result
                onReady()
            }
        }
    }

    companion object {
        /** Reclasseur neuronal en arrière-plan avec le modèle [model]. */
        fun neural(model: NeuralLm, worker: Executor, deliver: (() -> Unit) -> Unit): BackgroundRanker =
            BackgroundRanker(worker, deliver) { context, candidates -> NeuralReranker(model, context).rerank(candidates) }
    }
}
