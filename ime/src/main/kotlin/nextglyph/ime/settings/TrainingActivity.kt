package nextglyph.ime.settings

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.stats.KeyHeatmap
import nextglyph.engine.training.CalibrationWord
import nextglyph.engine.training.TrainingCalibration
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.TrainingRun
import nextglyph.engine.training.TrainingScore
import nextglyph.engine.training.TrainingSentence
import nextglyph.engine.training.TrainingSentences
import nextglyph.engine.training.TrainingTap
import nextglyph.ime.AppServices
import nextglyph.ime.R
import nextglyph.ime.view.HeatmapDescriptions
import nextglyph.ime.view.HeatmapMode
import nextglyph.ime.view.HeatmapView
import java.io.IOException
import java.text.NumberFormat

/**
 * Entraînement à la frappe (issue #107), ouvert depuis les réglages : cinq phrases recopiées avec le vrai clavier
 * NextGlyph. Le champ demande la disposition et la langue choisies par ses options privées ([TrainingFieldOptions]),
 * sans modifier les réglages ; le clavier n'y corrige, ne propose et n'apprend rien.
 *
 * Ni le texte tapé ni les frappes ne sont enregistrés : la séance vit en mémoire, et seuls ses totaux par touche et
 * par disposition sont gardés une fois les cinq phrases finies.
 */
class TrainingActivity : Activity() {

    /** Séance en cours, conservée à la rotation. [first] : rang de sa première phrase. */
    private class Session(val run: TrainingRun, val options: TrainingFieldOptions, val first: Int) {
        /** Disposition des lettres du clavier qui a servi à taper, annoncée par le service. */
        var layout: LayoutKind? = null
    }

    private class Retained(val session: Session?, val disposition: TrainingDisposition, val language: String, val done: TrainingScore?)

    private lateinit var services: AppServices
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView

    private var session: Session? = null
    private var disposition = TrainingDisposition.NORMAL
    private var language = ""
    private var done: TrainingScore? = null

    private var field: EditText? = null
    private var status: TextView? = null
    private var keyboardNotice: TextView? = null
    private var keyboardButton: Button? = null
    private var startButton: Button? = null
    private val sentences = HashMap<String, List<TrainingSentence>>()

    private val tapListener: (TrainingTap) -> Unit = { tap -> session?.run?.attempt?.onTap(tap) }

