package nextglyph.ime.shortcut

import nextglyph.engine.shortcut.TextShortcuts
import nextglyph.ime.learn.AtomicFiles
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.Executor

/**
 * Raccourcis texte de l'utilisateur (issue #34, spec §5.14) partagés par le service et l'activité de réglages (même
 * processus). Fichier à part, dans le stockage privé non sauvegardé : ce ne sont pas des données apprises, « Effacer les
 * données apprises » ne les touche pas.
 *
 * **Fils.** [shortcuts] n'est lu et modifié que sur le fil de l'interface ([main]) ; l'écriture, atomique ([AtomicFiles]),
 * se fait sur [io], dans l'ordre. Le fichier est au format texte de [TextShortcuts.export].
 *
 * **Chargement tolérant.** Fichier absent ou abîmé : ce qui a pu être lu, sinon une liste vide.
 */
class ShortcutStore(private val file: File, private val io: Executor, private val main: Executor) {

    /** Les raccourcis ; vide tant que [load] n'est pas terminé. Utilisés tels quels par la session de saisie. */
    val shortcuts = TextShortcuts()

    private var loaded = false
    private var loading = false
    private val waiting = ArrayList<() -> Unit>()

    /** Charge le fichier en arrière-plan (une seule fois) ; [onLoaded] est appelé sur le fil de l'interface. */
    fun load(onLoaded: () -> Unit = {}) {
        if (loaded) {
            onLoaded()
            return
        }
        waiting += onLoaded
        if (loading) return
        loading = true
        io.execute {
            val read = TextShortcuts()
            if (file.isFile) {
                try {
                    FileInputStream(file).use { read.import(it) }
                } catch (e: IOException) {
                    // Illisible : on repart d'une liste vide, sans journaliser de contenu.
                }
            }
            main.execute {
                // Ce qui a été ajouté pendant le chargement (réglages ouverts très vite) prime.
                for (shortcut in read.all()) if (shortcuts.all().none { it.abbreviation.equals(shortcut.abbreviation, ignoreCase = true) }) {
                    shortcuts.put(shortcut.abbreviation, shortcut.expansion)
                }
                loaded = true
                loading = false
                val callbacks = ArrayList(waiting)
                waiting.clear()
                callbacks.forEach { it() }
            }
        }
    }

    /** Ajoute ou remplace un raccourci puis enregistre. Faux (rien n'est modifié) si invalide ou liste pleine. */
    fun put(abbreviation: String, expansion: String): Boolean = shortcuts.put(abbreviation, expansion).also { if (it) save() }

    /** Retire un raccourci puis enregistre. */
    fun remove(abbreviation: String): Boolean = shortcuts.remove(abbreviation).also { if (it) save() }

    /** Retire tous les raccourcis et supprime le fichier. */
    fun clear() {
        shortcuts.clear()
        io.execute { AtomicFiles.delete(file) }
    }

    /** Importe un fichier de raccourcis puis enregistre. */
    fun import(input: java.io.InputStream): TextShortcuts.Report = shortcuts.import(input).also { if (it.imported > 0) save() }

    /** Contenu exportable (même format que le fichier). */
    fun export(out: java.io.OutputStream) = shortcuts.export(out)

    // Sérialise sur le fil de l'interface (quelques ko au plus), écrit en arrière-plan.
    private fun save() {
        val bytes = ByteArrayOutputStream().also { shortcuts.export(it) }.toByteArray()
        io.execute {
            try {
                AtomicFiles.write(file, bytes)
            } catch (e: IOException) {
                // Disque plein ou erreur d'écriture : les raccourcis restent en mémoire pour cette session.
            }
        }
    }
}
