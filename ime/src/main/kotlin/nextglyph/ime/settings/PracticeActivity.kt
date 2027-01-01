package nextglyph.ime.settings

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ActionMode
import android.view.FocusFinder
import android.view.Gravity
import android.view.KeyEvent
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
import nextglyph.engine.lexicon.EnglishVariant
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.training.HardwareKeyVerdict
import nextglyph.engine.training.HardwareKeyboard
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.TrainingSentence
import nextglyph.engine.training.TrainingSentences
import nextglyph.engine.training.screen.ExtremeBlock
import nextglyph.engine.training.screen.PracticeRules
import nextglyph.ime.AppServices
import nextglyph.ime.R
import nextglyph.ime.SystemLocales
import java.io.IOException
import kotlin.math.max

/**
 * Socle des écrans où l'on recopie une phrase avec le vrai clavier NextGlyph : l'entraînement (#107) et les jeux
 * (#108 et suivants). Le champ demande sa disposition par ses options privées ([TrainingFieldOptions]), refuse tout
 * texte qui ne vient pas de NextGlyph dans cette disposition, et n'accepte ni collage, ni remplissage automatique, ni
 * frappe d'un clavier physique.
 */
abstract class PracticeActivity : Activity() {

    /** Ce que le champ fait de la frappe : chaque écran mesure à sa façon. */
    protected class Typing(
        val options: TrainingFieldOptions,
        /** Texte déjà mesuré, pour remplir le champ. */
        val text: () -> String,
        /** Mesure le nouveau contenu et donne le message à afficher sous le champ, ou `null`. */
        val onText: (String) -> Int?,
        val bulkInserted: () -> Boolean,
        /** Oublie la phrase en cours. */
        val restart: () -> Unit,
        /** Touche Entrée. */
        val submit: () -> Unit,
        /** Lu après chaque mesure : vrai si le champ doit reprendre [text] (un mot est parti ou a été refusé, #109). */
        val consumed: () -> Boolean = { false },
        /** Message quand le clavier n'affiche pas la disposition choisie. */
        val otherLayout: Int = R.string.training_other_layout,
        /** Indication dans le champ vide. */
        val hint: Int = R.string.training_field,
    )

    protected lateinit var services: AppServices
    protected lateinit var content: LinearLayout
    protected lateinit var scroll: ScrollView

    /** Boutons hors du défilement : ils restent à l'écran, clavier ouvert. */
    protected lateinit var actions: LinearLayout

    protected val landscape: Boolean get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    protected var field: EditText? = null
        private set

    /** Bouton de départ : actif si NextGlyph est le clavier courant et si son `tag` vaut `true`. */
    protected var startButton: Button? = null

    private var status: TextView? = null
    private var keyboardNotice: TextView? = null
    private var keyboardButton: Button? = null
    private val sentences = HashMap<String, List<TrainingSentence>>()

    /** Vrai si le clavier à l'écran est déployé. */
    protected var keyboardShown = false
        private set

    /** TalkBack change la disposition affichée : l'écran est refait, et la phrase suspendue s'il le faut. */
    private val explorationListener = AccessibilityManager.TouchExplorationStateChangeListener { render() }

    /** Refait l'écran. */
    protected abstract fun render()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        services = AppServices.get(this)

        val root = buildViews()
        setContentView(root)

