package nextglyph.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import nextglyph.engine.lm.NeuralLmFormatException
import nextglyph.engine.lm.NeuralLm
import nextglyph.engine.lm.NeuralSlots
import nextglyph.engine.pack.PackFormat
import nextglyph.engine.pack.PackSpec
import nextglyph.engine.lm.BackgroundRanker
import nextglyph.engine.adapt.DistributionSource
import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.clipboard.ClipboardHistory
import nextglyph.engine.clipboard.RecentClip
import nextglyph.engine.contacts.ContactName
import nextglyph.engine.emoji.EmojiRecents
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeTapInfo
import nextglyph.engine.extreme.ProtectedLetters
import nextglyph.engine.glide.GlideFormatException
import nextglyph.engine.glide.GlideLayout
import nextglyph.engine.glide.GlideNetwork
import nextglyph.engine.glide.GlideQueue
import nextglyph.engine.glide.GlideRequest
import nextglyph.engine.glide.GlideTrace
import nextglyph.engine.glide.GlideTyper
import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.input.ContextAction
import nextglyph.engine.input.NavCommand
import nextglyph.engine.input.NavKey
import nextglyph.engine.input.NavSelection
import nextglyph.engine.input.PcKey
import nextglyph.engine.input.PcKeyEvent
import nextglyph.engine.input.PcModifier
import nextglyph.engine.input.PcModifiers
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.learn.LearnedData
import nextglyph.engine.lexicon.EnglishVariant
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lexicon.LoadedVariant
import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.lexicon.SpellingVariantsException
import nextglyph.engine.ngram.NextWordPredictor
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.InMemoryRejectionStore
import nextglyph.engine.profile.DecimalSeparatorPolicy
import nextglyph.engine.profile.FieldKey
import nextglyph.engine.profile.InputProfileResolver
import nextglyph.engine.session.EnterKeyLabel
import nextglyph.engine.session.FieldKeyboard
import nextglyph.engine.session.InputSession
import nextglyph.engine.session.PopupAction
import nextglyph.engine.session.PredictionStack
import nextglyph.engine.session.SessionField
import nextglyph.engine.session.SessionLearning
import nextglyph.engine.session.TapOffset
import nextglyph.ime.contacts.ContactsRepository
import nextglyph.ime.learn.LearnedStore
import nextglyph.ime.lexicon.AssetLexicons
import nextglyph.ime.lexicon.LexiconLoader
import nextglyph.ime.settings.AppLocale
import nextglyph.ime.settings.KeyboardSettings
import nextglyph.ime.settings.SettingsActivity
import nextglyph.ime.view.KeyboardView
import java.util.Locale
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import nextglyph.engine.training.KeyCells
import nextglyph.engine.training.LanguageOverride
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.TrainingTap
import nextglyph.engine.training.forTraining

/**
 * Service de méthode de saisie : câble la vue ([KeyboardView]) et l'éditeur du champ
 * ([InputConnectionTarget]) à la session de saisie du moteur ([InputSession]), qui décide de tout
 * (spec §4 à §10, §11.2, §13, §14).
 *
 * - Les lexiques des deux langues sont chargés en arrière-plan au démarrage ; le clavier reste neutre
 *   et sans suggestions tant qu'ils ne sont pas prêts.
 * - **Prédicteurs** ([PredictionStack]) : lexiques des langues actives, mots appris (§10.5) et noms des
 *   contacts (§6.3), reconstruits en arrière-plan quand l'un d'eux change, puis installés dans la session.
 * - **Apprentissage** ([LearnedStore]) : chargé au démarrage, enregistré quelques secondes après un
 *   changement et à la sortie du champ, en arrière-plan ; rien n'est appris en incognito, mot de passe,
 *   e-mail, URL ni dans les pavés (`LearningPolicy`).
 * - **Réglages** (§14) : relus et appliqués à chaque modification, sans redémarrer le clavier.
 * - Mot de passe, code PIN et pavés : aucune lecture du champ (sauf le séparateur décimal, §8.1).
 * - Aucun texte saisi ni nom de contact n'est journalisé (§12).
 */
class NextglyphInputMethodService : InputMethodService() {

    private val target = InputConnectionTarget { currentInputConnection }
    private val session = InputSession(target)
    private val source = DistributionSource { prefix -> session.distribution(prefix) }
    private val extremeSource = DistributionSource { prefix -> session.typingDistribution(prefix) }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var services: AppServices
    private var settings = KeyboardSettings()
    private var keyboardView: KeyboardView? = null
    private var layoutKind = LayoutKind.QWERTY
    private var lexicons: Map<String, LexiconSet>? = null
    private val loadedVariant = LoadedVariant()
    private var worker: ExecutorService? = null
    private var loader: LexiconLoader<Map<String, LexiconSet>>? = null
    private var nextWordModels: Map<String, NgramModel> = emptyMap()
    private var nextWordLoader: LexiconLoader<Map<String, NgramModel>>? = null

    // Second avis neuronal (§5.5) : son fil n'existe que tant que le réglage est actif.
    private var neuralWorker: ExecutorService? = null
    private var neuralSlots: NeuralSlots? = null
    private val neuralInstalled = HashSet<String>()

    // Saisie par glissement (§5.16) : son fil et son modèle n'existent que tant que le réglage est actif.
    private var glideWorker: ExecutorService? = null
    private var glideQueue: GlideQueue? = null
    private var glideNetwork: GlideNetwork? = null
    private var glideTyper: GlideTyper? = null
    private var glideReady = false

    /** Génération de la dernière reconstruction demandée : un résultat plus ancien est ignoré. */
    private var stackGeneration = 0
    private var lexiconRevision = Long.MIN_VALUE
    private var learnedRevision = Long.MIN_VALUE
    private var resetLanguage = false

    /** Mémoire volatile du séparateur décimal accepté par chaque champ (§8.1). */
    private var decimalPolicy = DecimalSeparatorPolicy()
    private var decimalPreferred = ','
    private var systemLocales = SystemLocaleTracker()

    // Champ courant : clavier, comportement de la session et clé (paquet + id) pour le séparateur décimal.
    private var fieldKeyboard = FieldKeyboard.of(SessionField.DEFAULT.profile, layoutKind)

    /** Options du champ d'entraînement de l'application (issue #107), `null` partout ailleurs. */
    private var training: TrainingFieldOptions? = null
    private val languageOverride = LanguageOverride()
    private var field = SessionField.DEFAULT
    private var fieldKey = FieldKey("", 0)
    private var fieldInputType = 0

