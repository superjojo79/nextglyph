package nextglyph.engine.glide

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

class GlideQueueTest {

    private val work = ArrayDeque<Runnable>()
    private val delivered = ArrayDeque<() -> Unit>()
    private val applied = mutableListOf<String?>()
    private val queue = GlideQueue({ work.addLast(it) }) { delivered.addLast(it) }

    private fun submit(value: String) = queue.submit({ value }) { applied += it }

    private fun compute() {
        while (work.isNotEmpty()) work.removeFirst().run()
    }

    private fun deliver() {
        while (delivered.isNotEmpty()) delivered.removeFirst()()
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le résultat est appliqué à sa livraison, pas avant`() {
            submit("un")
            compute()
            assertThat(applied).isEmpty()

            deliver()

            assertThat(applied).containsExactly("un")
        }

        @Test
        fun `flush applique tout de suite, une seule fois`() {
            submit("un")
            compute()

            queue.flush()
            queue.flush()
            deliver()

            assertThat(applied).containsExactly("un")
        }

        @Test
        fun `un calcul abandonné avant son départ n'est pas fait`() {
            var computed = 0
            val count = { ++computed }
            queue.submit(count) {}
            queue.cancel()
            queue.submit(count) {}
            queue.flush(0)

            compute()

            assertThat(computed).isZero()
        }

        @Test
        fun `flush attend un calcul en cours sur un autre fil`() {
            val pool = Executors.newSingleThreadExecutor()
            try {
                val threaded = GlideQueue(pool) { delivered.addLast(it) }
                threaded.submit({
                    Thread.sleep(50)
                    "lent"
                }) { applied += it }

                threaded.flush(10_000)

                assertThat(applied).containsExactly("lent")
            } finally {
                pool.shutdown()
            }
        }

        @Test
        fun `un nouveau calcul applique d'abord le précédent, dans l'ordre`() {
            val direct = GlideQueue(Executor { it.run() }) { delivered.addLast(it) }
            direct.submit({ "un" }) { applied += it }
            direct.submit({ "deux" }) { applied += it }

            deliver()

            assertThat(applied).containsExactly("un", "deux")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un calcul en échec donne null`() {
            queue.submit<String>({ error("panne") }) { applied += it }
            compute()
            deliver()
            queue.submit<String>({ throw OutOfMemoryError() }) { applied += it }
            compute()
            deliver()

            assertThat(applied).containsExactly(null, null)
        }

        @Test
        fun `un fil arrêté donne null tout de suite`() {
            val closed = GlideQueue({ throw RejectedExecutionException() }) { delivered.addLast(it) }

            closed.submit({ "un" }) { applied += it }
            closed.flush()

            assertThat(applied).containsExactly(null as String?)
        }

        @Test
        fun `un délai dépassé donne null et le résultat tardif est ignoré`() {
            submit("tard")

            queue.flush(1)
            compute()
            deliver()

            assertThat(applied).containsExactly(null as String?)
        }

        @Test
        fun `une attente interrompue donne null et garde l'interruption`() {
            submit("un")
            Thread.currentThread().interrupt()

            queue.flush()

            assertThat(Thread.interrupted()).isTrue()
            assertThat(applied).containsExactly(null as String?)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `annuler oublie sans appliquer`() {
            submit("un")
            queue.cancel()
            compute()
            deliver()
            queue.flush()

            assertThat(applied).isEmpty()
        }

        @Test
        fun `flush sans calcul ne fait rien, même avec un délai nul`() {
            queue.flush(0)

            assertThat(applied).isEmpty()
        }

        @Test
        fun `la livraison d'un ancien calcul ne touche pas le suivant`() {
            submit("un")
            compute()
            queue.cancel()
            submit("deux")

            deliver()
            assertThat(applied).isEmpty()

            compute()
            deliver()
            assertThat(applied).containsExactly("deux")
        }
    }
}