    // Dans la langue des textes de l'écran : « 0,8 % » en français.
    private val speed: NumberFormat by lazy { NumberFormat.getIntegerInstance(resources.configuration.locales[0]) }
    private val percent: NumberFormat by lazy {
        NumberFormat.getPercentInstance(resources.configuration.locales[0]).apply { maximumFractionDigits = 1 }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        services = AppServices.get(this)
        setTitle(R.string.training_title)

        @Suppress("DEPRECATION")
        val retained = lastNonConfigurationInstance as? Retained
        val active = services.settings.languages
        session = retained?.session
        disposition = retained?.disposition ?: TrainingDisposition.NORMAL
        language = retained?.language?.takeIf { it in active }
            ?: services.settings.preferredFor(resources.configuration.locales[0].toLanguageTag()).takeIf { it in active }
            ?: active.first()
        done = retained?.done

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        scroll = ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = true
            addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        setContentView(scroll)

        // Bord à bord imposé dès Android 15 : on laisse la place aux barres système et au clavier.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            scroll.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
                )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED
            }
        }
        services.learned.load()
        render()
    }

    @Deprecated("Seul moyen du cadre Android de garder un objet à la rotation sans AndroidX.")
    override fun onRetainNonConfigurationInstance(): Any = Retained(session, disposition, language, done)

    override fun onResume() {
        super.onResume()
        services.trainingTapListener = tapListener
        refreshKeyboard()
    }

    override fun onPause() {
        if (services.trainingTapListener === tapListener) services.trainingTapListener = null
        super.onPause()
    }

    /** Le sélecteur de clavier est une fenêtre du système : au retour, seul le focus change. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshKeyboard()
    }

    private fun render() {
        content.removeAllViews()
        field = null
        status = null
        keyboardNotice = null
        keyboardButton = null
        startButton = null
        val current = session
        if (current == null) renderSetup() else renderSession(current)
        refreshKeyboard()
    }

    // Choix de la séance et résultats.

    private fun renderSetup() {
        done?.let { score ->
            text(content, getString(R.string.training_done, speed.format(score.wordsPerMinute), percent.format(score.errorRate)))
                .accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        text(content, getString(R.string.training_intro))
        keyboardBlock()

        subtitle(content, R.string.training_disposition)
        radios(
            content,
            TrainingDisposition.entries.map { it.storedName to getString(dispositionTitle(it)) },
            disposition.storedName,
        ) { value ->
            disposition = TrainingDisposition.of(value) ?: disposition
            done = null
            render()
        }

        subtitle(content, R.string.training_language)
        radios(content, services.settings.languages.map { it to languageName(it) }, language) { value ->
            language = value
            render()
        }

        val blocked = extremeBlock(disposition)
        if (blocked != null) text(content, getString(blocked))
        if (!calibrates(disposition)) text(content, getString(R.string.training_no_calibration))
        val available = sentencesOf(language).isNotEmpty()
        if (!available) text(content, getString(R.string.training_no_sentences))
        startButton = button(content, R.string.training_start) { start() }.apply { tag = blocked == null && available }

        renderResults()
    }

    private fun renderResults() {
        val results = services.trainingResults(disposition)
        heading(content, getString(R.string.training_results, getString(dispositionTitle(disposition))))
        val last = results.last
        val best = results.best
        val layout = results.layout
        if (last == null || best == null || layout == null) {
            text(content, getString(R.string.training_no_result))
        } else {
            text(content, getString(R.string.training_last, speed.format(last.wordsPerMinute), percent.format(last.errorRate)))
            text(content, getString(R.string.training_best, speed.format(best.wordsPerMinute), percent.format(best.errorRate)))
            val descriptions = HeatmapDescriptions(
                text = { id, args -> getString(id, *args.toTypedArray()) },
                plural = { id, quantity, args -> resources.getQuantityString(id, quantity, *args.toTypedArray()) },
                percent = { percent.format(it) },
            )
            val map = HeatmapView(this)
            content.addView(map, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
            map.show(layout, HeatmapMode.ERRORS, results.heatmap(), null, descriptions, disposition.extremeKind?.let { ExtremeLayouts.of(it, layout) })
            text(content, getString(R.string.training_keys_legend, KeyHeatmap.MIN_TAPS_FOR_RATE))
        }
        text(content, getString(R.string.training_privacy))
    }

    private fun start() {
        val all = sentencesOf(language)
        if (all.isEmpty() || extremeBlock(disposition) != null || !isCurrentKeyboard()) return
        val first = services.trainingCursor(language) % all.size
        val run = TrainingRun(TrainingSentences.pick(all, first), SystemClock::elapsedRealtime)
        session = Session(run, TrainingFieldOptions(disposition, language, calibrates(disposition)), first)
        done = null
        render()
        scroll.scrollTo(0, 0)
    }

    // Séance.

    private fun renderSession(current: Session) {
        val run = current.run
        heading(content, getString(R.string.training_progress, run.position + 1, run.sentences.size))
        content.addView(
            TextView(this).apply {
                text = run.sentence.text
                setTextAppearance(android.R.style.TextAppearance_Material_Headline)
                setPadding(0, dp(8), 0, dp(8))
                setTextIsSelectable(false)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            },
        )
        keyboardBlock()

        val blocked = extremeBlock(current.options.disposition)
        if (blocked != null) {
            // Le mode extrême n'existe qu'en portrait et sans TalkBack : la phrase en cours recommencera.
            run.restart()
            text(content, getString(blocked))
        } else {
            field = createField(current).also {
                content.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        status = text(content, "").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        content.addView(row)
        button(row, R.string.training_quit) { quit() }
        if (blocked == null) button(row, R.string.training_validate) { validate() }
        field?.requestFocus()
        field?.post { field?.let { getSystemService(InputMethodManager::class.java).showSoftInput(it, 0) } }
    }

    private fun createField(current: Session): EditText {
        val run = current.run
        // Sans le soulignement du correcteur d'Android, qui signalerait les fautes pendant la mesure. Le drapeau
        // NO_SUGGESTIONS ne convient pas : il ferait sortir le champ du mode extrême (§5.15).
        // Ni collage (menu, `Ctrl+V` d'un clavier physique), ni remplissage automatique : la mesure porte sur ce qui est tapé.
        val edit = object : EditText(this) {
            override fun isSuggestionsEnabled(): Boolean = false

            override fun onTextContextMenuItem(id: Int): Boolean =
                if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText || id == android.R.id.autofill) {
                    true
                } else {
                    super.onTextContextMenuItem(id)
                }
        }
        edit.hint = getString(R.string.training_field)
        edit.contentDescription = null
        edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        edit.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        edit.privateImeOptions = current.options.encode()
        edit.minHeight = dp(MIN_TOUCH_DP)
        edit.isSaveEnabled = false
        edit.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        // Un texte glissé sur le champ est absorbé sans y entrer.
        edit.setOnDragListener { _, _ -> true }
        edit.isLongClickable = false
        edit.setTextIsSelectable(false)
        edit.customSelectionActionModeCallback = NoActions
        edit.customInsertionActionModeCallback = NoActions
        edit.setText(run.attempt.text)
        edit.setSelection(edit.text.length)
        edit.addTextChangedListener(object : TextWatcher {
            private var updating = false

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable) {
                if (updating) return
                val typed = s.toString()
                val clean = typed.replace("\n", "")
                if (clean != run.attempt.text && services.trainingField != current.options) {
                    // Un autre clavier, ou NextGlyph pas encore prêt pour ce champ : rien n'est compté.
                    updating = true
                    s.clear()
                    updating = false
                    run.restart()
                    status?.setText(R.string.training_inactive)
                    return
                }
                status?.text = ""
                current.layout = services.trainingLayout ?: current.layout
                run.attempt.onText(clean)
                if (run.attempt.bulkInserted) {
                    updating = true
                    s.clear()
                    updating = false
                    run.restart()
                    status?.setText(R.string.training_bulk)
                    return
                }
                // Entrée vaut « Phrase suivante ».
                if (clean != typed) {
                    updating = true
                    s.replace(0, s.length, clean)
                    updating = false
                    edit.post { if (field === edit) validate() }
                }
            }
        })
        return edit
    }

    private fun validate() {
        val current = session ?: return
        val run = current.run
        val outcome = run.validate()
        if (outcome == null) {
            status?.setText(R.string.training_empty)
            return
        }
        services.saveTrainingCursor(current.options.language, current.first + run.position)
        if (current.options.calibrate) calibrate(current.options.disposition, outcome.words)
        if (run.finished) {
            val results = services.trainingResults(current.options.disposition)
            // Relu après enregistrement : le bandeau et « Dernière séance » affichent le même arrondi.
            // Toujours connue ici : chaque phrase a été tapée avec NextGlyph, qui l'annonce avant le texte.
            val layout = current.layout
            done = if (layout != null && results.record(run.outcomes, layout)) {
                services.saveTrainingResults(current.options.disposition, results)
                services.trainingResults(current.options.disposition).last
            } else {
                null
            }
            quit()
        } else {
            render()
        }
    }

    /** Intègre la phrase au modèle spatial de sa disposition, avec un poids plafonné par touche. */
    private fun calibrate(disposition: TrainingDisposition, words: List<CalibrationWord>) {
        if (words.isEmpty()) return
        services.learned.load { data ->
            val model = disposition.extremeKind?.let(data::extremeSpatial) ?: data.spatial
            if (TrainingCalibration.apply(words, model) > 0) services.learned.saveIfChanged()
        }
    }

    private fun quit() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(scroll.windowToken, 0)
        session = null
        render()
        scroll.scrollTo(0, 0)
    }

    // Clavier courant.

    private fun keyboardBlock() {
        keyboardNotice = text(content, getString(R.string.training_keyboard_not_current))
        keyboardButton = button(content, R.string.training_keyboard_choose) {
            if (isKeyboardEnabled()) {
                getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            } else {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }
    }

    private fun refreshKeyboard() {
        if (!::content.isInitialized) return
        val current = isCurrentKeyboard()
        keyboardNotice?.visibility = if (current) View.GONE else View.VISIBLE
        keyboardButton?.visibility = if (current) View.GONE else View.VISIBLE
        keyboardButton?.setText(if (isKeyboardEnabled()) R.string.training_keyboard_choose else R.string.training_keyboard_enable)
        startButton?.let { it.isEnabled = current && it.tag == true }
    }

    private fun isCurrentKeyboard(): Boolean =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let { ComponentName.unflattenFromString(it)?.packageName } == packageName

    private fun isKeyboardEnabled(): Boolean = KeyboardActivation.isEnabled(
        getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName },
        packageName,
    )

    // Disponibilité.

    /** Pourquoi la disposition ne peut pas être travaillée maintenant, ou `null` si elle le peut (§5.15). */
    private fun extremeBlock(disposition: TrainingDisposition): Int? = when {
        disposition.extremeKind == null -> null
        getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled -> R.string.training_extreme_talkback
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE -> R.string.training_extreme_landscape
        else -> null
    }

    /** Le mode extrême suit « Apprendre mes frappes en mode extrême » ; le clavier normal apprend toujours ses zones. */
    private fun calibrates(disposition: TrainingDisposition): Boolean =
        disposition.extremeKind == null || services.settings.extremeLearning

    private fun sentencesOf(language: String): List<TrainingSentence> = sentences.getOrPut(language) {
        try {
            TrainingSentences.parse(assets.open("training/$language.tsv").bufferedReader().use { it.readText() })
        } catch (e: IOException) {
            emptyList()
        }
    }

    private fun dispositionTitle(disposition: TrainingDisposition): Int = when (disposition) {
        TrainingDisposition.NORMAL -> R.string.heatmap_surface_normal
        TrainingDisposition.EXTREME_CLASSIC -> R.string.heatmap_surface_extreme_classic
        TrainingDisposition.EXTREME_ALPHABETIC -> R.string.heatmap_surface_extreme_alphabetic
    }

    private fun languageName(code: String): String = when (code) {
        LexiconLanguage.FRENCH -> getString(R.string.pref_language_fr)
        LexiconLanguage.ENGLISH -> getString(R.string.pref_language_en)
        LexiconLanguage.SPANISH -> getString(R.string.pref_language_es)
        LexiconLanguage.DUTCH -> getString(R.string.pref_language_nl)
        else -> code
    }

    // Construction des vues.

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun text(root: LinearLayout, value: String): TextView = TextView(this).apply {
        text = value
        setTextAppearance(android.R.style.TextAppearance_Material_Body1)
        setPadding(0, dp(4), 0, dp(4))
    }.also(root::addView)

    private fun heading(root: LinearLayout, value: String) {
        root.addView(
            TextView(this).apply {
                text = value
                setTextAppearance(android.R.style.TextAppearance_Material_Title)
                setPadding(0, dp(8), 0, dp(4))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
            },
        )
    }

    private fun subtitle(root: LinearLayout, title: Int) {
        root.addView(
            TextView(this).apply {
                setText(title)
                setTextAppearance(android.R.style.TextAppearance_Material_Subhead)
                setPadding(0, dp(12), 0, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
            },
        )
    }

    private fun button(root: LinearLayout, title: Int, action: () -> Unit): Button = Button(this).apply {
        setText(title)
        minHeight = dp(MIN_TOUCH_DP)
        setOnClickListener { action() }
    }.also(root::addView)

    /** Choix exclusif : [options] (valeur, libellé), [selected] coché, [onChange] reçoit la valeur choisie. */
    private fun radios(root: LinearLayout, options: List<Pair<String, String>>, selected: String, onChange: (String) -> Unit) {
        val group = RadioGroup(this)
        for ((value, title) in options) {
            group.addView(
                RadioButton(this).apply {
                    id = View.generateViewId()
                    text = title
                    tag = value
                    minHeight = dp(MIN_TOUCH_DP)
                    isChecked = value == selected
                },
            )
        }
        group.setOnCheckedChangeListener { radio, id ->
            val value = radio.findViewById<View>(id)?.tag as? String ?: return@setOnCheckedChangeListener
            radio.post { onChange(value) }
        }
        root.addView(group)
    }

    /** Aucun menu de sélection : ni coller, ni remplacer. */
    private object NoActions : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean = false

        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean = false

        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean = false

        override fun onDestroyActionMode(mode: ActionMode?) = Unit
    }

    private companion object {
        const val MIN_TOUCH_DP = 48
    }
}
