package nextglyph.ime.view

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.HapticFeedbackConstants
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeProvider
import nextglyph.engine.adapt.AdaptationConfig
import nextglyph.engine.adapt.AdaptationMode
import nextglyph.engine.adapt.AdaptiveKeyboard
import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.adapt.DistributionSource
import nextglyph.engine.adapt.DecodedTap
import nextglyph.engine.clipboard.ClipChip
import nextglyph.engine.edit.ShiftState
import nextglyph.engine.emoji.EmojiCatalog
import nextglyph.engine.extreme.ExtremeActivation
import nextglyph.engine.extreme.ExtremeCells
import nextglyph.engine.extreme.ExtremeConfig
import nextglyph.engine.extreme.ExtremeDecoding
import nextglyph.engine.extreme.ExtremeKeyboard
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.extreme.ExtremeTapInfo
import nextglyph.engine.extreme.FreeMode
import nextglyph.engine.extreme.ProtectedLetters
import nextglyph.engine.glide.GlideGesture
import nextglyph.engine.glide.GlideTrace
import nextglyph.engine.input.DragSteps
import nextglyph.engine.input.NavKey
import nextglyph.engine.input.NavLayout
import nextglyph.engine.input.PcKey
import nextglyph.engine.input.PcLayout
import nextglyph.engine.input.PcModifier
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.layout.KeyboardMetrics
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.session.BarItem
import nextglyph.engine.session.BarMode
import nextglyph.engine.session.EnterKeyLabel
import nextglyph.engine.session.FieldKeyboard
import nextglyph.engine.session.KeyPopups
import nextglyph.engine.session.KeyboardState
import nextglyph.engine.session.PopupAction
import nextglyph.engine.session.PopupItem
import nextglyph.engine.session.SessionField
import nextglyph.engine.session.SymbolsMenu
import nextglyph.engine.predict.Prudence
import nextglyph.engine.session.TapOffset
import nextglyph.ime.settings.HapticLevel
import nextglyph.ime.R
import java.util.Locale
import kotlin.math.min

/**
 * Clavier dessiné sur Canvas : barre (bouton `>` du tiroir de fonctions, suggestions, ponctuation ou raccourcis,
 * puce `📋`, §5.4, §5.6, §9.1, §5.13) puis
 * les rangées de la disposition du champ ([FieldKeyboard] : compacte adaptée §5.2, mot de passe §7.1,
 * pavés §8) ou de sa couche `?123` (au repos). Les pavés n'ont ni barre ni couche ; le mot de passe n'a
 * pas de barre. Une couche plus courte que la disposition principale est alignée en bas (`ABC` à la place
 * de `?123`).
 *
 * - **Adaptation** : largeurs, opacités et échelles de libellé des lettres viennent d'[AdaptiveKeyboard],
 *   alimenté par la source de distributions bilingue de la session (§10.6). Gel tant qu'un doigt est posé.
 * - **Gestes** (§5.9) : glisser vers le haut sur une lettre → majuscule ; appui long → menu (accents,
 *   ponctuation rapide sur `?123`, langues sur l'espace, symboles voisins, `⇪` sur `ABC`), choix en
 *   glissant puis en levant le doigt.
 * - **Glissement** (§5.16, facultatif) : le tracé est suivi et dessiné ici, lu par le service une fois le doigt levé.
 * - **Accessibilité** (§13) : avec TalkBack, disposition au repos ; animations selon `ANIMATOR_DURATION_SCALE`.
 * - **Dessin** : aucune allocation dans [onDraw] (libellés, tailles et peintures préparés hors du dessin).
 */
class KeyboardView(context: Context) : View(context) {

    /** Événements de la vue, transmis à la session de saisie par le service. */
    interface Listener {
        /**
         * Appui validé sur [key] ; [upper] : glissé vers le haut sur une lettre ou sur l'espace ; [offset] : position de la
         * frappe par rapport à la touche au repos (lettres tapées seulement, modèle spatial §5.3).
         */
        fun onKey(key: Key, upper: Boolean, offset: TapOffset?)

        /**
         * Touche de couche `?123` tapée (les couches sont changées par la vue) : [offset] est calculé sur la disposition
         * des lettres, avant le changement ; `null` pour `ABC`, simple événement.
         */
        fun onLayerKey(key: Key, offset: TapOffset?)

        /**
         * Frappe d'une lettre du mode extrême (§5.15, issue #106), annoncée **juste avant** [onKey] : où le doigt est
         * tombé (pour la carte de frappe de la disposition) et si elle peut servir à l'apprentissage spatial
         * ([ExtremeTapInfo.informative], faux si [extremeLearning] l'est).
         */
        fun onExtremeTap(tap: ExtremeTapInfo) {}

        /**
         * Frappe d'une lettre du clavier normal, annoncée **juste avant** [onKey] quand [reportLetterTaps] est vrai
         * (champ d'entraînement, issue #107) : point ([x], [y]) dans la géométrie au repos [geometry] et lettre décodée.
         */
        fun onLetterTap(geometry: KeyboardGeometry, x: Float, y: Float, letter: Char) {}

        /** Case choisie dans un menu d'appui long. */
        fun onPopup(action: PopupAction)

        /** Tap sur la case [index] de la barre. */
        fun onBarItem(index: Int)

        /** Appui long sur la case [index] de la barre (§10.5 : supprimer un mot appris). */
        fun onBarItemLongPress(index: Int)

        /** Émoji choisi dans le panneau (§5.11). */
        fun onEmoji(emoji: String)

        /** Texte choisi dans l'historique du presse-papiers (issue #35). */
        fun onClipText(text: String)

        /** Appui long sur la puce `📋` ou sur un texte du panneau : effacer [text] (§5.13). */
        fun onClipDelete(text: String)

        /** Glisser horizontalement sur l'espace (§5.9) : déplacer le curseur de [steps] caractères (négatif : à gauche). */
        fun onCursorSteps(steps: Int)

        /** Glisser vers la gauche depuis ⌫ (§5.9) : effacer le mot précédent, une fois par pas. */
        fun onDeleteWord()

        /**
         * Glissement terminé (§5.16) : [trace] est le tracé du doigt levé, [upKey] la lettre de départ si c'est un trait vers
         * le haut, qui peut vouloir dire sa majuscule.
         */
        fun onGlide(trace: GlideTrace, upKey: Key?)
    }

    var listener: Listener? = null

    private var fieldKeyboard: FieldKeyboard = FieldKeyboard.of(SessionField.DEFAULT.profile, LayoutKind.QWERTY)
    private var enterLabel: String = EnterKeyLabel.ENTER

