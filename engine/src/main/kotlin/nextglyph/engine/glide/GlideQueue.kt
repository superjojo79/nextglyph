package nextglyph.engine.glide

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * Un calcul en attente au plus, fait sur [worker] et appliqué sur le fil de saisie : [deliver] y poste l'application.
 * Avant toute autre action, [flush] l'applique tout de suite, pour que l'ordre du texte reste celui des gestes.
 *
 * Toutes les méthodes s'appellent depuis le fil de saisie.
 */
class GlideQueue(private val worker: Executor, private val deliver: (() -> Unit) -> Unit) {

    private class Pending<T>(private val apply: (T?) -> Unit) {
        val done = CountDownLatch(1)

        /** Vrai si plus personne n'attend le résultat : un calcul pas encore commencé est inutile. */
        @Volatile
        var abandoned = false

        @Volatile
        var result: T? = null

        fun complete(finished: Boolean) = apply(if (finished) result else null)
    }

    private var pending: Pending<*>? = null

    /**
     * Lance [compute] ; [apply] reçoit son résultat, ou `null` s'il a échoué. Un calcul déjà en attente est d'abord
     * appliqué ([flush]).
     */
    fun <T> submit(compute: () -> T, apply: (T?) -> Unit) {
        flush()
        val task = Pending(apply)
        pending = task
        try {
            worker.execute {
                try {
                    if (!task.abandoned) task.result = compute()
                } catch (_: Exception) {
                    // Le calcul en échec vaut « aucun résultat » ; le texte du tracé n'est pas journalisé.
                } catch (_: OutOfMemoryError) {
                    // Idem : le clavier survit à un décodage trop gourmand.
                } finally {
                    task.done.countDown()
                    deliver { if (pending === task) finish(task, true) }
                }
            }
        } catch (_: RejectedExecutionException) {
            finish(task, false)
        }
    }

    /**
     * Attend le calcul en cours, au plus [timeoutMs] millisecondes, et l'applique tout de suite, une seule fois ; délai
     * dépassé : `apply(null)`, et le résultat tardif est ignoré.
     */
    fun flush(timeoutMs: Long = DEFAULT_TIMEOUT_MS) {
        val task = pending ?: return
        val finished = try {
            task.done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        finish(task, finished)
    }

    /** Oublie le calcul en attente, sans rien appliquer. */
    fun cancel() {
        pending?.abandoned = true
        pending = null
    }

    private fun finish(task: Pending<*>, finished: Boolean) {
        pending = null
        task.abandoned = true
        task.complete(finished)
    }

    companion object {
        /** Délai d'attente par défaut sur le fil de saisie. */
        const val DEFAULT_TIMEOUT_MS: Long = 1_000L
    }
}
