package nextglyph.ime.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import nextglyph.engine.shortcut.TextShortcuts
import nextglyph.ime.R
import nextglyph.ime.shortcut.ShortcutStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Écrans des raccourcis texte (issue #34, §5.14) : liste, ajout, modification, suppression, export et import d'un
 * fichier TSV par le Storage Access Framework. Tout reste sur l'appareil.
 *
 * L'activité transmet ses résultats à [onActivityResult] avec les codes [REQUEST_EXPORT] et [REQUEST_IMPORT].
 *
 * @param onChanged appelé après chaque modification (le résumé des réglages se met à jour).
 */
class ShortcutsDialogs(private val activity: Activity, private val store: ShortcutStore, private val onChanged: () -> Unit) {

    /** Liste des raccourcis : un tap en ouvre l'éditeur, « Ajouter » en crée un. */
    fun showList() {
        val all = store.shortcuts.all()
        val builder = AlertDialog.Builder(activity).setTitle(R.string.pref_section_shortcuts)
        if (all.isEmpty()) {
            builder.setMessage(R.string.shortcuts_none)
        } else {
            val labels = all.map { activity.getString(R.string.shortcut_item, it.abbreviation, preview(it.expansion)) }.toTypedArray()
            builder.setItems(labels) { _, which -> showEditor(all[which]) }
        }
        builder
            .setPositiveButton(R.string.shortcut_add) { _, _ -> showEditor(null) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Éditeur d'un raccourci ([existing]) ou d'un nouveau (`null`). */
    private fun showEditor(existing: TextShortcuts.Shortcut?) {
        val abbreviation = EditText(activity).apply {
            setHint(R.string.shortcut_abbreviation_hint)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(android.text.InputFilter.LengthFilter(TextShortcuts.MAX_ABBREVIATION))
            setText(existing?.abbreviation.orEmpty())
        }
        val expansion = EditText(activity).apply {
            setHint(R.string.shortcut_text_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            filters = arrayOf(android.text.InputFilter.LengthFilter(TextShortcuts.MAX_EXPANSION))
            setText(existing?.expansion.orEmpty())
        }
        val padding = (DIALOG_PADDING_DP * activity.resources.displayMetrics.density).toInt()
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
            addView(TextView(activity).apply { setText(R.string.shortcut_privacy_note) })
            addView(abbreviation)
            addView(expansion)
        }
        val builder = AlertDialog.Builder(activity)
            .setTitle(if (existing == null) R.string.shortcut_add else R.string.shortcut_edit)
            .setView(form)
            .setPositiveButton(R.string.shortcut_save) { _, _ -> save(existing, abbreviation.text.toString(), expansion.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null)
        if (existing != null) {
            builder.setNeutralButton(R.string.shortcut_delete) { _, _ ->
                store.remove(existing.abbreviation)
                onChanged()
            }
        }
        builder.show()
    }

    private fun save(existing: TextShortcuts.Shortcut?, abbreviation: String, expansion: String) {
        val abbr = abbreviation.trim()
        val renamed = existing != null && !existing.abbreviation.equals(abbr, ignoreCase = true)
        if (store.put(abbr, expansion)) {
            if (renamed) store.remove(existing!!.abbreviation)
            onChanged()
        } else {
            val message = if (!TextShortcuts.validAbbreviation(abbr) || !TextShortcuts.validExpansion(expansion)) {
                R.string.shortcut_invalid
            } else {
                R.string.shortcut_full
            }
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
        }
    }

    fun startExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(TSV_TYPE)
            .putExtra(Intent.EXTRA_TITLE, EXPORT_NAME)
        @Suppress("DEPRECATION")
        activity.startActivityForResult(intent, REQUEST_EXPORT)
    }

    fun startImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(TSV_TYPE, "text/plain", "text/*", "application/octet-stream"))
        @Suppress("DEPRECATION")
        activity.startActivityForResult(intent, REQUEST_IMPORT)
    }

    /** Résultat d'un export ou d'un import ; faux si [requestCode] n'est pas le nôtre. */
    fun onActivityResult(requestCode: Int, uri: Uri): Boolean {
        when (requestCode) {
            REQUEST_EXPORT -> export(uri)
            REQUEST_IMPORT -> import(uri)
            else -> return false
        }
        return true
    }

    private fun export(uri: Uri) {
        val bytes = ByteArrayOutputStream().also { store.export(it) }.toByteArray()
        Thread({
            val ok = try {
                activity.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
            } catch (e: IOException) {
                false
            }
            activity.runOnUiThread {
                Toast.makeText(activity, if (ok) R.string.shortcuts_export_done else R.string.export_failed, Toast.LENGTH_SHORT).show()
            }
        }, THREAD).start()
    }

    // Lecture bornée sur un fil d'arrière-plan (le fichier peut être distant), analyse sur le fil de l'interface.
    private fun import(uri: Uri) {
        Thread({
            val bytes = try {
                activity.contentResolver.openInputStream(uri)?.use { input ->
                    val out = ByteArrayOutputStream()
                    val chunk = ByteArray(CHUNK)
                    while (out.size() <= TextShortcuts.MAX_IMPORT_BYTES) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        out.write(chunk, 0, n)
                    }
                    out.toByteArray()
                }
            } catch (e: IOException) {
                null
            }
            activity.runOnUiThread {
                val report = bytes?.let { store.import(ByteArrayInputStream(it)) }
                val message = when {
                    report == null || report.unreadable -> activity.getString(R.string.import_failed)
                    report.unsupportedVersion -> activity.getString(R.string.import_unsupported)
                    else -> activity.resources.getQuantityString(R.plurals.shortcuts_import_done, report.imported, report.imported, report.skipped)
                }
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                onChanged()
            }
        }, THREAD).start()
    }

    private fun preview(text: String): String {
        val line = text.replace(Regex("\\s+"), " ").trim()
        return if (line.length <= PREVIEW_LENGTH) line else line.take(PREVIEW_LENGTH - 1) + "…"
    }

    companion object {
        const val REQUEST_EXPORT = 5
        const val REQUEST_IMPORT = 6
        private const val TSV_TYPE = "text/tab-separated-values"
        private const val EXPORT_NAME = "nextglyph-raccourcis.tsv"
        private const val THREAD = "nextglyph-shortcuts"
        private const val DIALOG_PADDING_DP = 20
        private const val PREVIEW_LENGTH = 40
        private const val CHUNK = 8192
    }
}