    /** Modificateurs collants du panneau PC (§5.10). */
    private val pcModifiers = PcModifiers()

    /** Historique du presse-papiers (issue #35), en mémoire seulement. */
    private val clipHistory = ClipboardHistory()

    /** Fraîcheur du dernier texte copié (puce `📋` de la barre, issue #70) : horodatage en mémoire seulement. */
    private val recentClip = RecentClip({ SystemClock.elapsedRealtime() })
    private val refreshClipChip = Runnable { updateClipChip() }
    private var clipboard: ClipboardManager? = null
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { onClipChanged() }

    /** Mode Sélection du panneau Navigation (issue #37). */
    private val navSelection = NavSelection()

    /** Émojis récents (§5.11), enregistrés dans les préférences ; jamais alimentés sans apprentissage. */
    private var emojiRecents = EmojiRecents()

    private val save = Runnable { services.learned.saveIfChanged() }

    private val preferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // Paquet de dictionnaires installé ou retiré depuis les réglages (§10.7) : lexiques et modèles repartent.
        if (key == KeyboardSettings.KEY_DICTIONARIES_GENERATION) reloadDictionaries()
        applySettings()
    }
    private val learnedListener = LearnedStore.Listener { data -> onLearnedChanged(data) }
    private val contactsListener = ContactsRepository.Listener { _ -> rebuildPredictors() }

    /** Locale du système, non celle de l'interface (§14) : disposition, langue de départ et séparateur décimal en dépendent. */
    private fun systemLocale() = SystemLocales.primary(this)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        services = AppServices.get(this)
        val locale = systemLocale()
        decimalPreferred = DecimalSeparators.preferred(locale)
        decimalPolicy = DecimalSeparatorPolicy(decimalPreferred)
        systemLocales = SystemLocaleTracker(SystemLocales.tags(this))
        settings = services.settings
        layoutKind = settings.layoutFor(locale?.language)
        // Publiée dès maintenant : les jeux rangent leurs scores sous la disposition affichée, avant même un premier champ.
        services.trainingLayout = layoutKind
        fieldKeyboard = FieldKeyboard.of(SessionField.DEFAULT.profile, layoutKind, textRowHeightDp = settings.rowHeightDp.toFloat(), wideSpace = wideSpace(), extreme = extremeKind())
        session.setEditConfig(settings.editConfig)
        session.onStateChanged = { state ->
            keyboardView?.setState(state)
            onLearningEvent()
        }
        session.onWordReplaced = { word -> keyboardView?.announceInserted(word) }
        session.stats = services.stats
        session.heatmap = services.heatmap
        session.textShortcuts = services.shortcuts.shortcuts
        services.shortcuts.load()
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "nextglyph-lexicon").apply { isDaemon = true } }
        worker = executor
        // Les deux chargeurs lisent le paquet de dictionnaires installé (§10.7) sur le fil d'arrière-plan, au moment
        // de chaque chargement : un paquet installé ensuite est pris en compte par reloadDictionaries().
        loader = LexiconLoader(
            { key: String -> dictionarySource(keyVariant(key)).openAll(keyLanguages(key)) },
            executor,
        ) { handler.post(it) }
        // Modèles du mot suivant (#51) : chargés à part ; un modèle illisible désactive cette fonction pour sa langue seule.
        nextWordLoader = LexiconLoader(
            { key: String ->
                dictionarySource(keyVariant(key)).openNextWords(keyLanguages(key)) { language, error ->
                    Log.w(LOG_TAG, "Modèle du mot suivant illisible ($language) : prédiction du mot suivant désactivée", error)
                }
            },
            executor,
        ) { handler.post(it) }
        loadDictionaries()
        updateNeural()
        updateGlide()
        services.preferences.registerOnSharedPreferenceChangeListener(preferencesListener)
        services.learned.addListener(learnedListener)
        services.contacts.addListener(contactsListener)
        services.learned.load()
        services.syncContacts()
        emojiRecents = EmojiRecents.parse(services.preferences.getString(KEY_EMOJI_RECENTS, null))
        clipboard = getSystemService(ClipboardManager::class.java)?.also { it.addPrimaryClipChangedListener(clipListener) }
    }

    /** Dictionnaires du paquet installé s'il y en a un, sinon de l'APK ; un fichier de paquet illisible est journalisé. À appeler hors du fil principal. */
    private fun dictionarySource(variant: EnglishVariant) = AssetLexicons(
        assets,
        services.packs.current(),
        installedLanguagePacks(),
        englishVariant = variant,
        onPackFailure = { language, error ->
            Log.w(LOG_TAG, "Paquet de dictionnaires illisible ($language) : dictionnaires de l'application utilisés", error)
        },
        onBritishFailure = ::logBritishFailure,
    )

    private fun logBritishFailure(error: Exception) {
        Log.w(LOG_TAG, "Fichiers britanniques illisibles : anglais américain utilisé", error)
    }

    /** Variante anglaise effective de [of] : réglage, sinon locales du système (issue #81). */
    private fun englishVariant(of: KeyboardSettings = settings): EnglishVariant =
        of.englishVariantFor(SystemLocales.tags(this))

    /** La clé d'un chargement porte les langues et la variante : les lire ailleurs, hors du fil principal, serait fragile. */
    private fun keyLanguages(key: String) = key.substringBefore(VARIANT_SEPARATOR).split(LANGUAGE_SEPARATOR)

    private fun keyVariant(key: String) = EnglishVariant.fromCode(key.substringAfter(VARIANT_SEPARATOR)) ?: EnglishVariant.US

    /** Paquets de langue installés (espagnol, néerlandais), par langue. À appeler hors du fil principal. */
    private fun installedLanguagePacks() =
        services.languagePacks.mapNotNull { (language, store) -> store.current()?.let { language to it } }.toMap()

    /** Demande les lexiques et les modèles du mot suivant de toutes les langues, en arrière-plan. */
    private fun loadDictionaries() {
        val variant = englishVariant()
        loadedVariant.load(variant)
        val key = LexiconLanguage.SUPPORTED.joinToString(LANGUAGE_SEPARATOR) + VARIANT_SEPARATOR + variant.code
        loader?.load(key) { _, sets ->
            lexicons = sets
            rebuildPredictors()
        }
        nextWordLoader?.load(key) { _, models ->
            nextWordModels = models ?: emptyMap()
            session.setNextWordModels(nextWordModels)
            rebuildGlideTyper()
        }
    }

    /** Paquet de dictionnaires installé ou retiré : abandonne les chargements en cours et repart de la source à jour. */
    private fun reloadDictionaries() {
        loader?.cancel()
        nextWordLoader?.cancel()
        loadDictionaries()
        // Modèle neuronal installé ou retiré.
        updateNeural()
    }

    override fun onDestroy() {
        if (::services.isInitialized) services.trainingExtremeShown = { null }
        clipboard?.removePrimaryClipChangedListener(clipListener)
        services.saveStats()
        services.saveHeatmap()
        clipHistory.clear()
        recentClip.clear()
        handler.removeCallbacks(refreshClipChip)
        services.preferences.unregisterOnSharedPreferenceChangeListener(preferencesListener)
        services.learned.removeListener(learnedListener)
        services.contacts.removeListener(contactsListener)
        handler.removeCallbacks(save)
        services.learned.saveIfChanged()
        loader?.cancel()
        nextWordLoader?.cancel()
        worker?.shutdownNow()
        // Pas de rafraîchissement de la session pendant la destruction.
        neuralWorker?.shutdownNow()
        neuralWorker = null
        stopGlide()
        decimalPolicy.clear()
        super.onDestroy()
    }

    override fun onCreateInputView(): View = KeyboardView(this).apply {
        setKeyboard(fieldKeyboard, EnterKeyLabel.of(field.enter))
        adaptationAllowed = field.adaptation
        adaptationMode = settings.adaptationMode
        haptics = settings.haptics
        prudence = settings.prudence
        protection = ProtectedLetters { session.protectedLetters(it) }
        bottomMarginDp = settings.bottomMarginDp
        services.learned.data?.let { spatialModel = it.spatial }
        languages = session.predictor?.languages.orEmpty()
        recentEmojis = emojiRecents.list
        clipTexts = clipHistory.list
        recentClipText = currentRecentClip()
        listener = object : KeyboardView.Listener {
            // Le mot glissé encore en cours de lecture est inséré avant toute autre action (settled).
            override fun onKey(key: Key, upper: Boolean, offset: TapOffset?) = settled { onKeyPressed(key, upper, offset) }

            override fun onLayerKey(key: Key, offset: TapOffset?) = settled { session.onLayerKey(key, offset) }

            override fun onExtremeTap(tap: ExtremeTapInfo) = settled {
                session.onExtremeTap(tap)
                publishTrainingTap { TrainingTap.extreme(tap) }
            }

            override fun onLetterTap(geometry: KeyboardGeometry, x: Float, y: Float, letter: Char) = settled {
                publishTrainingTap { TrainingTap.normal(KeyCells(geometry), x, y, letter) }
            }

            override fun onPopup(action: PopupAction) = settled { runPopup(action) }

            private fun runPopup(action: PopupAction) = when (action) {
                is PopupAction.Text -> onPopupText(action.text)
                is PopupAction.LockLanguage -> languageOverride.userLock(session, action.language)
                PopupAction.CapsLock -> session.toggleCapsLock()
                PopupAction.FreeLock -> session.onFreeKeyLongPress()
                is PopupAction.ClassicLayout -> switchClassic(action.enabled)
                PopupAction.OpenSettings -> openSettings()
                is PopupAction.SetAdaptation -> savePreference(KeyboardSettings.KEY_ADAPTATION, KeyboardSettings.storedName(action.mode))
                is PopupAction.SetLayout -> savePreference(KeyboardSettings.KEY_LAYOUT, KeyboardSettings.storedName(action.kind))
                // Le panneau PC est une couche de la vue, ouverte par la vue elle-même.
                PopupAction.PcKeys -> Unit
                // Le panneau des émojis aussi.
                PopupAction.EmojiPanel -> Unit
                PopupAction.Clipboard -> Unit
                // Le panneau Navigation aussi.
                PopupAction.NavKeys -> Unit
            }

            override fun onEmoji(emoji: String) = settled { onEmojiChosen(emoji) }

            override fun onClipText(text: String) = settled { session.onClipText(text) }

            override fun onClipDelete(text: String) = deleteClip(text)

            override fun onCursorSteps(steps: Int) = settled { moveCursor(steps) }

            override fun onDeleteWord() = settled { session.onDeleteWord() }

            override fun onBarItem(index: Int) = settledBar { session.onBarItem(index) }

            override fun onBarItemLongPress(index: Int) = settledBar { forgetSuggestion(index) }

            override fun onGlide(trace: GlideTrace, upKey: Key?) = settled { readGlide(trace, upKey) }
        }
        setSource(if (session.predictor != null) source else null, if (session.predictor != null) extremeSource else null)
        setState(session.state)
        keyboardView = this
        applyExtremeLearning()
        applyGlide()
    }

    /**
     * Presse-papiers modifié (issue #35) : le texte copié rejoint l'historique, sauf en incognito, dans un
     * champ qui ne lit pas le texte (mot de passe, pavés) ou s'il est marqué sensible. Lecture permise à l'IME
     * actif seulement ; une erreur de lecture est ignorée.
     */
    private fun onClipChanged() {
        if (field.profile.incognito || !field.profile.readsText) return
        val clip = runCatching { clipboard?.primaryClip }.getOrNull() ?: return
        if (clip.description?.extras?.getBoolean(EXTRA_IS_SENSITIVE) == true || clip.itemCount == 0) return
        val text = runCatching { clip.getItemAt(0).coerceToText(this)?.toString() }.getOrNull() ?: return
        // Même texte recopié : l'historique ne change pas, mais la copie est de nouveau récente.
        val added = clipHistory.add(text)
        if (added || clipHistory.list.firstOrNull() == text) recentClip.onCopied(text)
        if (added) keyboardView?.clipTexts = clipHistory.list
        updateClipChip()
    }

    /**
     * Effacement demandé par l'utilisateur (§5.13) : [text] quitte l'historique, la puce, et le presse-papiers
     * d'Android s'il s'y trouve encore. Les historiques d'autres applications (Samsung) restent hors de portée :
     * le message ne doit pas laisser croire le contraire.
     */
    private fun deleteClip(text: String) {
        clipHistory.remove(text)
        recentClip.forget(text)
        keyboardView?.clipTexts = clipHistory.list
        updateClipChip()
        val message = when (clearSystemClipboard(text)) {
            true -> R.string.clipboard_removed_system
            false -> R.string.clipboard_removed_keyboard
            null -> R.string.clipboard_removed_failed
        }
        Toast.makeText(this, getString(message), Toast.LENGTH_LONG).show()
    }

    /** Vide le presse-papiers d'Android s'il contient [text] : vrai si vidé, faux s'il contient autre chose, `null` en cas d'échec. */
    private fun clearSystemClipboard(text: String): Boolean? = runCatching {
        val manager = clipboard ?: return null
        val current = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (current != text) return false
        // `clearPrimaryClip` n'existe qu'à partir d'Android 9 : avant, un texte vide remplace le contenu.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) manager.clearPrimaryClip() else manager.setPrimaryClip(ClipData.newPlainText("", ""))
        true
    }.getOrNull()

    /** Texte récent à proposer, ou `null` : rien de copié depuis moins de deux minutes, ou champ en incognito. */
    private fun currentRecentClip(): String? =
        if (field.profile.incognito) null else recentClip.current(clipHistory.list.firstOrNull())

    /** Met à jour la puce `📋` de la vue et planifie son retrait à l'expiration des deux minutes. */
    private fun updateClipChip() {
        handler.removeCallbacks(refreshClipChip)
        val text = currentRecentClip()
        keyboardView?.recentClipText = text
        if (text != null) handler.postDelayed(refreshClipChip, recentClip.remainingMs(text))
    }

    /** Insère [emoji] et, hors incognito et champs sans apprentissage, le place en tête des récents. */
    private fun onEmojiChosen(emoji: String) {
        session.onEmoji(emoji)
        if (!field.profile.learning || field.profile.incognito) return
        emojiRecents.add(emoji)
        services.preferences.edit().putString(KEY_EMOJI_RECENTS, emojiRecents.serialize()).apply()
        keyboardView?.recentEmojis = emojiRecents.list
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // Réglages relus à chaque ouverture (issue #42) : une modification manquée par l'écouteur des
        // préférences (marge basse notamment) est appliquée ici plutôt qu'au prochain redémarrage du service.
        // La langue du système a pu changer sans que la configuration de l'application ne bouge (langue d'application).
        if (!followSystemLocale() && services.settings != settings) applySettings()
        keyboardView?.bottomMarginDp = settings.bottomMarginDp
        // La permission a pu être accordée ou retirée depuis les réglages du système.
        services.syncContacts()
        val key = FieldKey(info.packageName.orEmpty(), info.fieldId)
        // Champ redémarré (même champ, même type) : l'échappatoire choisie reste active.
        val keepClassic = restarting && fieldKeyboard.classic && key == fieldKey && info.inputType == fieldInputType
        fieldKey = key
        fieldInputType = info.inputType
        setTraining(trainingOptions(info))
        val profile = InputProfileResolver.resolve(info.inputType, info.imeOptions, info.privateImeOptions, settings.ignoreNoSuggestions)
        val enter = EnterBehaviorResolver.resolve(info.imeOptions, info.inputType)
        fieldKeyboard = FieldKeyboard.of(profile, layoutKind, decimalPolicy.separatorFor(key), settings.rowHeightDp.toFloat(), wideSpace(), extremeKind(), tools = training == null)
            .withClassic(keepClassic)
        pcModifiers.reset()
        showModifiers()
        navSelection.reset()
        keyboardView?.navSelecting = false
        // Nouveau champ : tiroir fermé, puce selon le profil (rien en incognito).
        keyboardView?.closeDrawer()
        startField(enter, info.initialSelStart, info.initialSelEnd)
        updateClipChip()
    }

    override fun onFinishInput() {
        services.saveStats()
        services.saveHeatmap()
        // Champ quitté : un tracé encore en lecture est abandonné, et les préfixes parcourus sont oubliés (§12).
        glideQueue?.cancel()
        glideTyper?.let { typer -> glideWorker?.execute(typer::forget) }
        session.onFinishInput()
        handler.removeCallbacks(save)
        if (::services.isInitialized) {
            services.learned.saveIfChanged()
            setTraining(null)
        }
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        session.onSelectionUpdate(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
    }

    /** Applique [fieldKeyboard] : comportement de la session, disposition et libellé de `↵`. */
    private fun startField(enter: EnterBehavior, selStart: Int, selEnd: Int) {
        glideQueue?.cancel()
        // Champ d'entraînement : la disposition suit le profil d'origine, la session ne corrige et n'apprend rien.
        val profile = fieldKeyboard.profile.let { if (training == null) it else it.forTraining() }
        field = SessionField(profile, enter, settings.autocommit, settings.prudence, settings.nextWord)
        session.textShortcuts = if (training == null) services.shortcuts.shortcuts else null
        if (training != null) {
            services.trainingLayout = fieldKeyboard.main.kind
            services.trainingExtremeShown = { keyboardView?.takeIf { it.extremeShown }?.let { extremeKind() } }
        }
        keyboardView?.let { view ->
            view.setKeyboard(fieldKeyboard, EnterKeyLabel.of(enter))
            view.resetAdaptation()
            view.adaptationAllowed = field.adaptation
        }
        session.onStartInput(field, selStart, selEnd)
        applyExtremeLearning()
        applyTrainingLanguage()
        keyboardView?.reportLetterTaps = training?.let { it.calibrate && it.disposition.extremeKind == null } == true
        applyGlide()
    }

    /** Case `⚙` du tiroir (issue #27, #70) : ouvre l'activité des réglages. */
    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Réglages rapides du tiroir : enregistre un réglage, appliqué aussitôt par l'écouteur des préférences (§14). */
    private fun savePreference(key: String, value: String) {
        services.preferences.edit().putString(key, value).apply()
    }

    /** Échappatoire « Disposition classique » (§4) : bascule, ou retour à la disposition du champ. */
    private fun switchClassic(enabled: Boolean) {
        // La disposition d'un champ d'entraînement est imposée : la mesure porte sur elle.
        if (training != null) return
        val next = fieldKeyboard.withClassic(enabled)
        if (next === fieldKeyboard) return
        session.onFinishInput()
        fieldKeyboard = next
        startField(field.enter, -1, -1)
    }

    private fun onKeyPressed(key: Key, upper: Boolean, offset: TapOffset?) {
        when (key.kind) {
            KeyKind.SHIFT -> session.onShiftKey(SystemClock.uptimeMillis(), ViewConfiguration.getDoubleTapTimeout().toLong())
            KeyKind.FREE -> session.onFreeKey(SystemClock.uptimeMillis(), ViewConfiguration.getDoubleTapTimeout().toLong())
            KeyKind.DECIMAL -> onDecimalKey()
            KeyKind.SPACE -> if (upper) session.onSpaceSwipeUp() else session.onKey(key, upper, offset)
            KeyKind.PC -> onPcKey(key)
            KeyKind.NAV -> onNavKey(key)
            else -> if (!sendModified(key)) session.onKey(key, upper, offset)
        }
    }

    /** Touche du panneau PC (§5.10) : événement clavier, ou bascule de `Ctrl` / `Alt`. */
    private fun onPcKey(key: Key) {
        val pc = PcKey.of(key.label) ?: return
        pcModifiers.press(pc, SystemClock.uptimeMillis(), ViewConfiguration.getDoubleTapTimeout().toLong())?.let(::sendKeyEvent)
        showModifiers()
    }

    /** Lettre ou chiffre tapé pendant qu'un modificateur PC est actif : `Ctrl+C`... (§5.10). Vrai si envoyé. */
    private fun sendModified(key: Key): Boolean {
        if (key.kind != KeyKind.LETTER && key.kind != KeyKind.CHARACTER) return false
        val event = key.label.singleOrNull()?.let(pcModifiers::character) ?: return false
        sendKeyEvent(event)
        showModifiers()
        return true
    }

    private fun sendKeyEvent(event: PcKeyEvent) {
        val connection = currentInputConnection ?: return
        // Le mot en cours est validé tel quel : l'événement agit sur le texte réel du champ.
        connection.finishComposingText()
        val now = SystemClock.uptimeMillis()
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, event.keyCode, 0, event.meta))
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, event.keyCode, 0, event.meta))
    }

    /** Touche du panneau Navigation (issue #37) : événement clavier, ou action d'édition de l'éditeur. */
    private fun onNavKey(key: Key) {
        val nav = NavKey.of(key.label) ?: return
        when (val command = navSelection.press(nav)) {
            is NavCommand.Event -> sendKeyEvent(command.event)
            is NavCommand.Context -> currentInputConnection?.let { connection ->
                connection.finishComposingText()
                connection.performContextMenuAction(
                    when (command.action) {
                        ContextAction.SELECT_ALL -> android.R.id.selectAll
                        ContextAction.COPY -> android.R.id.copy
                        ContextAction.CUT -> android.R.id.cut
                        ContextAction.PASTE -> android.R.id.paste
                    },
                )
            }
            null -> Unit
        }
        keyboardView?.navSelecting = navSelection.selecting
    }

    /** Glisser sur l'espace (§5.9) : flèches gauche ou droite, une par pas, comme sur un clavier physique. */
    private fun moveCursor(steps: Int) {
        val key = if (steps < 0) PcKey.LEFT else PcKey.RIGHT
        repeat(kotlin.math.abs(steps)) { sendKeyEvent(PcKeyEvent(key.keyCode, 0)) }
    }

    private fun showModifiers() {
        keyboardView?.activeModifiers = PcModifier.entries.filter { pcModifiers.state(it) != PcModifiers.State.OFF }.toSet()
    }

    private fun onDecimalKey() {
        session.onDecimalSeparator(decimalPolicy, fieldKey)
        // Repli appris (le champ refuse la virgule) : la touche affiche désormais le séparateur accepté.
        showDecimalSeparator()
    }

    private fun showDecimalSeparator() {
        val labelled = fieldKeyboard.withDecimalLabel(decimalPolicy.separatorFor(fieldKey))
        if (labelled !== fieldKeyboard) {
            fieldKeyboard = labelled
            keyboardView?.setKeyboard(labelled, EnterKeyLabel.of(field.enter))
        }
    }

    /** Lettre accentuée ou symbole choisi dans un menu d'appui long. */
    private fun onPopupText(text: String) {
        val lower = text.lowercase(Locale.ROOT)
        if (text.length == 1 && text[0].isLetter()) session.onLetter(lower, upper = lower != text) else session.onCharacter(text)
    }

    /** Appui long sur une suggestion : la retire du dictionnaire personnel si elle y est (§10.5). */
    private fun forgetSuggestion(index: Int) {
        val data = services.learned.data ?: return
        val item = session.state.bar.items.getOrNull(index) ?: return
        val removed = LexiconLanguage.SUPPORTED.map { data.personal.remove(item.text, it) }.any { it }
        if (removed) {
            Toast.makeText(this, getString(R.string.learned_word_removed, item.text), Toast.LENGTH_SHORT).show()
            onLearningEvent()
        }
    }

    /**
     * Après chaque événement : si l'état appris a changé, enregistrement différé ; si les mots promus ont
     * changé, reconstruction des prédicteurs.
     */
    private fun onLearningEvent() {
        val data = services.learned.data ?: return
        if (data.revision != learnedRevision) {
            learnedRevision = data.revision
            handler.removeCallbacks(save)
            handler.postDelayed(save, SAVE_DELAY_MS)
        }
        if (data.personal.lexiconRevision != lexiconRevision) rebuildPredictors()
    }

    /** État appris chargé, importé ou effacé (§10.5, §12). */
    private fun onLearnedChanged(data: LearnedData) {
        session.learning = SessionLearning(data)
        keyboardView?.spatialModel = data.spatial
        applyExtremeLearning()
        learnedRevision = data.revision
        rebuildPredictors()
    }

    /**
     * Reconstruit les prédicteurs en arrière-plan (lexiques des langues actives, mots appris, contacts) puis
     * les installe ; une reconstruction plus récente rend les précédentes caduques.
     */
    private fun rebuildPredictors() {
        val all = lexicons ?: return
        val executor = worker ?: return
        val base = LinkedHashMap<String, LexiconSet>()
        for (language in settings.languages) all[language]?.let { base[language] = it }
        // Langue de paquet active dont le paquet a disparu (retour à l'origine) : on retombe sur les langues de l'APK.
        if (base.isEmpty()) for (language in LexiconLanguage.EMBEDDED) all[language]?.let { base[language] = it }
        if (base.isEmpty()) return
        val data = services.learned.data
        lexiconRevision = data?.personal?.lexiconRevision ?: Long.MIN_VALUE
        val personal = data?.personal?.copy()
        val contacts: List<ContactName> = services.contacts.contacts
        // Géométrie de repos du décodeur : celle qui est affichée, espace large compris (§5.1).
        val layout = KeyboardLayouts.of(layoutKind).let { if (wideSpace()) KeyboardLayouts.widenSpace(it) else it }
        val rejections = data?.rejections ?: InMemoryRejectionStore()
        val generation = ++stackGeneration
        val neural = settings.neural
        executor.execute {
            val stack = PredictionStack.build(base, layout, personal, contacts, rejections = rejections)
            // Calculés ici plutôt qu'à la première espace, sur le fil principal.
            if (neural) {
                stack.languages.filter { it in NEURAL_LANGUAGES }.forEach { stack.base.frequentWords(it, NextWordPredictor.NEURAL_FREQUENT) }
            }
            handler.post { if (generation == stackGeneration) installPredictors(stack) }
        }
    }

    /** Prédicteurs prêts : bilinguisme (§10.6) et adaptation par la distribution mélangée. */
    private fun installPredictors(stack: PredictionStack) {
        // Langue préférée modifiée : l'état de langue repart de la nouvelle préférence.
        if (resetLanguage) session.setPredictors(null)
        resetLanguage = false
        session.setPredictors(stack, preferredLanguage().takeIf { it in stack.languages } ?: stack.languages.first())
        session.setNextWordModels(nextWordModels)
        applyTrainingLanguage()
        rebuildGlideTyper()
        keyboardView?.let { view ->
            view.languages = stack.languages
            view.setSource(source, extremeSource)
            view.setState(session.state)
        }
    }

    /** Langue du système changée, entre autres : disposition et séparateur décimal en sont déduits de nouveau. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!followSystemLocale()) applySettings()
    }

    /**
     * Langues du système changées : séparateur décimal, disposition, langue de départ et variante anglaise en sont
     * déduits de nouveau, et les réglages réappliqués ; vrai dans ce cas. Sans changement, rien n'est fait.
     */
    private fun followSystemLocale(): Boolean {
        val change = systemLocales.follow(SystemLocales.tags(this), services.settings, subtypeTag()) ?: return false
        if (change.decimal != decimalPreferred) {
            decimalPreferred = change.decimal
            decimalPolicy = DecimalSeparatorPolicy(change.decimal)
            showDecimalSeparator()
        }
        applySettings(change.startLanguageChanged)
        return true
    }

    /** Réglages modifiés (§14) : appliqués aussitôt, sans redémarrer le clavier. */
    private fun applySettings(startLanguageChanged: Boolean = false) {
        val previous = settings
        settings = services.settings
        val kind = settings.layoutFor(systemLocale()?.language)
        services.trainingLayout = kind
        session.setEditConfig(settings.editConfig)
        keyboardView?.let { view ->
            view.adaptationMode = settings.adaptationMode
            view.haptics = settings.haptics
            view.prudence = settings.prudence
            view.bottomMarginDp = settings.bottomMarginDp
        }
        val kindChanged = kind != layoutKind
        if (kindChanged || settings.rowHeightDp != previous.rowHeightDp || settings.wideSpace != previous.wideSpace ||
            settings.autocommit != previous.autocommit || settings.prudence != previous.prudence || settings.nextWord != previous.nextWord ||
            settings.extreme != previous.extreme || settings.extremeLayout != previous.extremeLayout
        ) {
            layoutKind = kind
            fieldKeyboard = FieldKeyboard.of(fieldKeyboard.requested, kind, fieldKeyboard.decimalLabel, settings.rowHeightDp.toFloat(), wideSpace(), extremeKind(), tools = training == null)
            session.onFinishInput()
            startField(field.enter, -1, -1)
        }
        val languagesChanged = startLanguageChanged || settings.languages != previous.languages ||
            settings.preferredLanguage != previous.preferredLanguage
        if (languagesChanged) resetLanguage = true
        // La variante est vérifiée avant de reconstruire : si l'anglais vient d'être activé ou passe en repli avec
        // une autre variante chargée, on attend les lexiques rechargés (le rappel de loadDictionaries reconstruit),
        // au lieu d'installer une fois des prédicteurs anglais dans l'ancienne variante (issue #143).
        val variantChanged = refreshEnglishVariant()
        if (!variantChanged && (kindChanged || languagesChanged || settings.wideSpace != previous.wideSpace)) rebuildPredictors()
        if (settings.contacts != previous.contacts) services.syncContacts()
        if (!variantChanged && (settings.neural != previous.neural || settings.languages != previous.languages)) updateNeural()
        if (settings.glide != previous.glide) updateGlide()
        applyExtremeLearning()
    }

    /**
     * Vrai si les prédicteurs servis utilisent l'anglais : langue active chargée, ou repli de `rebuildPredictors` sur
     * les langues embarquées (`fr`, `en`) quand aucune langue active n'a de lexique chargé. Tant que les lexiques ne
     * sont pas connus, l'anglais est supposé pouvoir servir le repli s'il est actif ou si aucune langue active n'est
     * embarquée (issue #143).
     */
    private fun englishInUse(): Boolean {
        val all = lexicons ?: return LexiconLanguage.ENGLISH in settings.languages ||
            settings.languages.none { it in LexiconLanguage.EMBEDDED }
        return LoadedVariant.usesEnglish(settings.languages, all.keys)
    }

    /**
     * Recharge les dictionnaires si la variante anglaise voulue (réglage, sinon langue du téléphone) n'est plus celle
     * qui est chargée **et** que l'anglais sert aux prédicteurs ([englishInUse]) ; la clé de chargement porte la
     * variante, ils repartent à chaud. Si l'anglais n'est ni actif ni utilisé en repli, rien n'est rechargé : sa
     * variante sera revérifiée à l'activation de l'anglais ou à son passage en repli. Vrai s'il a fallu recharger.
     */
    private fun refreshEnglishVariant(): Boolean {
        if (!loadedVariant.isOutdated(englishVariant(), englishInUse())) return false
        loadDictionaries()
        updateNeural()
        return true
    }

    /**
     * Prépare le second avis si le réglage est actif, sinon le libère. Rien n'est chargé ici : chaque modèle l'est à la
     * première phrase dans sa langue ([loadNeural]).
     */
    private fun updateNeural() {
        stopNeural()
        val wanted = settings.languages.filter { it in NEURAL_LANGUAGES }
        if (!settings.neural || wanted.isEmpty()) return
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "nextglyph-neural").apply { isDaemon = true } }
        neuralWorker = executor
        executor.execute {
            // Un modèle à la demande non installé ne doit pas occuper une place (lecture hors du fil principal).
            val available = wanted.filterTo(HashSet()) { it !in PackSpec.NEURAL_LANGUAGES || neuralPack(it) != null }
            handler.post { startNeural(executor, available) }
        }
    }

    private fun startNeural(executor: ExecutorService, available: Set<String>) {
        if (neuralWorker !== executor || available.isEmpty()) return
        neuralSlots = NeuralSlots(available)
        // Appelé pendant un rafraîchissement de la session : le changement de modèle est remis à plus tard.
        session.onNeuralLanguage = { language ->
            val change = neuralSlots?.use(language)
            if (change != null) handler.post { loadNeural(executor, change) }
        }
    }

    /** Paquet installé du modèle neuronal à la demande de [language]. À appeler hors du fil principal. */
    private fun neuralPack(language: String) = services.neuralPacks[PackSpec.neuralId(language)]?.current()

    /** Octets du modèle de [language] : du paquet installé, sinon de l'APK. */
    private fun neuralBytes(language: String): ByteArray {
        val name = PackFormat.neuralFileName(language)
        return neuralPack(language)?.file(name)?.readBytes() ?: assets.open(name).use { it.readBytes() }
    }

    /** Libère le modèle en trop puis charge en arrière-plan celui de la langue demandée. */
    private fun loadNeural(executor: ExecutorService, change: NeuralSlots.Change) {
        if (neuralWorker !== executor) return
        change.evict?.let {
            neuralInstalled.remove(it)
            session.setNeuralRanker(null, it)
        }
        val language = change.load
        val british = language == LexiconLanguage.ENGLISH && englishVariant() == EnglishVariant.UK
        executor.execute {
            // Modèle illisible ou mémoire insuffisante : le clavier continue sans second avis.
            var spelling: SpellingVariants? = null
            val model = try {
                // Variante britannique : le modèle, appris sur l'américain, note la graphie correspondante.
                if (british) spelling = AssetLexicons(assets, onBritishFailure = ::logBritishFailure).britishSpellings()
                NeuralLm.load(neuralBytes(language), language)
            } catch (e: IOException) {
                Log.w(LOG_TAG, "Modèle neuronal illisible", e)
                null
            } catch (e: NeuralLmFormatException) {
                Log.w(LOG_TAG, "Modèle neuronal invalide", e)
                null
            } catch (e: SpellingVariantsException) {
                Log.w(LOG_TAG, "Table des graphies invalide", e)
                null
            } catch (e: OutOfMemoryError) {
                Log.w(LOG_TAG, "Mémoire insuffisante pour le modèle neuronal", e)
                null
            }
            if (model == null) {
                handler.post { if (neuralWorker === executor) neuralSlots?.fail(language) }
                return@execute
            }
            handler.post {
                // Réglage coupé, rechargé, ou modèle déjà évincé entre-temps : il est abandonné.
                if (neuralWorker !== executor || neuralSlots?.holds(language) != true) return@post
                session.setNeuralRanker(BackgroundRanker.neural(model, executor, { deliverOpinion(executor, it) }, spelling), language)
                neuralInstalled.add(language)
            }
        }
    }

    private fun stopNeural() {
        session.onNeuralLanguage = null
        neuralInstalled.forEach { session.setNeuralRanker(null, it) }
        neuralInstalled.clear()
        neuralSlots = null
        neuralWorker?.shutdownNow()
        neuralWorker = null
    }

    /**
     * Remet l'avis sur le fil principal. Tant qu'un doigt est posé, rien ne change sous lui ; au-delà de
     * [OPINION_RETRIES] essais, ou si le modèle a été rechargé, l'avis est abandonné.
     */
    private fun deliverOpinion(executor: ExecutorService, action: () -> Unit) {
        handler.post(object : Runnable {
            private var retries = OPINION_RETRIES

            override fun run() {
                if (neuralWorker !== executor) return
                if (keyboardView?.isTouched != true) action() else if (retries-- > 0) handler.postDelayed(this, OPINION_RETRY_MS)
            }
        })
    }

    /** Charge le modèle du glissement (§5.16) si le réglage est actif, sinon le libère. */
    private fun updateGlide() {
        stopGlide()
        if (!settings.glide) {
            applyGlide()
            return
        }
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "nextglyph-glide").apply { isDaemon = true } }
        glideWorker = executor
        glideQueue = GlideQueue(executor) { handler.post(it) }
        executor.execute {
            // Modèle illisible ou mémoire insuffisante : le clavier continue sans glissement.
            val network = try {
                GlideNetwork.load(assets.open(GLIDE_ASSET).use { it.readBytes() })
            } catch (e: IOException) {
                Log.w(LOG_TAG, "Modèle du glissement illisible", e)
                null
            } catch (e: GlideFormatException) {
                Log.w(LOG_TAG, "Modèle du glissement invalide", e)
                null
            } catch (e: OutOfMemoryError) {
                Log.w(LOG_TAG, "Mémoire insuffisante pour le modèle du glissement", e)
                null
            }
            handler.post {
                if (glideWorker !== executor) return@post
                glideNetwork = network
                rebuildGlideTyper()
            }
        }
    }

    private fun stopGlide() {
        glideQueue?.cancel()
        glideQueue = null
        glideWorker?.shutdownNow()
        glideWorker = null
        glideNetwork = null
        glideTyper = null
        glideReady = false
    }

    /** Lecteur de tracés sur les lexiques (mots appris et contacts compris) et les modèles de mot suivant en place. */
    private fun rebuildGlideTyper() {
        val network = glideNetwork
        val lexicons = session.predictor?.lexicons
        val first = glideTyper == null
        glideTyper = if (network == null || lexicons == null) null else GlideTyper(network, lexicons, nextWordModels)
        if (first && !glideReady) glideTyper?.let(::warmUpGlide)
        applyGlide()
    }

    /**
     * Lit quelques tracés inventés : le code est compilé et les lexiques sont en mémoire avant le premier vrai geste. Le
     * glissement n'est permis qu'ensuite, pour qu'aucun tracé n'attende derrière ces lectures.
     */
    private fun warmUpGlide(typer: GlideTyper) {
        val layout = GlideLayout.of(KeyboardGeometry.compute(KeyboardLayouts.of(layoutKind), 1f, 1f)) ?: return
        val trace = GlideTrace(layout.path(GLIDE_WARM_UP), layout)
        val request = GlideRequest(null, typer.languages.associateWith { 1.0 })
        val executor = glideWorker ?: return
        repeat(GLIDE_WARM_UPS) { executor.execute { runCatching { typer.read(trace, request) } } }
        executor.execute {
            typer.forget()
            handler.post {
                if (glideWorker !== executor) return@post
                glideReady = true
                applyGlide()
            }
        }
    }

    /** Glissement permis dans le champ courant : modèle prêt et mots en composition, hors champs à raccourcis (e-mail, URL). */
    private fun applyGlide() {
        keyboardView?.glideAllowed = glideReady && glideTyper != null && field.composes && field.shortcuts.isEmpty()
    }

    /** Applique le mot glissé encore en cours de lecture, puis [action] : le texte garde l'ordre des gestes. */
    private inline fun settled(action: () -> Unit) {
        glideQueue?.flush()
        action()
    }

    /** Comme [settled], pour un tap sur la barre : sans effet si le mot glissé vient de changer la barre sous le doigt. */
    private inline fun settledBar(action: () -> Unit) {
        val shown = session.state.bar
        glideQueue?.flush()
        if (session.state.bar == shown) action()
    }

    /**
     * Glissement terminé (§5.16) : lu une seule fois, en arrière-plan. Un trait vers le haut ([upKey]) reste une
     * majuscule, sauf s'il écrit un mot court et fréquent (`de`) ; la majuscule est alors proposée dans la barre.
     */
    private fun readGlide(trace: GlideTrace, upKey: Key?) {
        val typer = glideTyper
        val queue = glideQueue
        val request = if (typer != null) session.beginGlide(upStroke = upKey != null) else null
        if (typer == null || queue == null || request == null) {
            if (upKey != null) onKeyPressed(upKey, true, null)
            return
        }
        queue.submit({ timed { typer.read(trace, request) } }) { words ->
            when {
                // Curseur déplacé, sélection ou autre champ depuis le geste : rien n'est écrit, ni mot ni majuscule.
                !session.awaitsGlide -> Unit
                upKey == null -> session.onGlide(words.orEmpty())
                words?.firstOrNull()?.let(GlideTyper::isUpStrokeWord) == true -> session.onGlide(words, upKey.label)
                else -> onKeyPressed(upKey, true, null)
            }
        }
    }

    /** Durée de lecture d'un tracé, journalisée seulement sur demande (`setprop log.tag.Nextglyph DEBUG`) ; jamais de texte. */
    private inline fun <T> timed(read: () -> T): T {
        if (!Log.isLoggable(LOG_TAG, Log.DEBUG)) return read()
        val start = SystemClock.elapsedRealtimeNanos()
        return read().also { Log.d(LOG_TAG, "Glissement lu en ${(SystemClock.elapsedRealtimeNanos() - start) / NANOS_PER_MS} ms") }
    }

    /**
     * Modèle spatial du mode extrême (§5.15, issue #106) : propre à la disposition choisie, lu par le décodeur de la vue et
     * alimenté par la session, tant que le mode est actif et que « Apprendre mes frappes » l'est aussi ; sinon aucun.
     */
    private fun applyExtremeLearning() {
        val data = services.learned.data
        val kind = extremeKind()
        val model = if (data != null && kind != null && settings.extremeLearning) data.extremeSpatial(kind) else null
        session.learning?.extremeModel = model
        session.extremeHeatmap = kind?.let { services.heatmapFor(it) }
        keyboardView?.let { view ->
            view.extremeSpatialModel = model ?: TapSpatialModel.NONE
            view.extremeLearning = model != null
        }
    }

    /**
     * Disposition du mode extrême (§5.15) : celle du champ d'entraînement, s'il y en a un (`null` pour le clavier
     * normal), sinon celle des réglages si « Extrême (expérimental) » est actif.
     */
    private fun extremeKind(): ExtremeLayoutKind? {
        training?.let { return it.disposition.extremeKind }
        return if (settings.extreme) settings.extremeLayout else null
    }

    /**
     * Options d'entraînement du champ (issue #107), acceptées seulement si le champ est celui de cette application :
     * paquet annoncé **et** identifiant de processus appelant. Une autre application ne peut rien déclencher.
     */
    private fun trainingOptions(info: EditorInfo): TrainingFieldOptions? =
        TrainingFieldOptions.accept(info.privateImeOptions, info.packageName, currentInputBinding?.uid, packageName, Process.myUid())

    private fun setTraining(options: TrainingFieldOptions?) {
        training = options
        services.trainingField = options
        if (options == null) services.trainingExtremeShown = { null }
    }

    private fun applyTrainingLanguage() {
        languageOverride.apply(session, training?.language, session.predictor?.languages.orEmpty())
    }

    /** Frappe transmise à l'écran d'entraînement, seulement dans un champ qui calibre. */
    private fun publishTrainingTap(tap: () -> TrainingTap) {
        if (training?.calibrate == true) services.trainingTapListener?.invoke(tap())
    }

    /** « Espace large » (§5.1) : réglage actif et écran d'au moins 400 dp de large. */
    private fun wideSpace(): Boolean =
        settings.wideSpace && resources.configuration.screenWidthDp >= KeyboardLayouts.WIDE_SPACE_MIN_SCREEN_DP

    private fun subtypeTag(): String? = getSystemService(InputMethodManager::class.java)?.currentInputMethodSubtype?.languageTag

    private fun preferredLanguage(): String = settings.preferredFor(subtypeTag(), systemLocale()?.toLanguageTag())

    private companion object {
        const val LANGUAGE_SEPARATOR = "+"
        private const val VARIANT_SEPARATOR = "|"
        const val LOG_TAG = "Nextglyph"

        /** Langues qui ont un modèle neuronal : embarqué (fr, en) ou à la demande (`PackSpec.NEURAL_LANGUAGES`). */
        val NEURAL_LANGUAGES = setOf(LexiconLanguage.FRENCH, LexiconLanguage.ENGLISH, LexiconLanguage.SPANISH)
        const val OPINION_RETRY_MS = 50L
        const val OPINION_RETRIES = 40

        const val SAVE_DELAY_MS = 3000L

        /** Modèle du glissement (§5.16), copié de `tools/glide/model` dans l'APK. */
        const val GLIDE_ASSET = "glide.nggm"
        const val GLIDE_WARM_UP = "bonjour"
        const val GLIDE_WARM_UPS = 10
        const val NANOS_PER_MS = 1_000_000L
        const val KEY_EMOJI_RECENTS = "emoji_recents"

        /** `ClipDescription.EXTRA_IS_SENSITIVE` (API 33), en clair pour rester lisible dès l'API 26. */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}
