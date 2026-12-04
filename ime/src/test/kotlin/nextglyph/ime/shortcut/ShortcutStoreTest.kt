package nextglyph.ime.shortcut

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.Executor

/** Stockage des raccourcis texte (issue #34), avec des exécuteurs immédiats. */
class ShortcutStoreTest {

    @TempDir
    lateinit var dir: File

    private val now = Executor { it.run() }

    private val file get() = File(dir, "shortcuts.tsv")

    private fun store() = ShortcutStore(file, now, now)

    @Nested
    inner class HappyPath {
        @Test
        fun `un raccourci ajouté est retrouvé après rechargement`() {
            val first = store()
            first.load()
            assertThat(first.put("adr", "1 rue de la Paix\n75002 Paris")).isTrue()

            val second = store()
            second.load()

            assertThat(second.shortcuts.match("adr")?.expansion).isEqualTo("1 rue de la Paix\n75002 Paris")
        }

        @Test
        fun `un raccourci retiré disparaît du fichier`() {
            val first = store()
            first.load()
            first.put("a", "b")
            first.remove("a")

            val second = store()
            second.load()

            assertThat(second.shortcuts.isEmpty).isTrue()
        }

        @Test
        fun `effacer supprime le fichier`() {
            val first = store()
            first.load()
            first.put("a", "b")

            first.clear()

            assertThat(file.exists()).isFalse()
            assertThat(first.shortcuts.isEmpty).isTrue()
        }

        @Test
        fun `l'import ajoute et enregistre`() {
            val first = store()
            first.load()

            val report = first.import(ByteArrayInputStream("# Nextglyph raccourcis texte v1\n@@\tjean@exemple.fr\n".toByteArray()))

            assertThat(report.imported).isEqualTo(1)
            assertThat(file.readText()).contains("@@\tjean@exemple.fr")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `fichier absent - liste vide`() {
            val s = store()
            s.load()

            assertThat(s.shortcuts.isEmpty).isTrue()
        }

        @Test
        fun `fichier abîmé - lignes valides gardées, le reste ignoré`() {
            file.writeText("n'importe quoi\nok\ttexte\n")
            val s = store()
            s.load()

            assertThat(s.shortcuts.size).isEqualTo(1)
        }

        @Test
        fun `un raccourci invalide n'écrit rien`() {
            val s = store()
            s.load()

            assertThat(s.put("a b", "x")).isFalse()
            assertThat(file.exists()).isFalse()
        }

        @Test
        fun `une version inconnue est refusée sans rien modifier`() {
            val s = store()
            s.load()

            val report = s.import(ByteArrayInputStream("# Nextglyph raccourcis texte v9\na\tb\n".toByteArray()))

            assertThat(report.unsupportedVersion).isTrue()
            assertThat(s.shortcuts.isEmpty).isTrue()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le chargement n'a lieu qu'une fois et prévient tous les demandeurs`() {
            val tasks = ArrayDeque<Runnable>()
            val s = ShortcutStore(file, { tasks.addLast(it) }, now)
            var calls = 0

            s.load { calls++ }
            s.load { calls++ }
            assertThat(tasks).hasSize(1)
            tasks.removeFirst().run()

            assertThat(calls).isEqualTo(2)
        }

        @Test
        fun `un raccourci ajouté pendant le chargement est gardé`() {
            val tasks = ArrayDeque<Runnable>()
            file.writeText("# Nextglyph raccourcis texte v1\na\tdisque\n")
            val s = ShortcutStore(file, { tasks.addLast(it) }, now)
            s.load()
            s.shortcuts.put("a", "mémoire")

            tasks.removeFirst().run()

            assertThat(s.shortcuts.match("a")?.expansion).isEqualTo("mémoire")
        }

        @Test
        fun `un chargement terminé rappelle aussitôt`() {
            val s = store()
            s.load()
            var called = false

            s.load { called = true }

            assertThat(called).isTrue()
        }
    }
}