    /** Adaptation permise par le champ de saisie (faux : disposition au repos). */
    var adaptationAllowed: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            applyRestOnly()
            invalidate()
        }

    /** Saisie par glissement (§5.16) permise : réglage actif, modèle chargé et champ qui compose des mots. */
    var glideAllowed: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) cancelGlide()
        }

    /** Langues actives (menu de l'espace). */
    var languages: List<String> = emptyList()

    /** Mode d'adaptation (§5.2, §14) ; appliqué aussitôt. */
    var adaptationMode: AdaptationMode = AdaptationMode.CALM_REINFORCED
        set(value) {
            if (field == value) return
            field = value
            letters = createLetters()
            rebuildGeometry()
            // La case « mode suivant » du tiroir change de libellé.
            refreshDrawer()
            invalidate()
        }

    /**
     * Modèle spatial de la disposition du mode extrême affichée (§5.15, issue #106) lu par son décodeur ;
     * [TapSpatialModel.NONE] sans apprentissage.
     */
    var extremeSpatialModel: TapSpatialModel = TapSpatialModel.NONE
        set(value) {
            if (field === value) return
            field = value
            extreme?.spatialModel = value
        }

    /** Vrai si les frappes du mode extrême peuvent être apprises ([ExtremeTapInfo.informative]) ; elles sont toujours décrites à l'écouteur. */
    var extremeLearning: Boolean = false

    /** Vrai dans un champ d'entraînement du clavier normal : chaque frappe de lettre est annoncée ([Listener.onLetterTap]). */
    var reportLetterTaps: Boolean = false

    /** Cases de la géométrie au repos des frappes du mode extrême, recalculées quand la géométrie change. */
    private var extremeCells: ExtremeCells? = null

    /** Modèle spatial personnalisé (§5.3) lu par le décodeur des lettres. */
    var spatialModel: TapSpatialModel = TapSpatialModel.NONE
        set(value) {
            if (field === value) return
            field = value
            letters = createLetters()
            rebuildGeometry()
            invalidate()
        }

    /** Intensité du retour haptique à l'appui d'une touche (§14). */
    var haptics: HapticLevel = HapticLevel.MEDIUM

    /** Prudence de la validation, qui fixe ε de l'ensemble actif du mode extrême (§5.15). */
    var prudence: Prudence = Prudence.NORMAL
        set(value) {
            field = value
            extreme?.setPrudence(value, now())
        }

    /** Lettres protégées du mode extrême (§5.15) : mots appris et noms de contacts. */
    var protection: ProtectedLetters? = null
        set(value) {
            field = value
            extreme?.setProtection(value, now())
        }

    /** Marge basse réglée (§14), ajoutée aux encarts système ; appliquée aussitôt. */
    var bottomMarginDp: Int = 0
        set(value) {
            if (field == value) return
            field = value
            applyBottomPadding()
            // Nouveaux encarts demandés : la fenêtre du clavier est remesurée avec la nouvelle marge (#42).
            requestApplyInsets()
        }

    /** Encarts système du bas reçus en dernier, en pixels (§13). */
    private var systemBottomInsetsPx: List<Int> = emptyList()

    private val descriptions = KeyDescriptions { id, arg -> if (arg == null) context.getString(id) else context.getString(id, arg) }
    private val hostRef = AccessibilityHost()
    private val accessibility = KeyboardAccessibility(this, hostRef)

    private var lettersLayout: KeyboardLayout = fieldKeyboard.main
    private var symbolsLayout: KeyboardLayout? = fieldKeyboard.symbols
    private var source: DistributionSource? = null
    private var extremeSource: DistributionSource? = null
    private var contextSign: String = KeyboardState.DEFAULT_SIGN
    private var contextSigns: List<String> = KeyPopups.CONTEXT_SIGNS
    private var prefix: String? = null
    private var touchExploration = false
    private var animatorScale = 1f

    /** Mode extrême (§5.15) : `null` hors du mode (réglage, champ de prose, portrait, sans TalkBack). */
    private var extreme: ExtremeKeyboard? = null
    private var extremeRenderer: ExtremeKeyboardRenderer? = null
    private val extremeDecoding = ExtremeDecoding()
    private var free = FreeMode.MAGIC
    private var letters: AdaptiveKeyboard = createLetters()
    private var symbols: AdaptiveKeyboard? = createSymbols()
    private var symbolsShown = false

    private val keyboardLayout: KeyboardLayout get() = if (symbolsShown) symbolsLayout ?: lettersLayout else lettersLayout
    private val keyboard: AdaptiveKeyboard get() = if (symbolsShown) symbols ?: letters else letters

    private var restGeometry: KeyboardGeometry? = null
    private var displayedGeometry: KeyboardGeometry? = null

    private val density = resources.displayMetrics.density
    private var barPx = KeyboardMetrics.SUGGESTION_BAR_DP * density
    private var rowHeightPx = fieldKeyboard.rowHeightDp * density

    /** Haut de la première rangée de la couche affichée : sous la barre, couche courte alignée en bas. */
    private var layerTopPx = barPx
    private val rowGapPx = KeyboardMetrics.ROW_GAP_DP * density
    private val keyInsetPx = KEY_INSET_DP * density
    private val cornerPx = KEY_CORNER_DP * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()

    private val backgroundColor = context.getColor(R.color.keyboard_background)
    private val keyColor = context.getColor(R.color.key_background)
    private val functionKeyColor = context.getColor(R.color.key_function_background)
    private val pressedColor = context.getColor(R.color.key_pressed_background)
    private val labelColor = context.getColor(R.color.key_label)
    private val focusColor = context.getColor(R.color.key_focus_outline)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val letterTextPx = textPx(LETTER_TEXT_SP)
    private val functionTextPx = textPx(FUNCTION_TEXT_SP)
    private val smallTextPx = textPx(SMALL_TEXT_SP)
    private val enlargedText = context.resources.configuration.fontScale > 1f
    private val barTextPx = textPx(BAR_TEXT_SP)
    private val letterPaint = labelPaint(letterTextPx)
    private val functionPaint = labelPaint(functionTextPx)
    private val smallPaint = labelPaint(smallTextPx)
    private val inkBounds = Rect()
    private var cornerInkLeft = 0f
    private val barPaint = labelPaint(barTextPx)
    private val barBoldPaint = labelPaint(barTextPx).apply { typeface = Typeface.DEFAULT_BOLD }
    private val letterBaseline = baselineOffset(letterPaint)
    private val functionBaseline = baselineOffset(functionPaint)
    private val keyRect = RectF()
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = FOCUS_STROKE_DP * resources.displayMetrics.density
        color = focusColor
    }
    private val focusRect = android.graphics.Rect()
    private val glidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = GLIDE_STROKE_DP * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = focusColor
        alpha = GLIDE_ALPHA
    }

    // Libellés préparés hors du dessin : minuscules et majuscules, par rangée puis par touche.
    private var lowerLabels: Array<Array<String>> = emptyArray()
    private var upperLabels: Array<Array<String>> = emptyArray()
    private var symbolLabels: Array<Array<String>> = emptyArray()

    /** Indices des menus d'appui long (§5.1, issue #21), par rangée et touche ; `null` : pas d'indice. */
    private var mainHints: Array<Array<String?>> = emptyArray()
    private var symbolHints: Array<Array<String?>> = emptyArray()

    // État affiché, issu de la session.
    private var shift = ShiftState.OFF
    private var spaceLabel: String? = null
    private var languageLabel: String? = null
    private var barMode = BarMode.EMPTY
    private var barItems: List<BarItem?> = emptyList()
    private var barTexts: Array<String> = emptyArray()
    private var barScales: FloatArray = FloatArray(0)
    private var languageVersion = -1

    /** Touche enfoncée par identifiant de pointeur : rangée et index, −1 si aucune. */
    private val pressedRow = IntArray(MAX_POINTERS) { NONE }
    private val pressedKey = IntArray(MAX_POINTERS) { NONE }
    private val downKey = arrayOfNulls<Key>(MAX_POINTERS)
    private val downY = FloatArray(MAX_POINTERS)

    /** Gestes d'édition en cours par pointeur (§5.9) : glisser sur l'espace ou depuis ⌫. */
    private val drags = arrayOfNulls<DragSteps>(MAX_POINTERS)
    private var barPointer = NONE
    private var barPressed = NONE
    private var barLongPressed = false

    /**
     * Glissement suivi (§5.16) : le tracé, en mémoire seulement jusqu'au lever du doigt, son pointeur et son dessin.
     * [ignoredPointers] : doigts posés pendant un glissement ou dont le glissement a été abandonné ; ils ne tapent rien.
     */
    private val glide = GlideGesture()
    private val glidePath = Path()
    private var glidePointer = NONE
    private var ignoredPointers = 0

    /** Un doigt est posé sur le clavier : ce qu'il vise ne doit pas changer sous lui. */
    var isTouched = false
        private set

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        isTouched = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
        return super.dispatchTouchEvent(event)
    }

    // Tiroir `>` de la barre (issue #70) : état logique, avancement de l'animation, défilement et appui en cours.
    private var drawerOpen = false
    private var drawerItems: List<PopupItem> = emptyList()

    /** Bords gauches cumulés des cases du tiroir (une valeur de plus que de cases), relatifs au début de la rangée. */
    private var drawerLefts: FloatArray = FloatArray(1)
    private var drawerScroll = 0f
    private var drawerProgress = 0f
    private var drawerAnimating = false
    private var drawerAnimFrom = 0f
    private var drawerAnimStart = 0L
    private var drawerPointer = NONE
    private var drawerPressed = NONE
    private var drawerDownX = 0f
    private var drawerLastX = 0f
    private var drawerDragging = false

    // Bouton `>` / `<` et puce `📋` : appui suivi par pointeur, validé au relâchement.
    private var buttonPointer = NONE
    private var buttonId = NONE
    private var buttonLongPressed = false

    /** Texte visé par l'appui en cours sur la puce ou sur une case du panneau : celui que l'appui long efface. */
    private var pressedClip: String? = null
    private var panelDownX = 0f
    private var panelDownY = 0f
    private var clipChipLabel: String? = null
    private var clipChipPx = 0f

    // Menu d'appui long.
    private var popupItems: List<PopupItem> = emptyList()
    private var popupPointer = NONE
    private var popupLeft = 0f
    private var popupTop = 0f
    private var popupItemWidth = 0f
    private var popupSelected = NONE
    private var longPressPointer = NONE
    private var longPressKey: Key? = null
    private var longPressX = 0f
    private var longPressY = 0f
    private val longPress = Runnable { openPopup() }

    private val explorationListener = AccessibilityManager.TouchExplorationStateChangeListener { enabled ->
        touchExploration = enabled
        reapplyMainLayout()
        applyRestOnly()
        layoutDrawer()
        invalidate()
    }

    init {
        contentDescription = context.getString(R.string.keyboard_content_description)
        prepareLabels()
    }

    private val isPortrait: Boolean get() = resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE

    /** Disposition des lettres voulue : celle du mode extrême en portrait sans TalkBack (§5.15), sinon la principale du champ. */
    private fun wantedLayout(): KeyboardLayout {
        val extremeLayout = fieldKeyboard.extremeLayout
        return if (extremeLayout != null && ExtremeActivation.isActive(true, isPortrait, touchExploration)) extremeLayout else fieldKeyboard.main
    }

    /** Vrai si les lettres sont affichées dans la disposition du mode extrême. */
    val extremeShown: Boolean get() = lettersLayout === fieldKeyboard.extremeLayout

    /** Mode extrême effectivement actif sur la couche affichée. */
    private fun activeExtreme(): ExtremeKeyboard? = if (symbolsShown) null else extreme

    private fun createExtreme(): ExtremeKeyboard? {
        if (lettersLayout !== fieldKeyboard.extremeLayout) return null
        return ExtremeKeyboard(lettersLayout, ExtremeConfig()).also { created ->
            created.setSource(extremeSource, now())
            created.setProtection(protection, now())
            created.setPrudence(prudence, now())
            created.setFree(free, now())
            created.onPrefix(prefix, now())
            created.spatialModel = extremeSpatialModel
        }
    }

    /**
     * Le mode extrême s'applique selon l'orientation et TalkBack (§5.15) : le choix de la disposition des lettres est
     * refait quand l'un des deux change.
     */
    private fun reapplyMainLayout() {
        val wanted = wantedLayout()
        if (wanted === lettersLayout) return
        closePopup()
        cancelPendingPopup()
        letters.cancelPointers(now())
        extreme?.cancelPointers(now())
        symbolsShown = false
        lettersLayout = wanted
        letters = createLetters()
        extreme = createExtreme()
        extremeRenderer = extreme?.let { ExtremeKeyboardRenderer(it, density) }
        prepareLabels()
        rebuildGeometry()
        requestLayout()
        accessibility.invalidateNodes()
        invalidate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        reapplyMainLayout()
    }

    private fun createLetters() = AdaptiveKeyboard(lettersLayout, AdaptationConfig(mode = adaptationMode), spatialModel).also { created ->
        created.setSource(source, now())
        created.onPrefix(prefix, now())
        created.keyboardWidthDp = if (width > 0) width / density else 0f
        created.setRestOnly(restOnly(), now())
    }

    private fun createSymbols() = symbolsLayout?.let { layout -> AdaptiveKeyboard(layout).also { it.setRestOnly(true, now()) } }

    private fun restOnly() = touchExploration || !adaptationAllowed || adaptationMode == AdaptationMode.OFF || lettersLayout === fieldKeyboard.extremeLayout

    private fun applyRestOnly() = letters.setRestOnly(restOnly(), now())

    // Les pointeurs posés gèlent l'image de la couche affichée et celle du mode extrême (§5.2, §5.15).
    private fun pointerDown(now: Long) {
        keyboard.pointerDown(now)
        extreme?.pointerDown(now)
    }

    private fun pointerUp(now: Long) {
        keyboard.pointerUp(now)
        extreme?.pointerUp(now)
    }

    private fun cancelPointers(now: Long) {
        keyboard.cancelPointers(now)
        extreme?.cancelPointers(now)
    }

    private fun now() = SystemClock.uptimeMillis()

    private fun textPx(sp: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    private fun labelPaint(sizePx: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = labelColor
        textAlign = Paint.Align.CENTER
        textSize = sizePx
    }

    /** Décalage de la ligne de base pour centrer le texte verticalement (sans allocation). */
    private fun baselineOffset(paint: Paint): Float = -(paint.ascent() + paint.descent()) / 2f

    private fun prepareLabels() {
        lowerLabels = labels(lettersLayout, upper = false)
        upperLabels = labels(lettersLayout, upper = true)
        symbolLabels = symbolsLayout?.let { labels(it, upper = false) } ?: emptyArray()
        // Mêmes règles que popupFor : pas de menu sur les pavés, pas de menu de `?123` sur la couche.
        val hasMenus = fieldKeyboard.symbols != null
        mainHints = hints(lettersLayout, fieldKeyboard.symbolsMenu, hasMenus)
        symbolHints = symbolsLayout?.let { hints(it, SymbolsMenu.NONE, hasMenus) } ?: emptyArray()
    }

    private fun hints(layout: KeyboardLayout, menu: SymbolsMenu, hasMenus: Boolean): Array<Array<String?>> =
        layout.rows.map { row ->
            Array(row.keys.size) { k -> if (hasMenus) KeyPopups.hint(row.keys[k], menu, emoji = fieldKeyboard.showsBar && fieldKeyboard.tools) else null }
        }.toTypedArray()

    private fun labels(layout: KeyboardLayout, upper: Boolean): Array<Array<String>> = layout.rows.map { row ->
        row.keys.map { key ->
            when {
                key.kind == KeyKind.ENTER -> enterLabel
                upper && key.kind == KeyKind.LETTER -> key.label.uppercase(Locale.ROOT)
                else -> key.label
            }
        }.toTypedArray()
    }.toTypedArray()

    /**
     * Clavier du champ (disposition, couche `?123`, hauteur des rangées, barre, menu de `?123`) et libellé de
     * `↵` (§5.1). Les dispositions ne sont reconstruites que si elles changent ([FieldKeyboard.id]).
     */
    fun setKeyboard(keyboard: FieldKeyboard, enterLabel: String) {
        val layoutsChanged = keyboard.id != fieldKeyboard.id
        val labelChanged = enterLabel != this.enterLabel
        fieldKeyboard = keyboard
        this.enterLabel = enterLabel
        // Nouveau champ : le panneau des émojis ou du presse-papiers se referme.
        if (emojiShown) {
            gridPanel = null
            accessibility.invalidateNodes()
        }
        if (layoutsChanged) {
            closePopup()
            cancelPendingPopup()
            letters.cancelPointers(now())
            extreme?.cancelPointers(now())
            symbols?.cancelPointers(now())
            symbolsShown = false
            lettersLayout = wantedLayout()
            symbolsLayout = keyboard.symbols
            letters = createLetters()
            symbols = createSymbols()
            extreme = createExtreme()
            extremeRenderer = extreme?.let { ExtremeKeyboardRenderer(it, density) }
        }
        if (layoutsChanged || labelChanged) prepareLabels()
        if (layoutsChanged) accessibility.invalidateNodes()
        // Pas de barre (mot de passe, pavés, URL) : pas de tiroir. Un changement de disposition ou de réglage le laisse ouvert.
        if (!keyboard.showsBar || !keyboard.tools) setDrawerOpen(false, animate = false)
        refreshDrawer()
        updateClipChip()
        val newBar = if (keyboard.showsBar) KeyboardMetrics.SUGGESTION_BAR_DP * density else 0f
        val newRow = keyboard.rowHeightDp * density
        if (newBar != barPx || newRow != rowHeightPx || layoutsChanged) {
            barPx = newBar
            rowHeightPx = newRow
            rebuildGeometry()
            requestLayout()
        }
        invalidate()
    }

    /**
     * Installe (ou retire) la source des distributions de l'adaptation (§5.2, §10.6). [extremeSource] : celle du mode
     * extrême, qui compte aussi les apostrophes et traits d'union non tapés (§5.15).
     */
    fun setSource(source: DistributionSource?, extremeSource: DistributionSource? = source) {
        this.source = source
        this.extremeSource = extremeSource
        letters.setSource(source, now())
        extreme?.setSource(extremeSource, now())
        invalidate()
    }

    /** Nouvel état de la session : barre, libellés, majuscule, préfixe de l'adaptation. */
    fun setState(state: KeyboardState) {
        if (touchExploration && (state.shift != shift || state.bar.items != barItems || state.spaceLabel != spaceLabel)) {
            accessibility.invalidateNodes()
        }
        shift = state.shift
        spaceLabel = state.spaceLabel
        languageLabel = state.languageLabel
        if (state.bar.mode != barMode || state.bar.items != barItems) {
            barMode = state.bar.mode
            barItems = state.bar.items
            barTexts = Array(barItems.size) { barItems[it]?.text.orEmpty() }
            barScales = FloatArray(barItems.size)
            barPressed = NONE
            measureBar()
        }
        animatorScale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        prefix = state.prefix
        if (state.languageVersion != languageVersion) {
            languageVersion = state.languageVersion
            letters.setSource(source, now())
            extreme?.setSource(extremeSource, now())
        }
        contextSign = state.contextSign
        contextSigns = state.contextSigns
        letters.onPrefix(state.prefix, now())
        if (state.free != free) {
            free = state.free
            extreme?.setFree(free, now())
        }
        extreme?.onPrefix(state.prefix, now())
        invalidate()
    }

    /** Nouveau champ de saisie : couche lettres, disposition au repos immédiate. */
    fun resetAdaptation() {
        prefix = null
        showSymbols(false)
        letters.reset()
        extreme?.reset()
        free = FreeMode.MAGIC
        cancelGlide()
        closePopup()
        pressedRow.fill(NONE)
        pressedKey.fill(NONE)
        invalidate()
    }

    private fun showSymbols(shown: Boolean) {
        if (symbolsShown == shown || (shown && symbolsLayout == null)) return
        cancelPointers(now())
        symbolsShown = shown
        // Retour aux lettres depuis le panneau PC : la couche `?123` du champ reprend sa place.
        if (!shown && symbolsLayout !== fieldKeyboard.symbols) setSymbolsLayer(fieldKeyboard.symbols)
        rebuildGeometry()
        accessibility.invalidateNodes()
        invalidate()
    }

    /** Panneau des touches PC (§5.10, issue #28), affiché à la place de la couche `?123`. */
    private fun showPcKeys() {
        if (fieldKeyboard.symbols == null) return
        cancelPointers(now())
        symbolsShown = false
        setSymbolsLayer(PcLayout.LAYOUT)
        showSymbols(true)
    }

    /** Panneau Navigation (issue #37), ouvert par la case `✥` du tiroir ; un deuxième choix de la case ramène aux lettres. */
    private fun toggleNavKeys() {
        if (fieldKeyboard.symbols == null) return
        if (navShown) {
            showSymbols(false)
            return
        }
        cancelPointers(now())
        symbolsShown = false
        setSymbolsLayer(NavLayout.LAYOUT)
        showSymbols(true)
    }

    private val navShown: Boolean get() = symbolsShown && symbolsLayout === NavLayout.LAYOUT

    /** Mode Sélection du panneau Navigation, affiché enfoncé sur `Sélect.` (issue #37). */
    var navSelecting: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private fun setSymbolsLayer(layout: KeyboardLayout?) {
        symbols?.cancelPointers(now())
        symbolsLayout = layout
        symbols = createSymbols()
        prepareLabels()
    }

    /** Panneau des émojis (§5.11) : créé à la première ouverture (lecture de l'asset, filtrage des glyphes). */
    private var emojiPanel: EmojiPanel? = null

    /** Panneau du presse-papiers (issue #35) : même grille, deux colonnes de textes. */
    private val clipPanel = EmojiPanel(
        EmojiCatalog(emptyList()), CLIP_COLUMNS, CLIP_ROWS, KeyPopups.CLIPBOARD_LABEL, fitText = true,
    )

    /** Panneau affiché à la place de la barre et des touches (émojis ou presse-papiers), ou `null`. */
    private var gridPanel: EmojiPanel? = null
    private val emojiShown: Boolean get() = gridPanel != null
    private val emojiPaint = labelPaint(textPx(EMOJI_TEXT_SP))

    /** Émojis récents, du plus récent au plus ancien (§5.11). */
    var recentEmojis: List<String> = emptyList()
        set(value) {
            field = value
            emojiPanel?.recents = value
            if (emojiShown) invalidate()
        }

    /** Historique du presse-papiers, du plus récent au plus ancien (issue #35). */
    var clipTexts: List<String> = emptyList()
        set(value) {
            field = value
            clipPanel.recents = value
            if (gridPanel === clipPanel) invalidate()
        }

    /**
     * Texte copié il y a moins de deux minutes (issue #70, §5.13), proposé par la puce `📋` à droite de la barre ;
     * `null` : pas de puce. Le service le rafraîchit à chaque copie, à chaque champ et à l'expiration.
     */
    var recentClipText: String? = null
        set(value) {
            if (field == value) return
            field = value
            updateClipChip()
            accessibility.invalidateNodes()
            invalidate()
        }

    /** Ferme le tiroir sans animation (nouveau champ). */
    fun closeDrawer() = setDrawerOpen(false, animate = false)

    private fun toggleDrawer() {
        if (!fieldKeyboard.showsBar || drawerItems.isEmpty()) return
        setDrawerOpen(!drawerOpen, animate = true)
    }

    /** Ouvre ou ferme le tiroir ; l'animation (glissement de gauche à droite) est supprimée si [animate] est faux ou si l'animation système est coupée. */
    private fun setDrawerOpen(open: Boolean, animate: Boolean) {
        if (drawerOpen == open) return
        drawerOpen = open
        drawerPointer = NONE
        drawerPressed = NONE
        drawerDragging = false
        if (open) drawerScroll = 0f
        // Suggestion en cours d'appui : abandonnée (elles sont masquées pendant que le tiroir est ouvert).
        removeCallbacks(barLongPress)
        barPointer = NONE
        barPressed = NONE
        if (animate && animatorScale > 0f && width > 0) {
            drawerAnimFrom = drawerProgress
            drawerAnimStart = now()
            drawerAnimating = true
        } else {
            drawerProgress = if (open) 1f else 0f
            drawerAnimating = false
        }
        accessibility.invalidateNodes()
        invalidate()
    }

    /** Recompose les cases du tiroir (mode, disposition, profil) ; le tiroir reste ouvert. */
    private fun refreshDrawer() {
        val items = KeyPopups.drawer(
            fieldKeyboard.showsBar && fieldKeyboard.tools, fieldKeyboard.symbols != null, adaptationMode, fieldKeyboard.main.kind, fieldKeyboard.symbolsMenu,
        )
        if (items == drawerItems) return
        drawerItems = items
        layoutDrawer()
        accessibility.invalidateNodes()
        invalidate()
    }

    private fun drawerItemPx(label: String): Float = (if (label.length <= 2) DRAWER_ICON_DP else DRAWER_TEXT_DP) * density

    /** Position des cases ; avec TalkBack, pas de défilement : toutes les cases tiennent (réduites au besoin). */
    private fun layoutDrawer() {
        val count = drawerItems.size
        val lefts = FloatArray(count + 1)
        for (i in 0 until count) lefts[i + 1] = lefts[i] + drawerItemPx(drawerItems[i].label)
        val area = width - drawerButtonPx
        if (touchExploration && area > 0f && lefts[count] > area) {
            val factor = area / lefts[count]
            for (i in 0..count) lefts[i] *= factor
        }
        drawerLefts = lefts
        drawerScroll = drawerScroll.coerceIn(0f, drawerMaxScroll())
    }

    private fun drawerMaxScroll(): Float = maxOf(0f, drawerLefts[drawerLefts.size - 1] - (width - drawerButtonPx))

    /** Case du tiroir à l'abscisse [x] (défilement compris), ou [NONE]. */
    private fun drawerIndexAt(x: Float): Int {
        val relative = x - drawerButtonPx + drawerScroll
        if (relative < 0f) return NONE
        for (i in drawerItems.indices) if (relative < drawerLefts[i + 1]) return i
        return NONE
    }

    /** Choix de la case [index] du tiroir : les panneaux et les réglages referment le tiroir, les réglages rapides le laissent ouvert. */
    private fun onDrawerItem(index: Int) {
        val action = drawerItems.getOrNull(index)?.action ?: return
        when (action) {
            PopupAction.PcKeys -> showPcKeys()
            PopupAction.EmojiPanel -> showEmoji(true)
            PopupAction.Clipboard -> showClipboard()
            PopupAction.NavKeys -> toggleNavKeys()
            else -> listener?.onPopup(action)
        }
        if (KeyPopups.closesDrawer(action)) setDrawerOpen(false, animate = gridPanel == null)
    }

    /** Insère le texte de la puce `📋` au curseur, comme un choix dans le panneau du presse-papiers. */
    private fun pasteChip() {
        val text = recentClipText ?: return
        listener?.onClipText(text)
    }

    /** Libellé de la puce (début du texte, tronqué) et sa largeur réservée, ou aucune puce. */
    private fun updateClipChip() {
        val text = recentClipText
        if (text == null || width <= 0 || !fieldKeyboard.showsBar || !fieldKeyboard.tools) {
            clipChipLabel = null
            clipChipPx = 0f
        } else {
            val margin = 2 * CHIP_PADDING_DP * density
            val maxPx = width * CLIP_CHIP_MAX_SHARE
            barPaint.textSize = barTextPx
            val label = ClipChip.label(text) { barPaint.measureText(it) <= maxPx - margin }
            clipChipLabel = label
            clipChipPx = minOf(maxPx, barPaint.measureText(label) + margin)
        }
        // Les suggestions se partagent la largeur restante.
        measureBar()
    }

    /** Affiche l'historique du presse-papiers (issue #35). */
    private fun showClipboard() {
        if (gridPanel === clipPanel) return
        closePopup()
        cancelPendingPopup()
        cancelGlide()
        // Ouvert par un appui long sur `>` : son lever ira au panneau.
        buttonPointer = NONE
        buttonId = NONE
        cancelPointers(now())
        clipPanel.recents = clipTexts
        clipPanel.emptyText = context.getString(R.string.clipboard_empty)
        clipPanel.open()
        layoutEmoji()
        gridPanel = clipPanel
        accessibility.invalidateNodes()
        invalidate()
    }

    /** Affiche le panneau des émojis, ou revient aux lettres. */
    private fun showEmoji(shown: Boolean) {
        if (shown == emojiShown) return
        if (shown) {
            closePopup()
            cancelPendingPopup()
            cancelGlide()
            cancelPointers(now())
            val panel = emojiPanel ?: EmojiPanel(loadEmoji()).also { emojiPanel = it }
            panel.recents = recentEmojis
            panel.open()
            layoutEmoji()
        }
        gridPanel = if (shown) emojiPanel else null
        accessibility.invalidateNodes()
        invalidate()
    }

    /** Catalogue de l'asset, limité aux émojis que la police du système sait dessiner. */
    private fun loadEmoji(): EmojiCatalog {
        val catalog = context.assets.open(EMOJI_ASSET).bufferedReader().useLines { EmojiCatalog.parse(it) }
        return catalog.filter { emojiPaint.hasGlyph(it.text) }
    }

    private fun layoutEmoji() {
        emojiPanel?.layout(width.toFloat(), barPx, keysHeightPx(lettersLayout.rows.size))
        clipPanel.layout(width.toFloat(), barPx, keysHeightPx(lettersLayout.rows.size))
    }

    private fun onEmojiAction(action: EmojiPanel.Action?) {
        when (action) {
            EmojiPanel.Action.Letters -> showEmoji(false)
            EmojiPanel.Action.Backspace -> listener?.onKey(Key(KeyKind.BACKSPACE, "⌫", 1f), false, null)
            is EmojiPanel.Action.Insert ->
                if (gridPanel === clipPanel) listener?.onClipText(action.emoji) else listener?.onEmoji(action.emoji)
            null -> Unit
        }
        invalidate()
    }

    /** Modificateurs PC actifs (`Ctrl`, `Alt`), affichés enfoncés sur le panneau (§5.10). */
    var activeModifiers: Set<PcModifier> = emptySet()
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Annonce [word], inséré par la validation par espace, si TalkBack est actif (§13). */
    fun announceInserted(word: String) {
        if (touchExploration) accessibility.announce(descriptions.inserted(word))
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = accessibility

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        (touchExploration && accessibility.onHover(event)) || super.dispatchHoverEvent(event)

    /** Nœuds d'accessibilité : les touches de la couche affichée, puis la barre (suggestions, `>`, puce) et le tiroir. */
    private inner class AccessibilityHost : KeyboardAccessibility.Host {
        private val keyCount: Int get() = keyboardLayout.rows.sumOf { it.keys.size }
        private val emojiRect = RectF()

        /** Panneau des émojis affiché : ses onglets puis les cases de la page sont les nœuds. */
        private val emoji: EmojiPanel? get() = gridPanel

        private fun emojiBounds(panel: EmojiPanel, id: Int, out: android.graphics.Rect): Boolean {
            val tabs = panel.tabLabels.size
            if (id < 0 || id >= tabs + panel.pageItems().size) return false
            if (id < tabs) panel.tabRect(id, emojiRect) else panel.cellRect(id - tabs, emojiRect)
            out.set(emojiRect.left.toInt(), emojiRect.top.toInt(), emojiRect.right.toInt(), emojiRect.bottom.toInt())
            return true
        }

        private fun emojiDescription(panel: EmojiPanel, id: Int): String? {
            val tabs = panel.tabLabels.size
            return when {
                id == 0 -> context.getString(R.string.a11y_letters)
                id == tabs - 1 -> context.getString(R.string.a11y_backspace)
                id == 1 -> context.getString(if (panel === clipPanel) R.string.a11y_clipboard else R.string.a11y_emoji_recents)
                id < tabs -> panel.tabLabels[id]
                else -> panel.pageItems().getOrNull(id - tabs)
            }
        }

        private fun emojiClick(panel: EmojiPanel, id: Int): Boolean {
            val tabs = panel.tabLabels.size
            when {
                id in 0 until tabs -> onEmojiAction(panel.selectTab(id))
                id - tabs in panel.pageItems().indices -> onEmojiAction(EmojiPanel.Action.Insert(panel.pageItems()[id - tabs]))
                else -> return false
            }
            accessibility.invalidateNodes()
            return true
        }

        // Après les touches et les suggestions : le bouton `>` / `<`, la puce `📋`, puis les cases du tiroir (issue #70).
        override val count: Int get() = emoji?.let { it.tabLabels.size + it.pageItems().size }
            ?: (keyCount + if (fieldKeyboard.showsBar) barTexts.size + 2 + drawerItems.size else 0)

        private val toggleId: Int get() = keyCount + barTexts.size
        private val chipId: Int get() = toggleId + 1
        private val drawerBaseId: Int get() = toggleId + 2

        private fun keyRow(id: Int): Int {
            var rest = id
            for ((r, row) in keyboardLayout.rows.withIndex()) {
                if (rest < row.keys.size) return r
                rest -= row.keys.size
            }
            return NONE
        }

        private fun keyIndex(id: Int): Int {
            var rest = id
            for (row in keyboardLayout.rows) {
                if (rest < row.keys.size) return rest
                rest -= row.keys.size
            }
            return NONE
        }

        override fun bounds(id: Int, out: android.graphics.Rect): Boolean {
            emoji?.let { return emojiBounds(it, id, out) }
            val rest = restGeometry ?: return false
            if (id < 0 || id >= count) return false
            if (id == toggleId) {
                if (drawerButtonPx <= 0f) return false
                out.set(0, 0, drawerButtonPx.toInt(), barPx.toInt())
                return true
            }
            if (id == chipId) {
                if (chipPx <= 0f || drawerOpen) return false
                out.set((width - chipPx).toInt(), 0, width, barPx.toInt())
                return true
            }
            if (id >= drawerBaseId) {
                if (!drawerOpen) return false
                val j = id - drawerBaseId
                val left = maxOf(drawerButtonPx, drawerButtonPx + drawerLefts[j] - drawerScroll)
                val right = min(width.toFloat(), drawerButtonPx + drawerLefts[j + 1] - drawerScroll)
                if (right <= left) return false
                out.set(left.toInt(), 0, right.toInt(), barPx.toInt())
                return true
            }
            if (id >= keyCount) {
                // Suggestions masquées pendant que le tiroir est ouvert.
                if (drawerOpen) return false
                val slot = barSlotPx()
                val i = id - keyCount
                if (barItems.getOrNull(i) == null) return false
                out.set((drawerButtonPx + i * slot).toInt(), 0, (drawerButtonPx + (i + 1) * slot).toInt(), barPx.toInt())
                return true
            }
            val rect = rest.rows[keyRow(id)][keyIndex(id)]
            if (rect.key.kind == KeyKind.EMPTY) return false
            out.set(rect.left.toInt(), (rect.top + layerTopPx).toInt(), rect.right.toInt(), (rect.bottom + layerTopPx).toInt())
            return true
        }

        override fun description(id: Int): String? {
            emoji?.let { return emojiDescription(it, id) }
            if (id == toggleId) return descriptions.drawerToggle(drawerOpen)
            if (id == chipId) return recentClipText?.let { descriptions.clipChip(ClipChip.spoken(it)) }
            if (id >= drawerBaseId) return drawerItems.getOrNull(id - drawerBaseId)?.let { descriptions.drawerItem(it) }
            if (id >= keyCount) return barItems.getOrNull(id - keyCount)?.let { descriptions.suggestion(it.text) }
            val r = keyRow(id)
            if (r == NONE) return null
            val k = keyIndex(id)
            val key = keyboardLayout.rows[r].keys[k]
            val label = when {
                symbolsShown -> symbolLabels[r][k]
                key.kind == KeyKind.CONTEXT_SIGN -> contextSign
                else -> lowerLabels[r][k]
            }
            val description = descriptions.describe(key, label, shift, spaceLabel, enterLabel)
            return if (description != null && isInactive(id)) descriptions.inactive(description) else description
        }

        /** Lettre désactivée par le mode extrême (§5.15) : décrite « inactive » et non activable. */
        override fun isEnabled(id: Int): Boolean = !isInactive(id)

        private fun isInactive(id: Int): Boolean {
            val extreme = activeExtreme() ?: return false
            val r = keyRow(id)
            if (r == NONE || r >= ExtremeLayouts.LETTER_ROWS) return false
            val key = keyboardLayout.rows[r].keys[keyIndex(id)]
            return key.kind != KeyKind.EMPTY && !extreme.isActive(r, keyIndex(id))
        }

        override fun state(id: Int): String? {
            if (emoji != null) return null
            if (id == toggleId && fieldKeyboard.showsBar) return descriptions.drawerState(drawerOpen)
            val r = keyRow(id)
            if (r == NONE) return null
            return when (keyboardLayout.rows[r].keys[keyIndex(id)].kind) {
                KeyKind.SHIFT -> descriptions.shiftState(shift)
                KeyKind.FREE -> descriptions.freeState(free)
                else -> null
            }
        }

        override fun nodeAt(x: Float, y: Float): Int {
            emoji?.let { panel ->
                val tab = panel.tabAt(x, y)
                if (tab >= 0) return tab
                val cell = panel.cellAt(x, y)
                return if (cell >= 0) panel.tabLabels.size + cell else View.NO_ID
            }
            val rest = restGeometry ?: return View.NO_ID
            if (y < barPx) {
                if (!fieldKeyboard.showsBar) return View.NO_ID
                if (x < drawerButtonPx) return toggleId
                if (drawerOpen) {
                    val item = drawerIndexAt(x)
                    return if (item == NONE) View.NO_ID else drawerBaseId + item
                }
                if (chipPx > 0f && x >= width - chipPx) return chipId
                val i = barIndexAt(x)
                return if (i == NONE || barItems[i] == null) View.NO_ID else keyCount + i
            }
            val rect = rest.keyAt(x, y - layerTopPx) ?: return View.NO_ID
            if (rect.key.kind == KeyKind.EMPTY) return View.NO_ID
            var id = 0
            for (r in 0 until rect.rowIndex) id += keyboardLayout.rows[r].keys.size
            return id + rect.keyIndex
        }

        /** Texte que porte le nœud [id] (puce ou case du panneau du presse-papiers), ou `null`. */
        private fun clipAt(id: Int): String? {
            val panel = emoji ?: return if (id == chipId && !drawerOpen) recentClipText else null
            return if (panel === clipPanel) panel.pageItems().getOrNull(id - panel.tabLabels.size) else null
        }

        override fun longClickLabel(id: Int): String? =
            if (clipAt(id) == null) null else context.getString(R.string.a11y_clip_delete)

        override fun longClick(id: Int): Boolean {
            pressedClip = clipAt(id) ?: return false
            deletePressedClip()
            return true
        }

        override fun click(id: Int): Boolean {
            emoji?.let { return emojiClick(it, id) }
            if (id < 0 || id >= count) return false
            if (id == toggleId) {
                toggleDrawer()
                return true
            }
            if (id == chipId) {
                pasteChip()
                return true
            }
            if (id >= drawerBaseId) {
                onDrawerItem(id - drawerBaseId)
                return true
            }
            if (id >= keyCount) {
                listener?.onBarItem(id - keyCount)
                return true
            }
            val key = keyboardLayout.rows[keyRow(id)].keys[keyIndex(id)]
            if (key.kind == KeyKind.EMPTY || isInactive(id)) return false
            dispatch(key, false, null)
            return true
        }
    }

    private fun measureBar() {
        if (width <= 0 || barTexts.isEmpty()) return
        val slot = barSlotPx() - 2 * BAR_PADDING_DP * density
        for (i in barTexts.indices) {
            barScales[i] = LabelFit.scale(slot, barBoldPaint.measureText(barTexts[i]), MIN_BAR_SCALE)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val manager = context.getSystemService(AccessibilityManager::class.java)
        manager?.addTouchExplorationStateChangeListener(explorationListener)
        touchExploration = manager?.isTouchExplorationEnabled == true
        reapplyMainLayout()
        animatorScale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        applyRestOnly()
        // Vue recréée (thème, veille) : encarts lus tout de suite, marge réappliquée, encarts redemandés (#42).
        rootWindowInsets?.let { readBottomInsets(it) }
        applyBottomPadding()
        requestApplyInsets()
    }

    override fun onDetachedFromWindow() {
        isTouched = false
        cancelGlide()
        context.getSystemService(AccessibilityManager::class.java)?.removeTouchExplorationStateChangeListener(explorationListener)
        cancelPointers(now())
        removeCallbacks(longPress)
        removeCallbacks(toggleLongPress)
        removeCallbacks(clipCellLongPress)
        pressedClip = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Le padding bas réserve la place de la barre de navigation (fenêtre bord à bord).
        val height = (barPx + keysHeightPx(lettersLayout.rows.size)).toInt() + paddingBottom
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), height)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        readBottomInsets(insets)
        applyBottomPadding()
        return insets
    }

    /**
     * Encarts du bas retenus (§13). Sur une vue recréée (thème jour/nuit, retour de veille, issue #42), le
     * système ne redistribue pas toujours les encarts : ils sont aussi lus à l'attachement. Les barres
     * momentanément masquées (sortie de veille) comptent quand même, via les encarts « hors visibilité ».
     */
    private fun readBottomInsets(insets: WindowInsets) {
        systemBottomInsetsPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Navigation par gestes avec les boutons du clavier : la barre est un encart captionBar() (#20).
            val bars = listOf(WindowInsets.Type.navigationBars(), WindowInsets.Type.captionBar(), WindowInsets.Type.tappableElement())
            bars.map { insets.getInsets(it).bottom } +
                bars.map { insets.getInsetsIgnoringVisibility(it).bottom } +
                insets.getInsets(WindowInsets.Type.displayCutout()).bottom
        } else {
            @Suppress("DEPRECATION")
            listOf(insets.systemWindowInsetBottom, insets.stableInsetBottom)
        }
    }

    /** Padding bas : encarts système et marge réglée (§13, §14). */
    private fun applyBottomPadding() {
        val bottom = BottomInset.resolve(systemBottomInsetsPx, Math.round(bottomMarginDp * density))
        if (bottom != paddingBottom) {
            setPadding(paddingLeft, paddingTop, paddingRight, bottom)
            requestLayout()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        reapplyMainLayout()
        rebuildGeometry()
        layoutDrawer()
        updateClipChip()
        layoutEmoji()
    }

    private fun keysHeightPx(rows: Int): Float = rows * rowHeightPx + (rows - 1) * rowGapPx

    private fun rebuildGeometry() {
        cancelGlide()
        pressedRow.fill(NONE)
        pressedKey.fill(NONE)
        displayedGeometry = null
        cancelPointers(now())
        letters.keyboardWidthDp = if (width > 0) width / density else 0f
        layerTopPx = barPx + keysHeightPx(lettersLayout.rows.size) - keysHeightPx(keyboardLayout.rows.size)
        restGeometry = if (width > 0) KeyboardGeometry.compute(keyboardLayout, width.toFloat(), rowHeightPx, rowGapPx) else null
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(backgroundColor)
        if (width <= 0) return
        val panel = gridPanel
        if (panel != null) {
            fillPaint.color = pressedColor
            fillPaint.alpha = Color.alpha(pressedColor)
            functionPaint.textSize = functionTextPx
            functionPaint.alpha = Color.alpha(labelColor)
            panel.draw(canvas, keyRect, emojiPaint, functionPaint, fillPaint, cornerPx)
            drawAccessibilityFocus(canvas)
            return
        }
        drawBar(canvas)
        val now = now()
        val keyboard = keyboard
        val pending = keyboard.advance(now, animatorScale)
        val frame = keyboard.frame
        val unit = width / KeyboardLayout.ROW_UNITS
        val rows = keyboardLayout.rows
        val extreme = activeExtreme()
        val extremePending = extreme?.advance(now, animatorScale) ?: false
        if (extreme != null) drawExtremeZone(canvas, extreme, unit)
        for (r in 0 until rows.size) {
            // La zone des lettres du mode extrême est dessinée à part : les touches ne bougent pas, elles grandissent et s'éteignent.
            if (extreme != null && r < ExtremeLayouts.LETTER_ROWS) continue
            val row = rows[r]
            val keys = row.keys
            val top = layerTopPx + r * (rowHeightPx + rowGapPx)
            var edge = row.leadingInset
            for (k in 0 until keys.size) {
                val left = edge * unit
                edge += frame.width(r, k)
                // La dernière touche rejoint exactement le bord : pas de trou lié aux arrondis.
                val right = if (k == keys.size - 1) width.toFloat() else edge * unit
                drawKey(canvas, keys[k], r, k, left, top, right, frame.opacity(r, k), frame.labelScale(r, k))
            }
        }
        if (glide.active) canvas.drawPath(glidePath, glidePaint)
        drawPopup(canvas)
        drawAccessibilityFocus(canvas)
        // Le dessin suivant n'est utile que si l'image peut changer (pas pendant le gel).
        if (keyboard.pointersDown == 0) {
            if (keyboard.isAnimating || extreme?.isAnimating == true) {
                postInvalidateOnAnimation()
            } else if (pending || extremePending) {
                var next = Long.MAX_VALUE
                if (pending) next = keyboard.nextUpdateTimeMs
                if (extremePending) next = min(next, extreme.nextUpdateTimeMs)
                postInvalidateDelayed(maxOf(1L, next - now))
            }
        }
    }

    /**
     * Zone des lettres du mode extrême (§5.15) : d'abord les lettres inactives (sans fond, libellé estompé, contour
     * pointillé), puis les actives par-dessus, chacune pouvant déborder dans les cases inactives voisines à hauteur de
     * la croissance de son libellé (au plus 0,15 case).
     */
    private fun drawExtremeZone(canvas: Canvas, extreme: ExtremeKeyboard, unit: Float) {
        val renderer = extremeRenderer ?: return
        val frame = extreme.frame
        for (pass in 0..1) {
            for (i in 0 until extreme.zoneSize) {
                val key = extreme.zoneKey(i)
                if (key.kind == KeyKind.EMPTY) continue
                val inactive = renderer.isInactive(i)
                if (inactive == (pass == 1)) continue
                val r = extreme.zoneRow(i)
                val k = extreme.zoneKeyIndex(i)
                val top = layerTopPx + r * (rowHeightPx + rowGapPx)
                var left = renderer.leftUnit(i) * unit
                val rightUnit = renderer.rightUnit(i)
                var right = if (rightUnit >= KeyboardLayout.ROW_UNITS - EDGE_UNITS) width.toFloat() else rightUnit * unit
                var up = 0f
                var down = 0f
                val overflow = if (inactive) 0f else extreme.overflow(r, k)
                if (overflow > 0f) {
                    val growX = overflow * (right - left)
                    val growY = overflow * rowHeightPx
                    if (renderer.leftInactive(i)) left -= growX
                    if (renderer.rightInactive(i)) right += growX
                    if (renderer.aboveInactive(i)) up = growY
                    if (renderer.belowInactive(i)) down = growY
                }
                drawKey(canvas, key, r, k, left, top, right, frame.opacity(r, k), frame.labelScale(r, k), up, down)
                if (inactive) renderer.drawInactiveOutline(canvas, keyRect, cornerPx, labelColor, KeyStyle.INACTIVE_OUTLINE_ALPHA)
            }
        }
    }

    private fun drawBar(canvas: Canvas) {
        if (drawerButtonPx > 0f) drawToggle(canvas)
        advanceDrawer(now())
        // Suggestions et puce sont masquées une fois le tiroir ouvert ; elles restent calculées.
        if (drawerProgress < 1f) {
            drawSuggestions(canvas)
            if (chipPx > 0f && !drawerOpen) drawChip(canvas)
        }
        if (drawerProgress > 0f) drawDrawer(canvas, drawerProgress)
    }

    private fun drawSuggestions(canvas: Canvas) {
        val count = barTexts.size
        if (count == 0) return
        val slot = barSlotPx()
        val pad = BAR_PADDING_DP * density
        for (i in 0 until count) {
            val item = barItems[i] ?: continue
            val left = drawerButtonPx + i * slot
            if (item.highlighted || i == barPressed) {
                keyRect.set(left + pad, pad, left + slot - pad, barPx - pad)
                fillPaint.color = pressedColor
                fillPaint.alpha = Color.alpha(pressedColor)
                canvas.drawRoundRect(keyRect, cornerPx, cornerPx, fillPaint)
            }
            val paint = if (item.highlighted || (barMode == BarMode.WORDS && i == CENTER_SLOT)) barBoldPaint else barPaint
            paint.textSize = barTextPx * barScales[i]
            paint.alpha = if (item.typed) KeyStyle.TYPED_ALPHA else Color.alpha(labelColor)
            canvas.drawText(barTexts[i], left + slot / 2f, barPx / 2f + baselineOffset(paint), paint)
        }
    }

    /** Bouton `>` à gauche de la barre (`<` tiroir ouvert, issue #70). */
    private fun drawToggle(canvas: Canvas) {
        if (buttonPointer != NONE && buttonId == BUTTON_TOGGLE) {
            val pad = BAR_PADDING_DP * density
            keyRect.set(pad, pad, drawerButtonPx - pad, barPx - pad)
            fillPaint.color = pressedColor
            fillPaint.alpha = Color.alpha(pressedColor)
            canvas.drawRoundRect(keyRect, cornerPx, cornerPx, fillPaint)
        }
        letterPaint.textSize = letterTextPx
        letterPaint.alpha = Color.alpha(labelColor)
        canvas.drawText(if (drawerOpen) DRAWER_CLOSE_LABEL else DRAWER_OPEN_LABEL, drawerButtonPx / 2f, barPx / 2f + letterBaseline, letterPaint)
    }

    /** Puce `📋` à droite de la barre : début du texte copié récemment (§5.13). */
    private fun drawChip(canvas: Canvas) {
        val label = clipChipLabel ?: return
        val pad = BAR_PADDING_DP * density
        keyRect.set(width - chipPx + pad, pad, width - pad, barPx - pad)
        val color = if (buttonPointer != NONE && buttonId == BUTTON_CHIP) pressedColor else keyColor
        fillPaint.color = color
        fillPaint.alpha = Color.alpha(color)
        canvas.drawRoundRect(keyRect, cornerPx, cornerPx, fillPaint)
        barPaint.textSize = barTextPx
        barPaint.alpha = Color.alpha(labelColor)
        canvas.drawText(label, keyRect.centerX(), barPx / 2f + baselineOffset(barPaint), barPaint)
    }

    /** Fait avancer le glissement du tiroir (≈160 ms, supprimé si l'animation système est coupée). */
    private fun advanceDrawer(now: Long) {
        if (!drawerAnimating) return
        val target = if (drawerOpen) 1f else 0f
        val duration = DRAWER_ANIM_MS * animatorScale
        val t = if (duration <= 0f) 1f else ((now - drawerAnimStart) / duration).coerceIn(0f, 1f)
        if (t >= 1f) {
            drawerProgress = target
            drawerAnimating = false
        } else {
            drawerProgress = drawerAnimFrom + (target - drawerAnimFrom) * t
            postInvalidateOnAnimation()
        }
    }

    /** Rangée des cases du tiroir, par-dessus la barre, à droite du bouton ; [progress] : 0 replié à gauche, 1 ouvert. */
    private fun drawDrawer(canvas: Canvas, progress: Float) {
        val start = drawerButtonPx
        val pad = BAR_PADDING_DP * density
        canvas.save()
        canvas.clipRect(start, 0f, width.toFloat(), barPx)
        fillPaint.color = backgroundColor
        canvas.drawRect(start, 0f, width.toFloat(), barPx, fillPaint)
        canvas.translate((progress - 1f) * (width - start), 0f)
        for (i in drawerItems.indices) {
            keyRect.set(start + drawerLefts[i] - drawerScroll + pad, pad, start + drawerLefts[i + 1] - drawerScroll - pad, barPx - pad)
            val color = if (i == drawerPressed) pressedColor else keyColor
            fillPaint.color = color
            fillPaint.alpha = Color.alpha(color)
            canvas.drawRoundRect(keyRect, cornerPx, cornerPx, fillPaint)
            drawFittedLabel(canvas, drawerItems[i].label, keyRect)
        }
        canvas.restore()
    }

    /** Libellé centré dans [rect], réduit s'il est trop long pour la case (« Classique »). */
    private fun drawFittedLabel(canvas: Canvas, label: String, rect: RectF) {
        val paint = if (label.length <= 2) letterPaint else functionPaint
        val sizePx = if (paint === letterPaint) letterTextPx else functionTextPx
        paint.textSize = sizePx
        val available = rect.width() - 2 * SMALL_MARGIN_DP * density
        paint.textSize = sizePx * LabelFit.scale(available, paint.measureText(label), MIN_BAR_SCALE)
        paint.alpha = Color.alpha(labelColor)
        canvas.drawText(label, rect.centerX(), rect.centerY() + baselineOffset(paint), paint)
    }

    /** Largeur du bouton `>` / `<`, nulle sans barre. */
    private val drawerButtonPx: Float get() = if (fieldKeyboard.showsBar && fieldKeyboard.tools) DRAWER_BUTTON_DP * density else 0f

    /** Largeur réservée à la puce `📋` (nulle sans puce), à droite de la barre. */
    private val chipPx: Float get() = if (fieldKeyboard.showsBar && clipChipLabel != null) clipChipPx else 0f

    /** Largeur d'une case de suggestion : la largeur restante entre le bouton `>` et la puce, partagée. */
    private fun barSlotPx(): Float = if (barTexts.isEmpty()) 0f else (width - drawerButtonPx - chipPx) / barTexts.size

    /** Case de suggestion à l'abscisse [x], ou [NONE] (bouton, puce, tiroir ouvert, barre vide). */
    private fun barIndexAt(x: Float): Int {
        if (drawerOpen || barTexts.isEmpty() || x < drawerButtonPx || x >= width - chipPx) return NONE
        return ((x - drawerButtonPx) / barSlotPx()).toInt().coerceIn(0, barTexts.size - 1)
    }

    private fun drawKey(
        canvas: Canvas,
        key: Key,
        row: Int,
        index: Int,
        left: Float,
        top: Float,
        right: Float,
        opacity: Float,
        labelScale: Float,
        growUp: Float = 0f,
        growDown: Float = 0f,
    ) {
        // Emplacement vide d'un pavé : rien n'est dessiné (§8.1).
        if (key.kind == KeyKind.EMPTY) return
        keyRect.set(left + keyInsetPx, top - growUp, right - keyInsetPx, top + rowHeightPx + growDown)
        val isLetterLike = key.kind == KeyKind.LETTER || key.kind == KeyKind.SPACE || key.kind == KeyKind.CHARACTER ||
            key.kind == KeyKind.DECIMAL || key.kind == KeyKind.CONTEXT_SIGN
        val color = when {
            isHeld(row, index) -> pressedColor
            // Majuscule active ou verrouillée : `⇧` toujours visible (§7.1).
            key.kind == KeyKind.SHIFT && shift != ShiftState.OFF -> pressedColor
            // `✦` : toutes les lettres sont libres pour un mot ou verrouillées (§5.15).
            key.kind == KeyKind.FREE && free != FreeMode.MAGIC -> pressedColor
            key.kind == KeyKind.PC && PcKey.of(key.label)?.modifier?.let { it in activeModifiers } == true -> pressedColor
            key.kind == KeyKind.NAV && navSelecting && NavKey.of(key.label) == NavKey.SELECT -> pressedColor
            isLetterLike -> keyColor
            else -> functionKeyColor
        }
        fillPaint.color = color
        fillPaint.alpha = (Color.alpha(color) * opacity).toInt()
        canvas.drawRoundRect(keyRect, cornerPx, cornerPx, fillPaint)

        if (key.kind == KeyKind.SPACE) {
            drawSpace(canvas)
            return
        }
        val label = when {
            key.kind == KeyKind.SHIFT && shift == ShiftState.LOCKED -> CAPS_LOCK
            key.kind == KeyKind.FREE && free != FreeMode.MAGIC -> ExtremeLayouts.FREE_ACTIVE_LABEL
            symbolsShown -> symbolLabels[row][index]
            key.kind == KeyKind.CONTEXT_SIGN -> contextSign
            shift != ShiftState.OFF -> upperLabels[row][index]
            else -> lowerLabels[row][index]
        }
        if (label.isEmpty()) return
        val letter = key.kind == KeyKind.LETTER
        // `⇧` et les libellés d'action de `↵` (flèches) restent lisibles à la taille des lettres.
        val large = letter || key.kind == KeyKind.CHARACTER || key.kind == KeyKind.DECIMAL || key.kind == KeyKind.SHIFT ||
            key.kind == KeyKind.ENTER || key.kind == KeyKind.FREE || key.kind == KeyKind.CONTEXT_SIGN
        val paint = if (large) letterPaint else functionPaint
        // Seul le libellé des lettres change d'échelle ; la ligne de base suit la taille du texte.
        val scale = if (letter) labelScale else 1f
        val baseBaseline = if (paint === letterPaint) letterBaseline else functionBaseline
        val sizePx = (if (paint === letterPaint) letterTextPx else functionTextPx) * scale
        paint.textSize = sizePx
        // Texte système agrandi (issue #142) : un libellé plus large que sa touche est réduit pour y tenir.
        val available = keyRect.width() - 2 * KEY_LABEL_MARGIN_DP * density
        val fit = LabelFit.scale(available, paint.measureText(label))
        paint.textSize = sizePx * fit
        paint.alpha = (Color.alpha(labelColor) * KeyStyle.labelOpacity(opacity)).toInt()
        var x = keyRect.centerX()
        var y = keyRect.centerY() + baseBaseline * scale * fit

        // Signe du coin : cadenas de saisie libre sur `✦` (§5.15), majuscule verrouillée sur `?123` / `ABC` (§5.7), qui
        // disent un état et restent affichés ; sinon l'indice du menu d'appui long.
        val state = when {
            key.kind == KeyKind.FREE && free == FreeMode.LOCKED -> KeyPopups.FREE_LOCK_LABEL
            shift == ShiftState.LOCKED && (key.kind == KeyKind.SYMBOLS || key.kind == KeyKind.LETTERS) -> CAPS_LOCK
            else -> null
        }
        var corner = state ?: (if (symbolsShown) symbolHints else mainHints).getOrNull(row)?.getOrNull(index)
        // L'indice ne cède la place que si les encres se recouvrent ; un signe d'état garde un écart avec le libellé.
        val gap = if (state == null && !enlargedText) 0f else CORNER_GAP_DP * density
        if (corner != null && reachesCorner(paint, label, x, y, corner, gap)) {
            if (state == null) {
                // Texte agrandi : l'indice cède la place, le menu d'appui long reste.
                corner = null
            } else {
                // L'état reste lisible : le libellé se range à sa gauche.
                val start = keyRect.left + KEY_LABEL_MARGIN_DP * density
                val end = cornerInkLeft - CORNER_GAP_DP * density
                val width = paint.measureText(label)
                val shrink = LabelFit.scale(end - start, width)
                paint.textSize *= shrink
                x = (start + end) / 2
                y = keyRect.centerY() + baseBaseline * scale * fit * shrink
            }
        }
        canvas.drawText(label, x, y, paint)
        if (corner != null) {
            drawCornerLabel(canvas, corner, if (state != null) Color.alpha(labelColor) else KeyStyle.LANGUAGE_ALPHA)
        }
    }

    /**
     * Vrai si [label], centré en [x] sur la ligne de base [y], toucherait le signe [corner]. Compare l'encre des deux
     * textes et laisse dans [cornerInkLeft] le bord gauche de celle du signe.
     */
    private fun reachesCorner(paint: Paint, label: String, x: Float, y: Float, corner: String, gap: Float): Boolean {
        sizeCornerPaint(corner)
        val width = smallPaint.measureText(corner)
        val origin = cornerCenterX(width) - width / 2
        smallPaint.getTextBounds(corner, 0, corner.length, inkBounds)
        cornerInkLeft = origin + inkBounds.left
        val cornerRight = origin + inkBounds.right
        val cornerBottom = keyRect.top + smallPaint.textSize + inkBounds.bottom
        val mainOrigin = x - paint.measureText(label) / 2
        paint.getTextBounds(label, 0, label.length, inkBounds)
        return LabelFit.reachesCorner(
            mainOrigin + inkBounds.left, mainOrigin + inkBounds.right, y + inkBounds.top,
            cornerInkLeft, cornerRight, cornerBottom, gap,
        )
    }

    /** Donne à [smallPaint] la taille à laquelle [label] tient dans le coin de la touche. */
    private fun sizeCornerPaint(label: String) {
        smallPaint.textSize = smallTextPx
        // Le coin garde sa marge droite d'origine (6 dp) ; 3 dp restent libres à gauche pour le texte réduit.
        val available = keyRect.width() - 3 * SMALL_MARGIN_DP * density
        smallPaint.textSize = smallTextPx * LabelFit.scale(available, smallPaint.measureText(label))
    }

    /**
     * Petit libellé du coin supérieur droit d'une touche (cadenas, majuscule verrouillée, indice d'appui long) :
     * réduit s'il dépasse la largeur de la touche, et rentré s'il dépasse son bord droit (issue #142).
     */
    private fun drawCornerLabel(canvas: Canvas, label: String, alpha: Int) {
        smallPaint.alpha = alpha
        sizeCornerPaint(label)
        val x = cornerCenterX(smallPaint.measureText(label))
        canvas.drawText(label, x, keyRect.top + smallPaint.textSize, smallPaint)
    }

    /** Centre d'un signe du coin large de [width] pixels. À texte non agrandi, sa place ne dépend pas de sa largeur. */
    private fun cornerCenterX(width: Float): Float = LabelFit.cornerCenter(
        keyRect.right, if (enlargedText) width else 0f, 2 * SMALL_MARGIN_DP * density, KEY_LABEL_MARGIN_DP * density,
    )

    private fun drawSpace(canvas: Canvas) {
        val label = spaceLabel
        if (label != null) {
            functionPaint.alpha = Color.alpha(labelColor)
            functionPaint.textSize = functionTextPx
            val available = keyRect.width() - 2 * SMALL_MARGIN_DP * density
            functionPaint.textSize = functionTextPx * LabelFit.scale(available, functionPaint.measureText(label))
            canvas.drawText(label, keyRect.centerX(), keyRect.centerY() + baselineOffset(functionPaint), functionPaint)
            functionPaint.textSize = functionTextPx
        }
        val language = languageLabel ?: return
        smallPaint.alpha = KeyStyle.LANGUAGE_ALPHA
        // Le coin des touches a pu laisser le petit pinceau réduit.
        smallPaint.textSize = smallTextPx
        val y = if (label != null) keyRect.bottom - SMALL_MARGIN_DP * density else keyRect.centerY() + baselineOffset(smallPaint)
        canvas.drawText(language, keyRect.centerX(), y, smallPaint)
    }

    /** Contour de la touche qui a le focus de TalkBack (contraste ≥ 3:1, §13). */
    private fun drawAccessibilityFocus(canvas: Canvas) {
        val id = accessibility.focusedId
        if (id == View.NO_ID || !hostRef.bounds(id, focusRect)) return
        keyRect.set(focusRect)
        canvas.drawRoundRect(keyRect, cornerPx, cornerPx, focusPaint)
    }


    private fun drawPopup(canvas: Canvas) {
        val count = popupItems.size
        if (count == 0) return
        for (i in 0 until count) {
            val left = popupLeft + i * popupItemWidth
            keyRect.set(left, popupTop, left + popupItemWidth, popupTop + rowHeightPx)
            val color = if (i == popupSelected) pressedColor else keyColor
            fillPaint.color = color
            fillPaint.alpha = Color.alpha(color)
            canvas.drawRoundRect(keyRect, cornerPx, cornerPx, fillPaint)
            drawFittedLabel(canvas, popupItems[i].label, keyRect)
        }
    }

    private fun isHeld(row: Int, index: Int): Boolean {
        for (i in pressedRow.indices) if (pressedRow[i] == row && pressedKey[i] == index) return true
        return false
    }

    // Avec TalkBack, les touches sont des nœuds virtuels activés par ACTION_CLICK (KeyboardAccessibility, §13).
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val panel = gridPanel
        if (panel != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    panel.down(event.x, event.y)
                    scheduleClipCellDelete(panel, event.x, event.y)
                    hapticTap()
                }
                MotionEvent.ACTION_MOVE ->
                    if (kotlin.math.abs(event.x - panelDownX) > touchSlop * 2 || kotlin.math.abs(event.y - panelDownY) > touchSlop * 2) {
                        removeCallbacks(clipCellLongPress)
                    }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(clipCellLongPress)
                    onEmojiAction(panel.up(event.x, event.y))
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(clipCellLongPress)
                    panel.cancel()
                }
                // Un autre doigt se pose ou se lève : dans le doute, rien n'est effacé.
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> removeCallbacks(clipCellLongPress)
                else -> Unit
            }
            return true
        }
        val rest = restGeometry ?: return false
        val now = now()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                val x = event.getX(index)
                val y = event.getY(index)
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    // Premier doigt : rien ne reste d'un geste dont le lever n'a pas été reçu (panneau ouvert entre-temps).
                    ignoredPointers = 0
                    clearGlide()
                }
                // Pendant un glissement, un autre doigt (paume, pouce) est ignoré jusqu'à son lever.
                if (glide.active) {
                    ignorePointer(id)
                    return true
                }
                // Deux doigts posés : c'est de la frappe, pas un glissement.
                cancelGlide()
                if (y < barPx && popupItems.isEmpty() && fieldKeyboard.showsBar) {
                    val onToggle = x < drawerButtonPx
                    val onChip = !drawerOpen && chipPx > 0f && x >= width - chipPx
                    if ((onToggle || onChip) && id < MAX_POINTERS && buttonPointer == NONE) {
                        // `>` / `<` : tap au relâchement ; appui long (tiroir fermé) : panneau du presse-papiers.
                        buttonPointer = id
                        buttonId = if (onToggle) BUTTON_TOGGLE else BUTTON_CHIP
                        buttonLongPressed = false
                        pressedClip = if (onChip) recentClipText else null
                        if (!drawerOpen) postDelayed(toggleLongPress, longPressMs)
                        hapticTap()
                        invalidate()
                        return true
                    }
                    if (drawerOpen) {
                        if (id < MAX_POINTERS && drawerPointer == NONE) {
                            drawerPointer = id
                            drawerDownX = x
                            drawerLastX = x
                            drawerDragging = false
                            drawerPressed = drawerIndexAt(x)
                            if (drawerPressed != NONE) hapticTap()
                            invalidate()
                        }
                        return true
                    }
                    if (id < MAX_POINTERS && barTexts.isNotEmpty()) {
                        barPointer = id
                        barPressed = barIndexAt(x)
                        barLongPressed = false
                        postDelayed(barLongPress, longPressMs)
                        invalidate()
                    }
                    return true
                }
                // Toucher une touche referme le tiroir.
                if (drawerOpen) setDrawerOpen(false, animate = true)
                // Un deuxième doigt valide le menu ouvert, comme un relâchement.
                if (popupItems.isNotEmpty()) commitPopup()
                pointerDown(now)
                if (keyboard.pointersDown == 1 || displayedGeometry == null) displayedGeometry = displayedGeometry(rest)
                val decoded = decode(x, y, rest)
                press(id, decoded?.rowIndex ?: NONE, decoded?.keyIndex ?: NONE)
                if (decoded?.key != null) hapticTap()
                if (id < MAX_POINTERS) {
                    downKey[id] = decoded?.key
                    downY[id] = y
                    drags[id] = decoded?.key?.kind?.takeIf { it in DRAG_KINDS }?.let {
                        val unit = width / KeyboardLayout.ROW_UNITS
                        DragSteps(x, y, unit * DRAG_ACTIVATION_UNITS, unit * if (it == KeyKind.SPACE) CURSOR_STEP_UNITS else WORD_STEP_UNITS)
                    }
                }
                scheduleLongPress(id, decoded?.key, x, y)
                if (keyboard.pointersDown == 1 && canGlideFrom(decoded?.key)) {
                    glidePointer = id
                    glide.start(x, y, width / KeyboardLayout.ROW_UNITS, rowHeightPx + rowGapPx)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (index in 0 until event.pointerCount) {
                    val id = event.getPointerId(index)
                    // Doigt parti de la puce : l'appui long n'efface plus rien.
                    if (id == buttonPointer && buttonId == BUTTON_CHIP &&
                        (event.getY(index) >= barPx + rowGapPx || event.getX(index) < width - chipPx)
                    ) {
                        removeCallbacks(toggleLongPress)
                    }
                    if (id == drawerPointer) {
                        onDrawerMove(event.getX(index))
                        continue
                    }
                    if (id == popupPointer) {
                        val selected = KeyPopups.indexAt(event.getX(index), popupLeft, popupItemWidth, popupItems.size)
                        if (selected != popupSelected) {
                            popupSelected = selected
                            invalidate()
                        }
                        continue
                    }
                    if (id == glidePointer && onGlideMove(event, index, id)) continue
                    if (id < MAX_POINTERS && onDrag(id, event.getX(index), event.getY(index))) continue
                    if (id == longPressPointer && movedTooFar(event.getX(index), event.getY(index))) cancelPendingPopup()
                    if (id < MAX_POINTERS && pressedRow[id] != NONE) {
                        decode(event.getX(index), event.getY(index), rest)?.let { press(id, it.rowIndex, it.keyIndex) }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                if (ignoredPointers and pointerBit(id) != 0) {
                    ignoredPointers = ignoredPointers and pointerBit(id).inv()
                    return true
                }
                if (id == glidePointer) {
                    if (onGlideMove(event, index, id)) {
                        finishGlide(id, now)
                        return true
                    }
                    cancelGlide()
                }
                if (id == buttonPointer) {
                    val button = buttonId
                    val longPressed = buttonLongPressed
                    buttonPointer = NONE
                    buttonId = NONE
                    buttonLongPressed = false
                    removeCallbacks(toggleLongPress)
                    invalidate()
                    if (!longPressed && event.getY(index) < barPx + rowGapPx) {
                        if (button == BUTTON_TOGGLE && event.getX(index) < drawerButtonPx) {
                            toggleDrawer()
                        } else if (button == BUTTON_CHIP && !drawerOpen && event.getX(index) >= width - chipPx) {
                            pasteChip()
                        }
                    }
                    return true
                }
                if (id == drawerPointer) {
                    val item = drawerPressed
                    drawerPointer = NONE
                    drawerPressed = NONE
                    drawerDragging = false
                    invalidate()
                    if (item != NONE && event.getY(index) < barPx + rowGapPx) onDrawerItem(item)
                    return true
                }
                if (id == barPointer) {
                    val item = barPressed
                    barPointer = NONE
                    barPressed = NONE
                    removeCallbacks(barLongPress)
                    invalidate()
                    if (item != NONE && !barLongPressed && event.getY(index) < barPx + rowGapPx) listener?.onBarItem(item)
                    return true
                }
                if (id == longPressPointer) cancelPendingPopup()
                if (id == popupPointer) {
                    if (id < MAX_POINTERS) press(id, NONE, NONE)
                    pointerUp(now)
                    commitPopup()
                    return true
                }
                if (id < MAX_POINTERS && drags[id]?.active == true) {
                    // Geste d'édition terminé : la touche n'est pas tapée.
                    drags[id] = null
                    press(id, NONE, NONE)
                    downKey[id] = null
                    pointerUp(now)
                    invalidate()
                    return true
                }
                if (id < MAX_POINTERS) drags[id] = null
                val x = event.getX(index)
                val y = event.getY(index)
                val decoded = if (id < MAX_POINTERS) decode(x, y, rest) else null
                // Position de la frappe pour le modèle spatial : lettres et touches de fonction apprises, tapées sur la
                // disposition principale (`TapOffset.of` rend null pour les autres touches).
                val offset = if (decoded?.key != null && !symbolsShown && extreme == null) {
                    TapOffset.of(x, y - layerTopPx, rest.rows[decoded.rowIndex][decoded.keyIndex])
                } else {
                    null
                }
                val key = decoded?.key ?: if (id < MAX_POINTERS) lastPressedKey(id) else null
                // Glisser vers le haut : majuscule sur une lettre (§5.7), suggestion centrale sur l'espace (§5.9).
                val swipeUp = id < MAX_POINTERS && downKey[id]?.kind?.let { it in SWIPE_UP_KINDS } == true &&
                    downY[id] - y > rowHeightPx * SWIPE_UP_ROWS
                val target = if (swipeUp) downKey[id] else key
                if (id < MAX_POINTERS) {
                    press(id, NONE, NONE)
                    downKey[id] = null
                }
                pointerUp(now)
                invalidate()
                if (target != null && !swipeUp) {
                    describeExtremeTap(x, y - layerTopPx, decoded, rest)
                    if (reportLetterTaps) describeLetterTap(x, y - layerTopPx, decoded, rest)
                }
                if (target != null) dispatch(target, swipeUp, if (swipeUp) null else offset)
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelGlide()
                ignoredPointers = 0
                pressedRow.fill(NONE)
                pressedKey.fill(NONE)
                downKey.fill(null)
                drags.fill(null)
                barPointer = NONE
                barPressed = NONE
                removeCallbacks(barLongPress)
                buttonPointer = NONE
                buttonId = NONE
                buttonLongPressed = false
                removeCallbacks(toggleLongPress)
                drawerPointer = NONE
                drawerPressed = NONE
                drawerDragging = false
                cancelPendingPopup()
                closePopup()
                cancelPointers(now)
                invalidate()
            }
            else -> return false
        }
        return true
    }

    /** Doigt du tiroir en [x] : au-delà du seuil, la rangée défile et la case enfoncée est abandonnée. */
    private fun onDrawerMove(x: Float) {
        if (!drawerDragging && kotlin.math.abs(x - drawerDownX) > touchSlop) {
            drawerDragging = true
            drawerPressed = NONE
        }
        if (drawerDragging) {
            drawerScroll = (drawerScroll - (x - drawerLastX)).coerceIn(0f, drawerMaxScroll())
        }
        drawerLastX = x
        invalidate()
    }

    /**
     * Pointeur [id] en `(x, y)` pendant un geste d'édition possible : vrai si le geste est actif (le
     * déplacement ne doit plus changer la touche enfoncée). Chaque pas donne un léger retour haptique.
     */
    private fun onDrag(id: Int, x: Float, y: Float): Boolean {
        val drag = drags[id] ?: return false
        val steps = drag.move(x, y)
        if (!drag.active) return false
        if (id == longPressPointer) cancelPendingPopup()
        if (steps != 0) {
            when (downKey[id]?.kind) {
                KeyKind.SPACE -> listener?.onCursorSteps(steps)
                // Seul le glissement vers la gauche efface ; revenir vers la droite ne restaure rien.
                KeyKind.BACKSPACE -> repeat(-steps) { listener?.onDeleteWord() }
                else -> Unit
            }
            if (haptics != HapticLevel.OFF) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        return true
    }

    /**
     * Vrai si un glissement peut partir de [key] (§5.16) : une lettre du clavier affiché, sans TalkBack. En mode extrême, sur
     * la seule disposition classique et tant que toutes les lettres sont là : en début de mot, ou `✦` verrouillé.
     */
    private fun canGlideFrom(key: Key?): Boolean {
        if (!glideAllowed || touchExploration || symbolsShown || key?.kind != KeyKind.LETTER) return false
        val extreme = extreme ?: return true
        return fieldKeyboard.extremeKind == ExtremeLayoutKind.CLASSIC && (extreme.isWordStart || extreme.free == FreeMode.LOCKED)
    }

    /** Ajoute au tracé les positions reçues ; vrai si le geste est un glissement : la touche de départ n'est alors plus tapée. */
    private fun onGlideMove(event: MotionEvent, index: Int, id: Int): Boolean {
        val wasActive = glide.active
        val known = if (wasActive) glide.count else 0
        // Le lever du doigt répète la dernière position connue ; il n'a pas d'historique.
        for (h in 0 until event.historySize) glide.add(event.getHistoricalX(index, h), event.getHistoricalY(index, h))
        glide.add(event.getX(index), event.getY(index))
        if (!glide.active) return false
        if (!wasActive) {
            cancelPendingPopup()
            press(id, NONE, NONE)
            glidePath.moveTo(glide.x(0), glide.y(0))
        }
        for (i in known until glide.count) glidePath.lineTo(glide.x(i), glide.y(i))
        invalidate()
        return true
    }

    /** Doigt [id] levé à la fin d'un glissement : le tracé est transmis, puis oublié par la vue. */
    private fun finishGlide(id: Int, now: Long) {
        // Les touches visées sont celles affichées, figées depuis l'appui ; en mode extrême, elles ne bougent pas.
        val geometry = if (activeExtreme() != null) restGeometry else displayedGeometry
        val trace = geometry?.let { glide.trace(it, layerTopPx) }
        val upKey = if (glide.isUpStroke) downKey.getOrNull(id) else null
        clearGlide()
        if (id < MAX_POINTERS) {
            downKey[id] = null
            drags[id] = null
        }
        pointerUp(now)
        invalidate()
        if (trace != null) listener?.onGlide(trace, upKey)
    }

    /** Abandonne le glissement en cours ; s'il était commencé, son doigt ne tapera rien en se levant. */
    private fun cancelGlide() {
        if (glide.active) {
            ignorePointer(glidePointer)
            pointerUp(now())
            invalidate()
        }
        clearGlide()
    }

    private fun clearGlide() {
        glidePointer = NONE
        glide.clear()
        glidePath.reset()
    }

    private fun ignorePointer(id: Int) {
        ignoredPointers = ignoredPointers or pointerBit(id)
    }

    /** Bit de l'identifiant de pointeur [id] (au plus 31 sous Android). */
    private fun pointerBit(id: Int): Int = 1 shl id

    /**
     * Annonce à l'écouteur la frappe de lettre ([x], [y]) du mode extrême (§5.15, issue #106) : décodée comme [decoded], dans la
     * géométrie au repos [rest]. Elle est informative si le mode n'est pas libre, si le tap n'a pas été redistribué (zone
     * élargie) et s'il s'agit de la première lettre du mot ou d'une lettre qui avait une voisine active.
     */
    private fun describeExtremeTap(x: Float, y: Float, decoded: DecodedTap?, rest: KeyboardGeometry) {
        val keyboard = activeExtreme() ?: return
        val key = decoded?.key ?: return
        if (key.kind != KeyKind.LETTER && key.kind != KeyKind.CONTEXT_SIGN) return
        val letter = key.label.singleOrNull() ?: return
        val cells = extremeCells?.takeIf { it.geometry === rest } ?: ExtremeCells(rest).also { extremeCells = it }
        val informative = extremeLearning && key.kind == KeyKind.LETTER && keyboard.free == FreeMode.MAGIC && !extremeDecoding.redistributed &&
            (keyboard.isWordStart || cells.hasActiveNeighbour(letter, keyboard.activeMask))
        listener?.onExtremeTap(ExtremeTapInfo(cells, x, y, letter, informative))
    }

    /** Annonce la frappe de lettre ([x], [y]) du clavier normal, dans la géométrie au repos [rest] (issue #107). */
    private fun describeLetterTap(x: Float, y: Float, decoded: DecodedTap?, rest: KeyboardGeometry) {
        if (extreme != null || symbolsShown) return
        val key = decoded?.key ?: return
        if (key.kind != KeyKind.LETTER) return
        listener?.onLetterTap(rest, x, y, key.label.singleOrNull() ?: return)
    }

    private fun dispatch(key: Key, upper: Boolean, offset: TapOffset?) {
        when (key.kind) {
            KeyKind.SYMBOLS -> {
                listener?.onLayerKey(key, offset)
                showSymbols(true)
            }
            KeyKind.LETTERS -> {
                listener?.onLayerKey(key, null)
                showSymbols(false)
            }
            else -> listener?.onKey(key, upper, offset)
        }
    }

    /** Retour haptique d'un appui (§14), selon l'intensité choisie et le réglage système. */
    private fun hapticTap() {
        val constant = when (haptics) {
            HapticLevel.OFF -> return
            HapticLevel.LIGHT -> HapticFeedbackConstants.CLOCK_TICK
            HapticLevel.MEDIUM -> HapticFeedbackConstants.KEYBOARD_TAP
            HapticLevel.STRONG -> HapticFeedbackConstants.LONG_PRESS
        }
        performHapticFeedback(constant)
    }

    /** Appui long sur `>` (tiroir fermé) : ouvre le panneau du presse-papiers ; sur la puce `📋` : efface son texte. */
    private val toggleLongPress = Runnable {
        if (buttonPointer == NONE || drawerOpen) return@Runnable
        buttonLongPressed = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (buttonId == BUTTON_TOGGLE) showClipboard() else deletePressedClip()
    }

    /** Appui long sur un texte du panneau du presse-papiers : l'efface ; le relâchement ne colle rien. */
    private val clipCellLongPress = Runnable {
        if (gridPanel !== clipPanel) return@Runnable
        clipPanel.cancel()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        deletePressedClip()
    }

    private fun scheduleClipCellDelete(panel: EmojiPanel, x: Float, y: Float) {
        removeCallbacks(clipCellLongPress)
        if (panel !== clipPanel) return
        pressedClip = panel.pageItems().getOrNull(panel.cellAt(x, y)) ?: return
        panelDownX = x
        panelDownY = y
        postDelayed(clipCellLongPress, longPressMs)
    }

    private fun deletePressedClip() {
        val text = pressedClip ?: return
        pressedClip = null
        listener?.onClipDelete(text)
        accessibility.invalidateNodes()
        invalidate()
    }

    private val barLongPress = Runnable {
        val item = barPressed
        if (item == NONE || barItems.getOrNull(item) == null) return@Runnable
        barLongPressed = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        listener?.onBarItemLongPress(item)
    }

    private fun scheduleLongPress(id: Int, key: Key?, x: Float, y: Float) {
        cancelPendingPopup()
        if (key == null || popupFor(key).isEmpty()) return
        longPressPointer = id
        longPressKey = key
        longPressX = x
        longPressY = y
        postDelayed(longPress, longPressMs)
    }

    private fun cancelPendingPopup() {
        removeCallbacks(longPress)
        longPressPointer = NONE
        longPressKey = null
    }

    private fun movedTooFar(x: Float, y: Float): Boolean =
        kotlin.math.abs(x - longPressX) > touchSlop * 2 || kotlin.math.abs(y - longPressY) > touchSlop * 2

    private fun popupFor(key: Key): List<PopupItem> {
        // Pas de menu d'appui long sur les pavés (aucune couche) ; menu des langues seulement avec la barre.
        if (fieldKeyboard.symbols == null) return emptyList()
        val menu = if (symbolsShown) SymbolsMenu.NONE else fieldKeyboard.symbolsMenu
        val bar = fieldKeyboard.showsBar
        return KeyPopups.forKey(key, shift != ShiftState.OFF, if (bar) languages else emptyList(), menu, emoji = bar && fieldKeyboard.tools, accentLanguages = languages, signs = contextSigns)
    }

    private fun openPopup() {
        val key = longPressKey ?: return
        val items = popupFor(key)
        if (items.isEmpty()) return
        cancelGlide()
        popupItems = items
        popupPointer = longPressPointer
        val wide = items.any { it.label.length > 2 }
        popupItemWidth = min(width.toFloat() / items.size, (if (wide) POPUP_WIDE_DP else POPUP_ITEM_DP) * density)
        // La première case sous le doigt : un appui long relâché sans glisser choisit la variante la plus courante.
        popupLeft = KeyPopups.popupLeft(longPressX + (items.size - 1) * popupItemWidth / 2f, popupItemWidth, items.size, width.toFloat())
        val row = rowOf(longPressY)
        popupTop = maxOf(0f, layerTopPx + row * (rowHeightPx + rowGapPx) - rowHeightPx - rowGapPx)
        popupSelected = KeyPopups.indexAt(longPressX, popupLeft, popupItemWidth, items.size)
        longPressPointer = NONE
        longPressKey = null
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private fun rowOf(y: Float): Int =
        ((y - layerTopPx) / (rowHeightPx + rowGapPx)).toInt().coerceIn(0, keyboardLayout.rows.size - 1)

    private fun commitPopup() {
        val selected = popupItems.getOrNull(popupSelected)
        closePopup()
        invalidate()
        val action = selected?.action ?: return
        when (action) {
            PopupAction.PcKeys -> showPcKeys()
            PopupAction.EmojiPanel -> showEmoji(true)
            PopupAction.Clipboard -> showClipboard()
            else -> listener?.onPopup(action)
        }
    }

    private fun closePopup() {
        popupItems = emptyList()
        popupPointer = NONE
        popupSelected = NONE
    }

    private fun displayedGeometry(rest: KeyboardGeometry): KeyboardGeometry =
        KeyboardGeometry.compute(keyboardLayout, rest.width, rest.rowHeight, rest.rowGap, keyboard.frame.widthsByRow())

    /** Résultat du décodage au point `(x, y)` de la vue (tampon réutilisé), ou `null` hors du clavier. */
    private fun decode(x: Float, y: Float, rest: KeyboardGeometry): DecodedTap? {
        activeExtreme()?.let { return if (it.decode(x, y - layerTopPx, rest, extremeDecoding)) extremeDecoding else null }
        val displayed = displayedGeometry ?: return null
        return keyboard.decode(x, y - layerTopPx, displayed, rest)
    }

    /** Dernière touche enfoncée par le pointeur [id] (relèvement hors du clavier). */
    private fun lastPressedKey(id: Int): Key? {
        val row = pressedRow[id]
        return if (row == NONE) null else keyboardLayout.rows[row].keys[pressedKey[id]]
    }

    private fun press(pointerId: Int, row: Int, index: Int) {
        if (pointerId >= MAX_POINTERS || (pressedRow[pointerId] == row && pressedKey[pointerId] == index)) return
        pressedRow[pointerId] = row
        pressedKey[pointerId] = index
        invalidate()
    }

    companion object {
        /** Indicateur de la majuscule verrouillée. */
        private const val CAPS_LOCK: String = KeyPopups.CAPS_LOCK_LABEL

        private const val MAX_POINTERS = 10
        private const val NONE = -1
        private const val CENTER_SLOT = 1
        private const val EDGE_UNITS = 0.001f
        private const val KEY_INSET_DP = 2f
        private const val KEY_CORNER_DP = 6f
        private const val LETTER_TEXT_SP = 22f
        private const val FUNCTION_TEXT_SP = 15f
        private const val SMALL_TEXT_SP = 10f
        private const val BAR_TEXT_SP = 16f
        private const val BAR_PADDING_DP = 3f
        private const val SMALL_MARGIN_DP = 3f

        /** Marge horizontale de chaque côté d'un libellé de touche, en plus du retrait de la touche (issue #142). */
        private const val KEY_LABEL_MARGIN_DP = 1f

        /** Écart minimal entre l'encre d'un libellé et celle du signe du coin. */
        private const val CORNER_GAP_DP = 1f
        private const val MIN_BAR_SCALE = 0.6f
        private const val POPUP_ITEM_DP = 40f
        private const val POPUP_WIDE_DP = 64f

        /** Grille du presse-papiers (issue #35). */
        private const val CLIP_COLUMNS = 2
        private const val CLIP_ROWS = 3

        /** Asset des émojis (`:tools:buildEmoji`, §5.11). */
        private const val EMOJI_ASSET = "emoji.txt"

        /** Taille des émojis du panneau. */
        private const val EMOJI_TEXT_SP = 24f

        /** Largeur du bouton `>` / `<` du tiroir (issue #70) et libellés des deux états. */
        private const val DRAWER_BUTTON_DP = 40f
        private const val DRAWER_OPEN_LABEL = ">"
        private const val DRAWER_CLOSE_LABEL = "<"

        /** Largeur d'une case du tiroir : icône (un signe) ou texte (« Classique »). */
        private const val DRAWER_ICON_DP = 48f
        private const val DRAWER_TEXT_DP = 72f

        /** Durée du glissement du tiroir, avant l'échelle d'animation du système. */
        private const val DRAWER_ANIM_MS = 160f

        /** Boutons de la barre suivis par pointeur. */
        private const val BUTTON_TOGGLE = 0
        private const val BUTTON_CHIP = 1

        /** Puce `📋` : part maximale de la largeur de la vue et marge intérieure (§5.13). */
        private const val CLIP_CHIP_MAX_SHARE = 0.34f
        private const val CHIP_PADDING_DP = 8f
        private const val SWIPE_UP_ROWS = 0.6f

        /** Gestes d'édition (§5.9) : touches concernées, seuil d'activation et longueur d'un pas, en unités. */
        private val DRAG_KINDS = setOf(KeyKind.SPACE, KeyKind.BACKSPACE)
        private const val DRAG_ACTIVATION_UNITS = 0.6f
        private const val CURSOR_STEP_UNITS = 0.4f
        private const val WORD_STEP_UNITS = 0.8f

        /** Touches qui réagissent au glissement vers le haut. */
        private val SWIPE_UP_KINDS = setOf(KeyKind.LETTER, KeyKind.SPACE)
        private const val FOCUS_STROKE_DP = 3f

        /** Trait du glissement (§5.16). */
        private const val GLIDE_STROKE_DP = 5f
        private const val GLIDE_ALPHA = 150
    }
}