        // Bord à bord imposé dès Android 15 : on laisse la place aux barres système et au clavier.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
                )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                keyboardVisibility(insets.isVisible(WindowInsets.Type.ime()))
                WindowInsets.CONSUMED
            }
        } else {
            // Avant Android 11, rien ne le dit : le bas de la zone visible remonte quand le clavier est là.
            val frame = Rect()
            root.viewTreeObserver.addOnGlobalLayoutListener {
                root.getWindowVisibleDisplayFrame(frame)
                val height = root.rootView.height
                keyboardVisibility(height - frame.bottom > height * KEYBOARD_SHARE)
            }
        }
        services.learned.load()
    }

    /** Contenu défilant et boutons : en dessous en portrait, en colonne sur le côté en paysage. */
    private fun buildViews(): LinearLayout {
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        // Le champ reste à l'écran quand le clavier réduit la place.
        scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) showField()
        }
        actions = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (landscape) Gravity.CENTER_HORIZONTAL else Gravity.END
            setPadding(dp(8), 0, dp(8), 0)
        }
        // La colonne défile à son tour si un texte très agrandi la fait dépasser.
        val side = ScrollView(this)
        side.addView(actions)
        return LinearLayout(this).apply {
            val match = ViewGroup.LayoutParams.MATCH_PARENT
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            addView(scroll, if (landscape) LinearLayout.LayoutParams(0, match, 1f) else LinearLayout.LayoutParams(match, 0, 1f))
            addView(side, if (landscape) LinearLayout.LayoutParams(wrap, match) else LinearLayout.LayoutParams(match, wrap))
        }
    }

    private fun keyboardVisibility(shown: Boolean) {
        if (shown == keyboardShown) return
        keyboardShown = shown
        onKeyboardVisibility(shown)
    }

    /** Le clavier à l'écran vient d'apparaître ou de disparaître. */
    protected open fun onKeyboardVisibility(shown: Boolean) = Unit

    override fun onResume() {
        super.onResume()
        getSystemService(AccessibilityManager::class.java).addTouchExplorationStateChangeListener(explorationListener)
        refreshKeyboard()
    }

    override fun onPause() {
        getSystemService(AccessibilityManager::class.java).removeTouchExplorationStateChangeListener(explorationListener)
        super.onPause()
    }

    /** Le sélecteur de clavier est une fenêtre du système : au retour, seul le focus change. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshKeyboard()
    }

    /**
     * Vide l'écran avant de le refaire. [buttons] : montrer les boutons hors du défilement ; [typing] : une phrase se
     * tape, et en paysage, clavier ouvert, chaque ligne compte.
     */
    protected fun clearScreen(buttons: Boolean, typing: Boolean) {
        content.removeAllViews()
        actions.removeAllViews()
        field = null
        status = null
        keyboardNotice = null
        keyboardButton = null
        startButton = null
        actions.visibility = if (buttons) View.VISIBLE else View.GONE
        // Un écran a pu les mettre en colonne.
        actions.orientation = if (landscape) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val compact = typing && landscape
        actionBar?.let { if (compact) it.hide() else it.show() }
        val vertical = dp(if (compact) 4 else 16)
        content.setPadding(dp(16), vertical, dp(16), vertical)
    }

    /** La phrase à recopier. */
    protected fun sentenceView(sentence: String): TextView = TextView(this).apply {
        text = sentence
        setTextAppearance(
            if (landscape) android.R.style.TextAppearance_Material_Medium else android.R.style.TextAppearance_Material_Headline,
        )
        setPadding(0, dp(if (landscape) 2 else 8), 0, dp(if (landscape) 2 else 8))
        setTextIsSelectable(false)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }.also(content::addView)

    /**
     * Ajoute le champ de [typing] et la ligne de message, ou seulement le message [blocked] : le mode extrême n'existe
     * qu'en portrait et sans TalkBack, la phrase en cours recommencera.
     */
    protected fun typingBlock(typing: Typing, blocked: Int?) {
        if (blocked != null) {
            typing.restart()
            text(content, getString(blocked))
        } else {
            field = createField(typing).also {
                content.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        status = text(content, "").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    }

    /** Garde la place de [lines] lignes sous le champ, message ou non. */
    protected fun reserveStatusLines(lines: Int) {
        status?.minLines = lines
    }

    /** Donne le focus au champ et ouvre le clavier. */
    protected fun openKeyboard() {
        field?.requestFocus()
        field?.post { field?.let { getSystemService(InputMethodManager::class.java).showSoftInput(it, 0) } }
    }

    protected fun closeKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(scroll.windowToken, 0)
    }

    private fun createField(typing: Typing): EditText {
        // Sans le soulignement du correcteur d'Android, qui signalerait les fautes pendant la mesure. Le drapeau
        // NO_SUGGESTIONS ne convient pas : il ferait sortir le champ du mode extrême (§5.15).
        // Ni collage (menu, `Ctrl+V` d'un clavier physique), ni remplissage automatique : la mesure porte sur ce qui est tapé.
        val edit = object : EditText(this) {
            override fun isSuggestionsEnabled(): Boolean = false

            // Avant le clavier et avant le champ : ni l'un ni l'autre ne voit la touche.
            override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean =
                refusesHardwareTyping(this, event) || super.onKeyPreIme(keyCode, event)

            override fun onTextContextMenuItem(id: Int): Boolean =
                if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText || id == android.R.id.autofill) {
                    true
                } else {
                    super.onTextContextMenuItem(id)
                }
        }
        edit.hint = getString(typing.hint)
        edit.contentDescription = null
        edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        edit.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        edit.privateImeOptions = typing.options.encode()
        edit.minHeight = dp(MIN_TOUCH_DP)
        edit.isSaveEnabled = false
        edit.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        // Un texte glissé sur le champ est absorbé sans y entrer.
        edit.setOnDragListener { _, _ -> true }
        edit.isLongClickable = false
        edit.setTextIsSelectable(false)
        edit.customSelectionActionModeCallback = NoActions
        edit.customInsertionActionModeCallback = NoActions
        edit.setText(typing.text())
        edit.setSelection(edit.text.length)
        edit.addTextChangedListener(object : TextWatcher {
            private var updating = false

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable) {
                if (updating) return
                val typed = s.toString()
                val clean = typed.replace("\n", "")
                // Un autre clavier, NextGlyph pas encore prêt pour ce champ, ou une autre disposition à l'écran : rien n'est compté.
                val refused = if (clean == typing.text()) null else refusal(typing.options, typing.otherLayout)
                if (refused != null) {
                    updating = true
                    s.clear()
                    updating = false
                    typing.restart()
                    say(refused)
                    return
                }
                val message = typing.onText(clean)
                if (typing.consumed()) {
                    updating = true
                    // Vide le champ, ou n'y laisse que la lettre arrivée après le mot détruit.
                    s.replace(0, s.length, typing.text())
                    edit.setSelection(s.length)
                    updating = false
                    say(message)
                    return
                }
                if (typing.bulkInserted()) {
                    updating = true
                    s.clear()
                    updating = false
                    typing.restart()
                    say(R.string.training_bulk)
                    return
                }
                // Un message inchangé n'est pas annoncé à chaque frappe.
                if (message == null || status?.text?.toString() != getString(message)) say(message)
                if (clean != typed) {
                    updating = true
                    s.replace(0, s.length, clean)
                    updating = false
                    edit.post { if (field === edit) typing.submit() }
                }
            }
        })
        return edit
    }

    /** Applique au clavier matériel la décision de [HardwareKeyboard] ; vrai si la touche ne doit pas aller plus loin. */
    private fun refusesHardwareTyping(edit: View, event: KeyEvent): Boolean {
        val verdict = HardwareKeyboard.judge(
            virtualDevice = event.device?.isVirtual,
            system = event.isSystem,
            tab = event.keyCode == KeyEvent.KEYCODE_TAB,
            producesCharacter = event.unicodeChar != 0,
            control = event.isCtrlPressed,
            editing = event.keyCode in EDITING_KEYS,
        )
        if (verdict == HardwareKeyVerdict.PASS) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (verdict == HardwareKeyVerdict.REFUSE) {
                say(R.string.training_hardware_keyboard)
            } else {
                // Le champ multiligne d'un ancien Android écrirait une tabulation et garderait le focus.
                val direction = if (event.isShiftPressed) View.FOCUS_BACKWARD else View.FOCUS_FORWARD
                (edit.rootView as? ViewGroup)?.let { FocusFinder.getInstance().findNextFocus(it, edit, direction) }?.requestFocus()
            }
        }
        return true
    }

    /** Affiche [message] sous le champ, ou l'efface (`null`), en le gardant à l'écran. */
    protected fun say(message: Int?) {
        val view = status ?: return
        if (message == null && view.text.isEmpty()) return
        if (message == null) view.text = "" else view.setText(message)
        showField()
    }

    /** Fait défiler jusqu'au champ, et au message s'il y en a un, quand la place manque. */
    private fun showField() {
        scroll.post {
            val target = status?.takeIf { it.text.isNotEmpty() } ?: field ?: return@post
            scroll.scrollTo(0, max(0, target.bottom - scroll.height))
        }
    }

    /** Pourquoi le texte du champ ne peut pas être mesuré, ou `null` s'il le peut. */
    private fun refusal(options: TrainingFieldOptions, otherLayout: Int): Int? = when {
        services.trainingField != options -> R.string.training_inactive
        !options.disposition.isShownBy(services.trainingExtremeShown()) -> extremeBlock(options.disposition) ?: otherLayout
        else -> null
    }

    // Clavier courant.

    protected fun keyboardBlock() {
        keyboardNotice = text(content, getString(R.string.training_keyboard_not_current))
        keyboardButton = button(content, R.string.training_keyboard_choose) {
            if (isKeyboardEnabled()) {
                getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            } else {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }
    }

    protected fun refreshKeyboard() {
        if (!::content.isInitialized) return
        val current = isCurrentKeyboard()
        keyboardNotice?.visibility = if (current) View.GONE else View.VISIBLE
        keyboardButton?.visibility = if (current) View.GONE else View.VISIBLE
        keyboardButton?.setText(if (isKeyboardEnabled()) R.string.training_keyboard_choose else R.string.training_keyboard_enable)
        startButton?.let { it.isEnabled = current && it.tag == true }
    }

    protected fun isCurrentKeyboard(): Boolean =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let { ComponentName.unflattenFromString(it)?.packageName } == packageName

    private fun isKeyboardEnabled(): Boolean = KeyboardActivation.isEnabled(
        getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName },
        packageName,
    )

    // Disponibilité.

    /** Pourquoi la disposition ne peut pas être travaillée maintenant, ou `null` si elle le peut (§5.15). */
    protected fun extremeBlock(disposition: TrainingDisposition): Int? {
        val block = PracticeRules.extremeBlock(
            extreme = disposition.extremeKind != null,
            touchExploration = getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled,
            landscape = landscape,
        )
        return when (block) {
            ExtremeBlock.TALKBACK -> R.string.training_extreme_talkback
            ExtremeBlock.LANDSCAPE -> R.string.training_extreme_landscape
            null -> null
        }
    }

    /** Liste brute d'une langue, telle que le fichier d'assets : « Mots dictés », « Mots qui tombent » et la purge des records l'utilisent entière. */
    protected fun sentencesOf(language: String): List<TrainingSentence> = sentences.getOrPut(language) {
        try {
            TrainingSentences.parse(assets.open("training/$language.tsv").bufferedReader().use { it.readText() })
        } catch (e: IOException) {
            emptyList()
        }
    }

    /** Variante anglaise en cours : réglage s'il existe, sinon langues du téléphone (§10.6). */
    protected fun englishVariant(): EnglishVariant =
        services.settings.englishVariantFor(SystemLocales.tags(this))

    /**
     * Liste réellement servie par l'entraînement et la course, dans la variante anglaise du moment : en UK, les
     * phrases anglaises à graphie américaine sont écartées (§5.17). Relue à chaque séance, pour qu'un changement de
     * variante à chaud s'applique sans recharger l'écran (#143).
     */
    protected fun servedSentences(language: String): List<TrainingSentence> =
        TrainingSentences.served(sentencesOf(language), language, englishVariant())

    protected fun dispositionTitle(disposition: TrainingDisposition): Int = when (disposition) {
        TrainingDisposition.NORMAL -> R.string.heatmap_surface_normal
        TrainingDisposition.EXTREME_CLASSIC -> R.string.heatmap_surface_extreme_classic
        TrainingDisposition.EXTREME_ALPHABETIC -> R.string.heatmap_surface_extreme_alphabetic
    }

    protected fun languageName(code: String): String = when (code) {
        LexiconLanguage.FRENCH -> getString(R.string.pref_language_fr)
        LexiconLanguage.ENGLISH -> getString(R.string.pref_language_en)
        LexiconLanguage.SPANISH -> getString(R.string.pref_language_es)
        LexiconLanguage.DUTCH -> getString(R.string.pref_language_nl)
        else -> code
    }

    // Construction des vues.

    protected fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    protected fun text(root: LinearLayout, value: String): TextView = TextView(this).apply {
        text = value
        setTextAppearance(android.R.style.TextAppearance_Material_Body1)
        setPadding(0, dp(4), 0, dp(4))
    }.also(root::addView)

    protected fun heading(root: LinearLayout, value: String) {
        root.addView(
            TextView(this).apply {
                text = value
                setTextAppearance(android.R.style.TextAppearance_Material_Title)
                setPadding(0, dp(8), 0, dp(4))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
            },
        )
    }

    protected fun subtitle(root: LinearLayout, value: String): TextView = TextView(this).apply {
        text = value
        setTextAppearance(android.R.style.TextAppearance_Material_Subhead)
        setPadding(0, dp(12), 0, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
    }.also(root::addView)

    protected fun button(root: LinearLayout, title: Int, action: () -> Unit): Button = Button(this).apply {
        setText(title)
        minHeight = dp(MIN_TOUCH_DP)
        setOnClickListener { action() }
    }.also(root::addView)

    /** Choix exclusif : [options] (valeur, libellé), [selected] coché, [onChange] reçoit la valeur choisie. */
    protected fun radios(root: LinearLayout, options: List<Pair<String, String>>, selected: String, onChange: (String) -> Unit) {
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
        const val KEYBOARD_SHARE = 0.15

        /** Touches sans caractère qui modifient pourtant le texte. */
        val EDITING_KEYS = setOf(KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_UNKNOWN)
    }
}
