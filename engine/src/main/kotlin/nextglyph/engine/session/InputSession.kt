package nextglyph.engine.session

import nextglyph.engine.predict.CandidateRanker
import nextglyph.engine.lm.BackgroundRanker
import nextglyph.engine.contacts.ContactContext
import nextglyph.engine.edit.AutoCapitalization
import nextglyph.engine.edit.EditConfig
import nextglyph.engine.edit.EditContext
import nextglyph.engine.edit.EditState
import nextglyph.engine.edit.SentenceLanguage
import nextglyph.engine.edit.ShiftState
import nextglyph.engine.edit.SpaceOrigin
import nextglyph.engine.edit.TextEditor
import nextglyph.engine.extreme.ExtremeTapInfo
import nextglyph.engine.extreme.FreeMode
import nextglyph.engine.extreme.FreeModeState
import nextglyph.engine.glide.GlideRequest
import nextglyph.engine.glide.GlideWord
import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.input.EditOperation
import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.input.TextEdit
import nextglyph.engine.input.TextUnits
import nextglyph.engine.input.WordDeletion
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.lexicon.Distribution
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.ngram.NextWordContext
import nextglyph.engine.ngram.NextWordPredictor
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.FieldProfile
import nextglyph.engine.predict.LanguageState
import nextglyph.engine.predict.Prediction
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.SpaceCase
import nextglyph.engine.predict.Suggestion
import nextglyph.engine.predict.SuggestionBar
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.predict.UndoToken
import nextglyph.engine.predict.WordTaps
import nextglyph.engine.profile.DecimalSeparatorPolicy
import nextglyph.engine.profile.FieldKey
import nextglyph.engine.profile.SeparatorEditor
import nextglyph.engine.learn.LearningPolicy
import nextglyph.engine.learn.SpatialModel
import nextglyph.engine.shortcut.TextShortcuts
import nextglyph.engine.stats.KeyHeatmap
import nextglyph.engine.stats.TypingStats
import nextglyph.engine.text.WordPrefix
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Session de saisie (spec §5.4 à §5.9, §9, §10.6, §11.2) : relie les touches à la prédiction
 * ([Predictor]) et à l'édition ([TextEditor]), et applique leurs décisions à l'éditeur du champ
 * ([SessionTarget]). L'IME ne fait que transmettre les événements et afficher [state].
 *
 * - **Mot en cours** en composition (`setComposingText`), validé par `commitText` ; chaque
 *   événement est un seul lot (`beginBatchEdit` / `endBatchEdit`).
 * - **Sélection** : la session suit la position attendue du curseur après ses propres
 *   modifications ; une mise à jour qui ne correspond à aucune d'elles est un déplacement externe
 *   (toucher, autre application) : composition validée, annulation et espace automatique oubliées.
 * - **Validation par espace** (§5.5), annulation par ⌫ immédiat, **barre** (suggestions, puis
 *   ponctuation après une validation, raccourcis en e-mail / URL), **ponctuation** et typographie
 *   selon la langue de la phrase (§5.6), **majuscules** automatiques et manuelles (§5.7),
 *   **langues** : deux lexiques actifs, verrouillage depuis le menu de l'espace (§10.6).
 * - Champs qui ne lisent pas le texte (mot de passe, pavés) : chaque touche est insérée telle
 *   quelle, sans lecture ni suggestion.
 *
 * Non thread-safe : à utiliser depuis le fil de l'interface. Aucun texte n'est journalisé.
 */
class InputSession(
    private val target: SessionTarget,
    private var editor: TextEditor = TextEditor(),
) {
    /** Prédicteur de base (lexiques chargés), ou `null` tant qu'il n'est pas prêt : saisie sans suggestions. */
    var predictor: Predictor? = null
        private set

    /** Prédicteurs par niveau de contexte des contacts (§6.3), ou `null` tant qu'ils ne sont pas prêts. */
    var predictors: PredictionStack? = null
        private set

    /**
     * Prédicteur du mot suivant (issue #51), ou `null` : pas de modèle, la barre garde alors la ponctuation. Il ne
     * retient rien : le texte qui précède le curseur est lu à chaque rafraîchissement.
     */
    var nextWords: NextWordPredictor? = null
        private set

    private var ngramModels: Map<String, NgramModel> = emptyMap()

    // Second avis neuronal (français seulement), calculé en arrière-plan ; `null` : désactivé.
    private val neural = HashMap<String, BackgroundRanker>()

    /** Prévenu de la langue de la phrase dès qu'un second avis y servirait : le clavier charge alors son modèle. */
    var onNeuralLanguage: ((String) -> Unit)? = null

    // Saisie terminée : plus aucun texte n'est confié au modèle avant le champ suivant.
    private var finished = false

    // La barre affichée propose les mots suivants (et non les suggestions du mot en cours) : un tap les insère.
    private var nextWordBar = false

    /**
     * Raccourcis texte de l'utilisateur (issue #34), ou `null` : aucun. Quand le dernier mot avant le curseur en est
     * un, la barre propose son texte (un tap le substitue) ; rien n'est jamais remplacé sans ce tap, et ⌫ juste
     * après rend l'abréviation. Sans effet dans les champs qui ne lisent pas le texte (mot de passe, pavés).
     */
    var textShortcuts: TextShortcuts? = null

    // Raccourci proposé par la barre affichée, et dernier raccourci substitué (pour l'annuler par ⌫).
    private var offeredShortcut: TextShortcuts.Match? = null
    private var shortcutUndo: ShortcutUndo? = null

    private class ShortcutUndo(val typed: String, val expansion: String, val cursorAfter: Int)

    /** Mesures locales (issue #36), ou `null` ; alimentées seulement dans les champs qui apprennent (§9.2). */
    var stats: TypingStats? = null

    private val measuring: TypingStats? get() = stats?.takeIf { this.field.profile.learning && !this.field.profile.incognito }

    /** Apprentissage (§5.3, §10.5), ou `null` : rien n'est appris (données pas encore chargées). */
    var learning: SessionLearning? = null

    /**
     * Carte de frappe (§15.5) : compteurs par touche, jamais de texte ; `null` pour ne rien compter. Alimentée
     * seulement là où [LearningPolicy.allowsTaps] est vrai (pas en incognito, mot de passe, code PIN, pavés).
     */
    var heatmap: KeyHeatmap? = null

    /**
     * Carte de frappe de la disposition du mode extrême affichée (issue #106, §15.5), ou `null` : elle reçoit les frappes
     * de lettre décrites par [onExtremeTap] (leur décalage est mesuré par rapport à la case de la lettre décodée) et
     * les erreurs qui s'y rattachent ; [heatmap] reçoit toutes les autres.
     */
    var extremeHeatmap: KeyHeatmap? = null

    /** Vrai si la dernière lettre a été tapée en mode extrême : c'est alors [extremeHeatmap] qui compte la suite (⌫, signes). */
    private var inExtreme = false

    // Frappe de touche déjà comptée par `onKey`, qui appelle ensuite `onSpace` ou `onEnter` : évite un marqueur en double.
    private var tapCounted = false

    private val heat: KeyHeatmap? get() = (if (inExtreme) extremeHeatmap else heatmap)?.takeIf { LearningPolicy.allowsTaps(this.field.prediction) }

    /** Oublie les dernières frappes de chaque carte : plus aucune erreur ne leur sera attribuée. */
    private fun forgetHeat() {
        heatmap?.forgetRecent()
        extremeHeatmap?.forgetRecent()
    }

    /**
     * Prévenu quand la validation par espace insère un autre mot que le texte tapé (§13 : annoncé par
     * TalkBack). Le texte n'est transmis qu'à l'IME, jamais journalisé.
     */
    var onWordReplaced: ((String) -> Unit)? = null

    /** Score de langue courant, ou `null` sans prédicteur. */
    var language: LanguageState? = null
        private set

    var field: SessionField = SessionField.DEFAULT
        private set

    /** Ce que le clavier doit afficher. */
    var state: KeyboardState = KeyboardState.INITIAL
        private set

    /** Prévenu à chaque nouvel [state]. */
    var onStateChanged: ((KeyboardState) -> Unit)? = null

    /** Dernière prédiction (mot en cours), pour les mesures et les tests. */
    var prediction: Prediction? = null
        private set

    private var composing = ""

    // Touche `✦` du mode extrême (§5.15) : en mode `WORD`, le mot en cours est inséré tel quel puis adopté.
    private val free = FreeModeState()

    // Frappes du mot en cours (issue #53) : en mémoire seulement, transmises à la seule prédiction.
    private val wordTaps = ArrayList<TypedTap?>()

    // Disposition du mode extrême (§5.15) et son modèle spatial pour les frappes de [wordTaps] ; `null` : disposition
    // normale. Les positions de deux dispositions ne se mélangent jamais dans un mot.
    private var tapSurface: KeyboardLayout? = null
    private var surfaceSpatial: TapSpatialModel = TapSpatialModel.NONE

    /** Disposition du mode extrême des frappes gardées (pour les tests). */
    internal val tapsSurface: KeyboardLayout? get() = tapSurface
    private var editState = EditState.INITIAL
    private var undo: PendingUndo? = null

    // Dernier mot glissé : affiché dans la barre et effacé par ⌫ tant que rien d'autre n'est fait.
    private var glide: PendingGlide? = null

    /**
     * Vrai entre [beginGlide] et [onGlide] : un mot est attendu à l'endroit du curseur. Un déplacement du curseur, une
     * sélection ou un autre champ y met fin : le mot écrirait ailleurs, ou par-dessus la sélection.
     */
    var awaitsGlide: Boolean = false
        private set
    private var manualShift = ShiftState.OFF
    private var languageVersion = 0
    private var lastShiftTapMs: Long? = null

    // Majuscule initiale du mot en cours : due au début de phrase, ou tapée par l'utilisateur (§6.3, §10.5).
    private var wordAutoCapital = false
    private var wordTypedCapital = false

    private var cursor = UNKNOWN
    private var selectionLength = 0
    private val pending = ArrayDeque<Int>()

    private class PendingUndo(val token: UndoToken, val language: LanguageState)

    /**
     * @property lead espace ajoutée avant le mot (vide sinon) ; [word] le mot inséré, [trail] l'espace automatique.
     * @property others les autres mots proposés, à gauche puis à droite.
     * @property capital la lettre d'un trait vers le haut, en majuscule, à la place du mot de droite.
     * @property language état de langue d'avant le glissement ; [edit] : état d'édition d'avant (espace automatique).
     */
    private class PendingGlide(
        val lead: String,
        val word: String,
        val trail: String,
        val others: List<String>,
        val capital: String?,
        val language: LanguageState,
        val edit: EditState,
    ) {
        val inserted: String get() = lead + word + trail
    }

    /**
     * Installe le prédicteur ; l'état de langue repart de [preferred] (§10.6), sauf s'il porte
     * déjà sur les mêmes langues.
     */
    fun setPredictor(predictor: Predictor?, preferred: String = LexiconLanguage.FRENCH) =
        setPredictors(predictor?.let(PredictionStack::of), preferred)

    /**
     * Installe les prédicteurs (lexiques, mots appris, contacts) ; l'état de langue repart de [preferred],
     * sauf s'il porte déjà sur les mêmes langues.
     */
    fun setPredictors(stack: PredictionStack?, preferred: String = LexiconLanguage.FRENCH) {
        val predictor = stack?.base
        stack?.useNgrams(ngramModels)
        this.predictors = stack
        this.predictor = predictor
        val current = language
        language = when {
            predictor == null -> null
            current != null && current.languages == predictor.languages -> current
            else -> predictor.initialLanguageState(if (preferred in predictor.languages) preferred else predictor.languages[0])
        }
        languageVersion++
        refresh()
    }

    /**
     * Installe les modèles de mot suivant (issue #51) par code de langue (`fr`, `en`), ou les retire si [models] est
     * vide. Sans modèle d'une langue active, cette langue ne propose rien. Le réglage « Prédiction du mot suivant »
     * se règle à chaque champ par [SessionField].
     */
    fun setNextWordModels(models: Map<String, NgramModel>) {
        ngramModels = LinkedHashMap(models)
        nextWords = if (models.isEmpty()) null else NextWordPredictor(models)
        // Les mêmes modèles départagent les coupures des erreurs d'espace (issue #52).
        predictors?.useNgrams(ngramModels)
        refresh()
    }

    /** Second avis de la langue [language] ; `null` le retire. */
    fun setNeuralRanker(ranker: BackgroundRanker?, language: String = LexiconLanguage.FRENCH) {
        neural.remove(language)?.clear()
        if (ranker != null) {
            neural[language] = ranker
            ranker.onReady = { refresh() }
        }
        refresh()
    }

    /** Second avis pour une phrase en [sentenceLanguage], demandé au clavier s'il n'est pas encore chargé. */
    private fun neuralFor(sentenceLanguage: String): BackgroundRanker? {
        onNeuralLanguage?.invoke(sentenceLanguage)
        return neural[sentenceLanguage]
    }

    /** Avis pour le mot en cours de [before] : le contexte est la phrase qui le précède. */
    private fun rankerFor(before: CharSequence?): CandidateRanker? {
        if (finished || before == null) return null
        val ranker = neuralFor(language?.sentenceLanguage ?: return null) ?: return null
        val word = WordPrefix.currentWord(before, 0, elisionLanguage()).orEmpty()
        if (word.isEmpty()) return null
        return ranker.forContext(sentenceBefore(word))
    }

    /** La phrase qui précède le mot [word] en cours, lue plus loin que la fenêtre de la prédiction. */
    private fun sentenceBefore(word: String): String {
        val window = target.textBeforeCursor(NEURAL_LOOKBACK) ?: return ""
        var text = window.dropLast(word.length).toString()
        // Fenêtre pleine : son premier mot est peut-être coupé.
        if (window.length >= NEURAL_LOOKBACK) text = text.dropWhile { !it.isWhitespace() }
        return text.takeLastWhile { it !in SENTENCE_ENDS }
    }

    /** Réglages de l'édition (§14 : typographie française, double espace), appliqués aussitôt. */
    fun setEditConfig(config: EditConfig) {
        editor = TextEditor(config)
        refresh()
    }

    /** Nouveau champ (ou même champ redémarré), sélection initiale [selStart]–[selEnd] (−1 : inconnue). */
    fun onStartInput(field: SessionField, selStart: Int, selEnd: Int) {
        forgetTyped()
        learning?.onWordAbandoned()
        forgetHeat()
        inExtreme = false
        extremeTap = null
        this.field = field
        neural.values.forEach { it.clear() }
        finished = false
        awaitsGlide = false
        composing = ""
        editState = EditState.INITIAL
        forgetUndo()
        shortcutUndo = null
        manualShift = ShiftState.OFF
        lastShiftTapMs = null
        free.reset()
        pending.clear()
        cursor = if (selStart >= 0 && selEnd >= 0) minOf(selStart, selEnd) else UNKNOWN
        selectionLength = if (cursor == UNKNOWN) 0 else abs(selEnd - selStart)
        refresh()
    }

    /** Fin de la saisie dans le champ : le mot en cours est validé tel quel. */
    fun onFinishInput() {
        forgetTyped()
        neural.values.forEach { it.clear() }
        finished = true
        awaitsGlide = false
        learning?.onWordAbandoned()
        forgetHeat()
        if (composing.isNotEmpty()) target.finishComposingText()
        composing = ""
        forgetUndo()
        pending.clear()
    }

    /**
     * Mise à jour de la sélection par l'éditeur (`onUpdateSelection`). Les mises à jour qui suivent
     * les modifications de la session sont reconnues et ignorées ; toute autre est un déplacement.
     */
    fun onSelectionUpdate(selStart: Int, selEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        if (selStart == selEnd) {
            val index = pending.indexOf(selStart)
            val expected = index >= 0 || (pending.isEmpty() && (cursor == selStart || cursor == UNKNOWN))
            if (expected) {
                repeat(index + 1) { pending.removeFirst() }
                selectionLength = 0
                if (pending.isEmpty()) {
                    cursor = selStart
                    // À jour : l'application a pu valider elle-même la composition.
                    if (composing.isNotEmpty() && (candidatesStart < 0 || candidatesEnd != selStart)) composing = ""
                }
                return
            }
        }
        pending.clear()
        awaitsGlide = false
        learning?.onWordAbandoned()
        forgetHeat()
        // Le curseur est parti ailleurs : les positions du mode extrême du mot quitté ne valent plus.
        if (tapSurface != null) clearTaps()
        cursor = if (selStart >= 0 && selEnd >= 0) minOf(selStart, selEnd) else UNKNOWN
        selectionLength = if (cursor == UNKNOWN) 0 else abs(selEnd - selStart)
        if (composing.isNotEmpty()) {
            target.finishComposingText()
            composing = ""
        }
        forgetUndo()
        editState = EditState.INITIAL
        free.endWord()
        refresh()
    }

    /**
     * Appui validé sur [key] ; [upper] : glissé vers le haut sur une lettre (majuscule, §5.7) ; [offset] :
     * position de la frappe par rapport à la touche au repos (modèle spatial, §5.3), `null` si inconnue.
     *
     * Pour toute touche qui n'est pas une lettre, la frappe est d'abord signalée à l'apprentissage
     * ([SessionLearning.onKeyTap], touches de fonction apprises : espace, entrée, ⌫, `?123`), avant d'être
     * exécutée. Seul `onKey` rapporte des frappes : les appels directs à [onSpace], [onBackspace] ou
     * [onEnter] (glissés, gestes, répétition) n'en rapportent aucune.
     */
    fun onKey(key: Key, upper: Boolean = false, offset: TapOffset? = null) {
        if (key.kind != KeyKind.LETTER) learning?.onKeyTap(key.kind, offset, field.prediction)
        if (key.kind == KeyKind.CONTEXT_SIGN) learnExtremeSign()
        if (offset != null && key.kind in HEAT_KEYS && key.kind != KeyKind.SYMBOLS) {
            tapCounted = heat?.onTap(key.kind, offset.dx, offset.dy, field.prediction) ?: false
        }
        when (key.kind) {
            KeyKind.LETTER -> onLetter(key.label, upper, offset)
            KeyKind.CHARACTER -> onCharacter(key.label)
            KeyKind.CONTEXT_SIGN -> onCharacter(state.contextSign)
            KeyKind.SPACE -> onSpace()
            KeyKind.BACKSPACE -> onBackspace()
            KeyKind.ENTER -> onEnter()
            // Couches, majuscule du pavé mot de passe, séparateur décimal, emplacements vides :
            // gérés par l'IME (dispositions du profil, M3). Touches PC : événements clavier envoyés par l'IME (§5.10).
            KeyKind.SYMBOLS, KeyKind.LETTERS, KeyKind.SHIFT, KeyKind.DECIMAL, KeyKind.EMPTY, KeyKind.PC, KeyKind.NAV, KeyKind.FREE -> Unit
        }
        extremeTap = null
        tapCounted = false
    }

    /** Frappe du mode extrême décrite par la vue, en attente de la touche qui la suit (consommée par [onLetter] ou [onKey]). */
    private var extremeTap: ExtremeTapInfo? = null

    /**
     * Décrit la frappe du mode extrême (§5.15) que la vue va livrer par [onKey] : à appeler juste avant lui. Elle sert
     * à l'apprentissage spatial de la disposition ([SessionLearning.onExtremeTap]) et est oubliée à la fin de [onKey].
     */
    fun onExtremeTap(tap: ExtremeTapInfo) {
        extremeTap = tap
    }

    /**
     * Touche de ponctuation dynamique tapée au milieu d'un mot, avec son apostrophe ou son trait d'union : le mot en
     * cours repart de zéro (`j'` puis `ai`), les frappes des lettres d'avant ne se rapportent plus au mot validé et sont
     * oubliées. Un autre signe termine le mot : rien à faire ici.
     */
    private fun learnExtremeSign() {
        if (extremeTap == null) return
        val sign = state.contextSign
        if (composing.isNotEmpty() && (sign == "'" || sign == "-")) learning?.onExtremeWordSplit()
    }

    /**
     * Changement de couche par [key] (`?123` ou `ABC`), géré par la vue et non par la session : informe
     * seulement l'apprentissage ([SessionLearning.onKeyTap]) ; [offset] : position de la frappe, `null` si inconnue.
     */
    fun onLayerKey(key: Key, offset: TapOffset? = null) {
        learning?.onKeyTap(key.kind, offset, field.prediction)
        // ?123 : une frappe comptée, mais aucun caractère inséré (donc pas d'erreur possible).
        if (offset != null) heat?.onTap(key.kind, offset.dx, offset.dy, field.prediction)
    }

    /**
     * Lettre [letter] (en minuscule, ou variante accentuée), en majuscule si [upper] ou si la majuscule est
     * active ; [offset] : position de la frappe (modèle spatial, §5.3).
     */
    fun onLetter(letter: String, upper: Boolean = false, offset: TapOffset? = null) {
        require(letter.isNotEmpty()) { "Une lettre ne peut pas être vide." }
        forgetUndo()
        editState = EditState.INITIAL
        val auto = !upper && state.shift == ShiftState.ONCE && manualShift == ShiftState.OFF
        val capital = upper || state.shift != ShiftState.OFF
        val text = if (capital) letter.uppercase(Locale.ROOT) else letter
        measuring?.onKey()
        // Une description restée en attente (touche consommée sans passer par onKey, lettre d'un menu) n'est jamais
        // attribuée à une autre lettre que celle qu'elle décrit.
        inExtreme = extremeTap != null
        val extreme = extremeTap?.takeIf { it.decoded.toString() == letter }
        extremeTap = null
        learning?.onLetter(letter, offset, field.prediction)
        extreme?.let { learning?.onExtremeTap(it.cells, it.x, it.y, it.decoded, it.informative) }
        if (composing.isEmpty()) clearTaps()
        val extremeOffset = extreme?.let { it.cells.offsetOf(it.decoded, it.x, it.y) }
        if (extremeOffset != null) {
            useSurface(extreme.cells.layout, learning?.extremeModel ?: TapSpatialModel.NONE)
        } else if (offset != null) {
            useSurface(null, TapSpatialModel.NONE)
        }
        addTap(letter, offset ?: extremeOffset)
        trackLetter(letter, offset ?: extremeOffset)
        batch { typeIntoWord(text) }
        if (composing == text) {
            // Première lettre d'un mot : d'où vient sa majuscule.
            wordAutoCapital = capital && auto
            wordTypedCapital = capital && !auto
        }
        if (manualShift == ShiftState.ONCE) manualShift = ShiftState.OFF
        refresh()
    }

    /**
     * Caractère qui n'est pas une lettre (couche `?123`, barre de ponctuation, menus) : signe de
     * ponctuation (§5.6, valide d'abord le mot en cours), apostrophe ou trait d'union à l'intérieur
     * d'un mot, chiffre ou symbole inséré tel quel.
     */
    fun onCharacter(text: String) {
        require(text.isNotEmpty()) { "Un caractère ne peut pas être vide." }
        measuring?.onKey()
        heat?.onUntracked()
        if (field.readsText) learning?.onSign(text, field.prediction)
        val sign = text.singleOrNull()
        when {
            !field.readsText || sign == null || sign.isDigit() -> plain(text, validate = false)
            sign in JOINERS && composing.isNotEmpty() -> {
                forgetUndo()
                editState = EditState.INITIAL
                addTap(null)
                batch { typeIntoWord(text) }
                refresh()
            }
            sign in EditConfig.SUPPORTED_SIGNS -> onPunctuation(sign)
            else -> plain(text, validate = true)
        }
    }

    /**
     * Émoji choisi dans le panneau (§5.11) : le mot en cours est d'abord validé comme devant un signe
     * (§5.5, sans espace), puis l'émoji est inséré tel quel, quelle que soit sa longueur.
     */
    fun onEmoji(text: String) {
        require(text.isNotEmpty()) { "Un émoji ne peut pas être vide." }
        forgetHeat()
        plain(text, validate = field.readsText)
    }

    /** Texte de l'historique du presse-papiers (issue #35) : inséré comme un collage, après validation du mot en cours. */
    fun onClipText(text: String) {
        require(text.isNotEmpty()) { "Texte vide." }
        forgetHeat()
        plain(text, validate = field.readsText)
    }

    /** Raccourci de la barre (e-mail, URL) : inséré tel quel. */
    fun onShortcut(text: String) {
        forgetHeat()
        plain(text, validate = false)
    }

    /** Touche espace : validation par espace (§5.5), double espace (§5.6). */
    fun onSpace() {
        noteInsert()
        forgetUndo()
        measuring?.onKey()
        if (!field.readsText) {
            plain(" ", validate = false)
            return
        }
        var replaced: String? = null
        batch {
            val typed = currentPrediction()
            val p = literalIfFree(typed)
            val predictor = predictor
            val language = language
            if (p != null && predictor != null && language != null && p.case != SpaceCase.NO_WORD && p.case != SpaceCase.DISABLED) {
                if (p.inserted.last() in JOINERS) {
                    // Élision ou trait d'union final : le mot suivant commence sans espace (§5.8).
                    val commit = predictor.commitBeforePunctuation(p, language, field.prediction)
                    apply(commit.edit)
                    setLanguage(commit.language)
                    editState = EditState.INITIAL
                } else {
                    val commit = predictor.commitSpace(p, language, field.prediction)
                    apply(commit.edit)
                    setLanguage(commit.language)
                    editState = EditState(if (atEnd()) SpaceOrigin.AUTO else SpaceOrigin.TYPED)
                    undo = commit.undo?.let { PendingUndo(it, language) }
                    if (p.inserted != p.word) replaced = p.inserted
                }
                learnValidated(typed, p, language)
                measuring?.onWord(
                    when {
                        replaced == null -> null
                        p.case == SpaceCase.WORD -> TypingStats.AutoKind.RESTORATION
                        else -> TypingStats.AutoKind.CORRECTION
                    },
                    field.prediction.prudence,
                )
            } else {
                learning?.onWordEnded()
                finishComposing()
                val result = editor.onSpace(context())
                apply(TextEdit(result.operations))
                editState = result.state
                if (result.operations.any { it is EditOperation.InsertText && it.text.startsWith('.') }) endSentence()
            }
        }
        free.endWord()
        refresh()
        replaced?.let { onWordReplaced?.invoke(it) }
    }

    /**
     * À appeler quand un geste devient un glissement : rend ce que le décodage doit savoir, après avoir validé le mot en
     * cours comme la touche espace ; `null` si le champ n'accepte pas le glissement (pas de prédicteur, pas de mot en
     * composition, raccourcis de champ), ou pour un trait vers le haut ([upStroke]) alors qu'un mot est en cours.
     */
    fun beginGlide(upStroke: Boolean = false): GlideRequest? {
        if (predictor == null || !field.composes || field.shortcuts.isNotEmpty()) return null
        // Une élision tapée (`l'`) n'est pas un mot en cours : le mot glissé s'y colle.
        if (!currentPrediction()?.word.isNullOrEmpty()) {
            if (upStroke) return null
            onSpace()
        }
        val predictor = predictor ?: return null
        val language = language ?: return null
        val previous = predictor.glidePrevious(target.textBeforeCursor(LOOKBACK)) { elision ->
            ngramModels.values.any { it.contains(elision) }
        }
        awaitsGlide = true
        return GlideRequest(previous, language.languages.zip(language.weights.toList()).toMap())
    }

    /**
     * Insère le premier des [words] lus dans le tracé, suivi d'une espace automatique ; la barre propose les suivants,
     * ou [capital] (lettre d'un trait vers le haut) à droite. Sans mot, ou si le mot n'est plus attendu ([awaitsGlide]), rien ne change. Rien n'est appris.
     */
    fun onGlide(words: List<GlideWord>, capital: String? = null) {
        val predictor = predictor ?: return
        val language = language ?: return
        val awaited = awaitsGlide
        awaitsGlide = false
        if (!awaited || words.isEmpty()) return
        val texts = words.map { predictor.glideText(it, language, state.shift) }.distinct()
        val word = texts.first()
        val before = target.textBeforeCursor(1)
        val lead = if (!before.isNullOrEmpty() && (before.last().isLetterOrDigit() || before.last() in GLIDE_SPACE_AFTER)) " " else ""
        val trail = if (word.last() in JOINERS) "" else " "
        forgetUndo()
        shortcutUndo = null
        clearTaps()
        endedWord = ""
        endedTaps.clear()
        forgetHeat()
        free.endWord()
        learning?.onWordEnded()
        if (manualShift == ShiftState.ONCE) manualShift = ShiftState.OFF
        val edit = editState
        batch {
            commit(lead + word + trail)
            editState = afterGlideWord(trail)
        }
        setLanguage(predictor.observe(language, word, field.prediction))
        glide = PendingGlide(lead, word, trail, texts.drop(1).take(2), capital?.uppercase(Locale.ROOT), language, edit)
        refresh()
    }

    private fun afterGlideWord(trail: String): EditState = when {
        trail.isEmpty() -> EditState.INITIAL
        atEnd() -> EditState(SpaceOrigin.AUTO)
        else -> EditState(SpaceOrigin.TYPED)
    }

    private fun glideBar(pending: PendingGlide): Bar = Bar(
        BarMode.WORDS,
        listOf(
            pending.others.getOrNull(0)?.let { BarItem(it) },
            BarItem(pending.word, highlighted = true),
            (pending.capital ?: pending.others.getOrNull(1))?.let { BarItem(it) },
        ),
    )

    /** Tap sur la case [index] de la barre d'un mot glissé. */
    private fun pickGlide(pending: PendingGlide, index: Int) {
        forgetUndo()
        val text = state.bar.items.getOrNull(index)?.text
        val capital = pending.capital?.takeIf { index > CENTER_ITEM }
        val before = target.textBeforeCursor(pending.inserted.length)
        if (index == CENTER_ITEM || text == null || before?.toString() != pending.inserted) {
            refresh()
            return
        }
        if (capital != null) {
            removeGlide(pending)
            onLetter(capital.lowercase(Locale.ROOT), upper = true)
            return
        }
        val predictor = predictor ?: return
        val trail = if (text.last() in JOINERS) "" else " "
        val replaced = pending.word.length + pending.trail.length
        batch {
            target.deleteBefore(replaced)
            move(-replaced)
            commit(text + trail)
            editState = afterGlideWord(trail)
        }
        setLanguage(predictor.observe(pending.language, text, field.prediction))
        refresh()
    }

    /** Efface tout ce que le glissement a inséré et rétablit la langue d'avant. */
    private fun removeGlide(pending: PendingGlide) {
        batch {
            target.deleteBefore(pending.inserted.length)
            move(-pending.inserted.length)
            reopenComposing()
        }
        editState = pending.edit
        setLanguage(pending.language)
    }

    /** ⌫ juste après un glissement. Faux si le texte a changé depuis (rien n'est alors modifié). */
    private fun undoGlide(pending: PendingGlide): Boolean {
        if (target.textBeforeCursor(pending.inserted.length)?.toString() != pending.inserted) return false
        forgetHeat()
        removeGlide(pending)
        refresh()
        return true
    }

    private fun forgetUndo() {
        undo = null
        glide = null
    }

    /**
     * ⌫ : annulation d'une validation automatique (§5.5), sinon effacement d'un caractère. Dans un champ
     * qui ne lit pas le texte (mot de passe, pavés, §7.2), la touche Retour arrière est envoyée telle
     * quelle, sans rien lire du champ.
     */
    fun onBackspace() {
        val pendingUndo = undo
        val pendingShortcut = shortcutUndo
        val pendingGlide = glide
        forgetUndo()
        shortcutUndo = null
        editState = EditState.INITIAL
        if (field.readsText && pendingGlide != null && undoGlide(pendingGlide)) return
        if (field.readsText && pendingShortcut != null && undoShortcut(pendingShortcut)) return
        if (!field.readsText) {
            measuring?.onBackspace()
            forgetHeat()
            target.sendBackspaceKey()
            cursor = UNKNOWN
            selectionLength = 0
            refresh()
            return
        }
        val predictor = predictor
        if (pendingUndo != null && predictor != null) {
            val edit = predictor.undo(target.textBeforeCursor(LOOKBACK), pendingUndo.token, field.prediction)
            if (edit != null) {
                // Une correction refusée assez souvent est adoptée dans le dictionnaire personnel (§5.5, §10.5).
                val token = pendingUndo.token
                val refused = token.takeIf { it.case == SpaceCase.DOMINANT && predictor.isRefusalLearned(it) }?.typed
                learning?.onUndo(refused, field.prediction)
                measuring?.onUndo()
                // Annuler une validation automatique n'est pas une erreur de frappe.
                forgetHeat()
                batch {
                    apply(edit)
                    reopenComposing()
                }
                setLanguage(pendingUndo.language)
                refresh()
                return
            }
        }
        measuring?.onBackspace()
        learning?.onErase()
        batch {
            when {
                composing.isNotEmpty() -> {
                    heat?.onErase()
                    val n = TextUnits.lastCodePointLength(composing)
                    wordTaps.removeLastOrNull()
                    composing = composing.dropLast(n)
                    target.setComposingText(composing)
                    move(-n)
                    if (composing.isEmpty()) target.finishComposingText()
                }
                selectionLength > 0 -> {
                    forgetHeat()
                    target.commitText("")
                    selectionLength = 0
                }
                else -> {
                    val n = TextUnits.lastCodePointLength(target.textBeforeCursor(2) ?: "")
                    if (n > 0) {
                        heat?.onErase()
                        target.deleteBefore(n)
                        move(-n)
                    } else {
                        forgetHeat()
                        target.sendBackspaceKey()
                        cursor = UNKNOWN
                    }
                    reopenComposing()
                }
            }
        }
        refresh()
    }

    /**
     * Glisser vers la gauche depuis ⌫ (§5.9, issue #33), un appel par pas : efface le mot précédent (espaces
     * de fin comprises, [WordDeletion]) ou la sélection. Le mot en cours est abandonné pour l'apprentissage.
     * Dans un champ qui ne lit pas le texte, envoie simplement la touche Retour arrière.
     */
    fun onDeleteWord() {
        measuring?.onBackspace()
        forgetUndo()
        editState = EditState.INITIAL
        learning?.onWordAbandoned()
        forgetHeat()
        free.endWord()
        clearTaps()
        if (!field.readsText) {
            target.sendBackspaceKey()
            cursor = UNKNOWN
            selectionLength = 0
            refresh()
            return
        }
        batch {
            finishComposing()
            if (selectionLength > 0) {
                target.commitText("")
                selectionLength = 0
            } else {
                val n = WordDeletion.length(target.textBeforeCursor(LOOKBACK))
                if (n > 0) {
                    target.deleteBefore(n)
                    move(-n)
                }
            }
        }
        refresh()
    }

    /** Touche Entrée selon le champ : saut de ligne, action de l'éditeur ou touche Entrée. */
    fun onEnter() {
        forgetUndo()
        editState = EditState.INITIAL
        learnFreeWordBeforeEnter()
        free.endWord()
        learning?.onWordEnded()
        if (field.enter == EnterBehavior.NewLine) {
            noteInsert()
        } else {
            tapCounted = false
            forgetHeat()
        }
        when (val enter = field.enter) {
            EnterBehavior.NewLine -> {
                batch { commit("\n") }
                endSentence()
            }
            is EnterBehavior.EditorAction -> {
                batch { finishComposing() }
                target.performEditorAction(enter.actionId)
            }
            EnterBehavior.EnterKey -> {
                batch { finishComposing() }
                target.sendEnterKey()
                cursor = UNKNOWN
                pending.clear()
            }
        }
        refresh()
    }

    /** Tap sur la case [index] de la barre. */
    fun onBarItem(index: Int) {
        val bar = state.bar
        val item = bar.items.getOrNull(index) ?: return
        glide?.let {
            pickGlide(it, index)
            return
        }
        offeredShortcut?.let {
            if (bar.mode == BarMode.SHORTCUTS) {
                expandShortcut(it)
                return
            }
        }
        when (bar.mode) {
            BarMode.WORDS -> pickBarWord(item)
            BarMode.PUNCTUATION -> onCharacter(item.text)
            BarMode.SHORTCUTS -> onShortcut(item.text)
            BarMode.EMPTY -> Unit
        }
    }

    /**
     * Glisser vers le haut sur l'espace (§5.9) : insère la suggestion centrale de la barre de mots, même si
     * elle ne domine pas, comme un tap sur elle (§5.4). Sans suggestion centrale (pas de mot en cours, barre
     * de ponctuation ou de raccourcis), le geste vaut un appui sur l'espace.
     */
    fun onSpaceSwipeUp() {
        val bar = state.bar
        val center = bar.items.getOrNull(CENTER_ITEM)
        val pending = glide
        when {
            pending != null -> pickGlide(pending, CENTER_ITEM)
            bar.mode == BarMode.WORDS && center != null -> pickBarWord(center)
            else -> onSpace()
        }
    }

    /** Langue verrouillée, ou `null` en mode automatique ou sans prédicteur. */
    val lockedLanguage: String? get() = language?.locked

    /** Menu de l'espace : verrouille [code], ou revient au mode automatique si `null` (§10.6). */
    fun lockLanguage(code: String?) {
        val current = language ?: return
        setLanguage(current.lock(code))
        refresh()
    }

    /** Majuscule verrouillée (`⇪`) ou déverrouillée (§5.7). */
    fun toggleCapsLock() {
        manualShift = if (manualShift == ShiftState.LOCKED) ShiftState.OFF else ShiftState.LOCKED
        refresh()
    }

    /** Majuscule manuelle pour la prochaine lettre, ou annulée si elle était déjà demandée. */
    fun toggleShift() {
        manualShift = if (manualShift == ShiftState.OFF) ShiftState.ONCE else ShiftState.OFF
        refresh()
    }

    /**
     * Touche `⇧` explicite (§7.1) à l'instant [nowMs] : un appui = une majuscule, un second appui dans les
     * [doubleTapMs] millisecondes = verrouillage ; un appui sur la majuscule active ou verrouillée l'annule.
     */
    fun onShiftKey(nowMs: Long, doubleTapMs: Long = DOUBLE_TAP_MS) {
        require(doubleTapMs >= 0) { "Le délai du double appui doit être positif ou nul : $doubleTapMs." }
        val last = lastShiftTapMs
        val doubleTap = manualShift == ShiftState.ONCE && last != null && nowMs - last in 0..doubleTapMs
        manualShift = when {
            doubleTap -> ShiftState.LOCKED
            manualShift == ShiftState.OFF -> ShiftState.ONCE
            else -> ShiftState.OFF
        }
        lastShiftTapMs = if (manualShift == ShiftState.ONCE) nowMs else null
        refresh()
    }

    /**
     * Touche du séparateur décimal du pavé numérique (§8.1) : [policy] insère `,` ou `.` selon ce que le champ
     * [fieldKey] accepte (vérification par le texte avant le curseur, seule lecture faite dans un pavé).
     *
     * @return le caractère inséré, ou `null` si le champ a refusé les deux.
     */
    fun onDecimalSeparator(policy: DecimalSeparatorPolicy, fieldKey: FieldKey): Char? {
        forgetUndo()
        editState = EditState.INITIAL
        // Pavé numérique : jamais de mot en composition, rien à valider avant.
        val inserted = policy.insert(
            fieldKey,
            object : SeparatorEditor {
                override fun textBeforeCursor(): String? = target.textBeforeCursor(DECIMAL_LOOKBACK)?.toString()

                override fun commitText(text: String) = target.commitText(text)
            },
        )
        // Le champ a pu filtrer l'insertion : la position du curseur n'est plus connue.
        cursor = UNKNOWN
        selectionLength = 0
        refresh()
        return inserted
    }

    /** État de la touche `✦` du mode extrême (§5.15) ; aussi dans [KeyboardState.free]. */
    val freeMode: FreeMode get() = free.mode

    /**
     * Appui sur `✦` (§5.15), calqué sur `⇧` : un appui rend toutes les lettres pour le mot en cours (inséré tel quel à la
     * validation, puis adopté au dictionnaire personnel s'il n'est pas annulé), un double appui dans [doubleTapMs] les
     * verrouille (comportement normal de NextGlyph sur le clavier complet), un appui sur un état actif revient au mode
     * magique. [nowMs] : horloge monotone.
     */
    fun onFreeKey(nowMs: Long, doubleTapMs: Long = DOUBLE_TAP_MS) {
        free.press(nowMs, doubleTapMs)
        refresh()
    }

    /** Appui long sur `✦` : verrouille la saisie libre. Levé à chaque nouveau champ. */
    fun onFreeKeyLongPress() {
        free.lock()
        refresh()
    }

    /**
     * Lettres protégées du mode extrême (§5.15) pour le préfixe [prefix] : masque (bit `i` = `AlphabeticGrid.CHARS[i]`)
     * des lettres qui mènent à un mot appris ou à un nom de contact. 0 sans prédicteur.
     */
    fun protectedLetters(prefix: String): Int = predictors?.protectedMask(prefix) ?: 0

    /**
     * Distribution mélangée de la lettre suivante (§10.6) pour l'adaptation visuelle, ou
     * [Distribution.UNKNOWN] sans prédicteur.
     */
    fun distribution(prefix: String): Distribution {
        val predictor = predictor ?: return Distribution.UNKNOWN
        val language = language ?: return Distribution.UNKNOWN
        return predictor.distribution(prefix, language)
    }

    /**
     * Distribution de la lettre suivante pour le mode extrême, signes omis compris
     * ([nextglyph.engine.predict.Predictor.typingDistribution]), ou [Distribution.UNKNOWN] sans prédicteur.
     */
    fun typingDistribution(prefix: String): Distribution {
        val predictor = predictor ?: return Distribution.UNKNOWN
        val language = language ?: return Distribution.UNKNOWN
        return predictor.typingDistribution(prefix, language)
    }

    /** Un caractère va être inséré par espace ou entrée : sa frappe est déjà comptée par `onKey`, sinon un marqueur. */
    private fun noteInsert() {
        if (tapCounted) tapCounted = false else heat?.onUntracked()
    }

    /** Compte la frappe sur [letter] ; hors `a`–`z`, sans position ou hors touche, un marqueur garde la pile alignée. */
    private fun trackLetter(letter: String, offset: TapOffset?) {
        val map = heat ?: return
        val base = letter.lowercase(Locale.ROOT).singleOrNull()
        val counted = offset != null && base != null && map.onTap(base, offset.dx, offset.dy, field.prediction)
        if (!counted) map.onUntracked()
    }

    /** Remplace l'abréviation [match], qui précède le curseur, par son texte ; ⌫ la rétablira. */
    private fun expandShortcut(match: TextShortcuts.Match) {
        forgetUndo()
        editState = EditState.INITIAL
        forgetHeat()
        batch {
            finishComposing()
            target.deleteBefore(match.typed.length)
            move(-match.typed.length)
            commit(match.expansion)
        }
        shortcutUndo = ShortcutUndo(match.typed, match.expansion, cursor)
        refresh()
    }

    /** ⌫ juste après un raccourci : rend l'abréviation tapée. Faux si le texte a changé depuis (rien n'est alors modifié). */
    private fun undoShortcut(undoing: ShortcutUndo): Boolean {
        val before = target.textBeforeCursor(undoing.expansion.length) ?: return false
        if (before.toString() != undoing.expansion) return false
        if (cursor != UNKNOWN && cursor != undoing.cursorAfter) return false
        batch {
            target.deleteBefore(undoing.expansion.length)
            move(-undoing.expansion.length)
            commit(undoing.typed)
        }
        refresh()
        return true
    }

    private fun pickBarWord(item: BarItem) {
        if (nextWordBar) pickNextWord(item) else pickSuggestion(item)
    }

    /**
     * Insère le mot suivant [item] (ou le groupe de deux mots) suivi d'une espace automatique, sauf après une
     * élision (`j'`) : le mot d'après commence sans espace. Pas d'annulation, rien n'est appris ni mémorisé.
     */
    private fun pickNextWord(item: BarItem) {
        val predictor = predictor ?: return
        val language = language ?: return
        forgetUndo()
        forgetHeat()
        free.endWord()
        batch {
            val elision = item.text.last() in ELISION_ENDS
            commit(if (elision) item.text else item.text + " ")
            editState = when {
                elision -> EditState.INITIAL
                atEnd() -> EditState(SpaceOrigin.AUTO)
                else -> EditState(SpaceOrigin.TYPED)
            }
            var next = language
            for (word in item.text.split(' ')) next = predictor.observe(next, word, field.prediction)
            setLanguage(next)
        }
        refresh()
    }

    private fun pickSuggestion(item: BarItem) {
        val predictor = predictor ?: return
        val language = language ?: return
        forgetUndo()
        forgetHeat()
        free.endWord()
        batch {
            val p = currentPrediction() ?: return@batch
            val commit = predictor.pickSuggestion(p, Suggestion(item.text, item.highlighted, item.typed), language, field.prediction)
            // Le texte tapé, gardé alors qu'un candidat dominait : il n'est dans aucun lexique (cas 2 du §5.5).
            val unknown = item.typed && p.case == SpaceCase.DOMINANT
            learning?.onSuggestionPicked(item.text, unknown, language, field.prediction, wordAutoCapital)
            measuring?.onPick()
            apply(commit.edit)
            setLanguage(commit.language)
            editState = when {
                !commit.edit.endsWithAutoSpace -> EditState.INITIAL
                atEnd() -> EditState(SpaceOrigin.AUTO)
                else -> EditState(SpaceOrigin.TYPED)
            }
        }
        refresh()
    }

    private fun onPunctuation(sign: Char) {
        forgetUndo()
        batch {
            validateWord()
            val result = editor.onPunctuation(context(), sign)
            apply(TextEdit(result.operations))
            editState = result.state
        }
        if (sign in SENTENCE_END) endSentence()
        refresh()
    }

    /** Insère [text] ; si [validate], valide d'abord le mot en cours (§5.6). */
    private fun plain(text: String, validate: Boolean) {
        forgetUndo()
        editState = EditState.INITIAL
        batch {
            if (validate) validateWord()
            commit(text)
        }
        free.endWord()
        refresh()
    }

    /** Valide le mot en cours avant un signe (règles du §5.5, sans espace). */
    private fun validateWord() {
        val typed = currentPrediction()
        val p = literalIfFree(typed)
        val predictor = predictor
        val language = language
        if (p != null && predictor != null && language != null && p.case != SpaceCase.NO_WORD && p.case != SpaceCase.DISABLED) {
            val commit = predictor.commitBeforePunctuation(p, language, field.prediction)
            apply(commit.edit)
            setLanguage(commit.language)
            learnValidated(typed, p, language)
        } else {
            learning?.onWordEnded()
        }
        free.endWord()
        finishComposing()
    }

    /**
     * `↵` juste après un mot libre (`✦`, §5.15) : le texte reste tel quel (aucune correction n'est appliquée), mais le mot
     * inconnu est adopté au dictionnaire personnel comme à l'espace ; sinon la touche d'envoi d'une messagerie le
     * perdrait toujours.
     */
    private fun learnFreeWordBeforeEnter() {
        if (free.mode != FreeMode.WORD || !field.readsText) return
        val typed = currentPrediction() ?: return
        val language = language ?: return
        val literal = literalIfFree(typed) ?: return
        if (literal === typed) return
        learnValidated(typed, literal, language)
    }

    /**
     * Décision à appliquer pour le mot [typed] : en mode libre (`✦`, §5.15), le texte tapé tel quel, sans restitution
     * d'accent, complétion ni correction ; sinon [typed].
     */
    private fun literalIfFree(typed: Prediction?): Prediction? =
        if (free.mode == FreeMode.WORD && typed != null && typed.case != SpaceCase.NO_WORD && typed.case != SpaceCase.DISABLED) {
            typed.asLiteral()
        } else {
            typed
        }

    /**
     * Apprentissage d'un mot validé par espace ou ponctuation. [typed] : la décision de la prédiction ; [applied] :
     * celle qui a été appliquée, différente (littérale) pour un mot libre (§5.15). Un mot libre absent des lexiques est
     * adopté au dictionnaire personnel sans annulation ; celui qui y est déjà est seulement compté, comme un mot normal.
     */
    private fun learnValidated(typed: Prediction?, applied: Prediction, language: LanguageState) {
        val literal = typed != null && applied !== typed
        val known = typed?.case == SpaceCase.WORD
        learning?.onValidated(if (literal && known) typed else applied, language, field.prediction, wordAutoCapital)
        if (literal && !known) learning?.onFreeWordValidated(applied.word, language, field.prediction, wordAutoCapital)
    }

    private fun typeIntoWord(text: String) {
        if (field.composes && selectionLength == 0) {
            if (composing.isEmpty()) reopenComposing()
            composing += text
            target.setComposingText(composing)
            move(text.length)
        } else {
            commit(text)
        }
    }

    /** Remet en composition le mot qui précède le curseur, si le curseur est à sa fin. */
    private fun reopenComposing() {
        if (!field.composes || composing.isNotEmpty() || cursor == UNKNOWN || selectionLength > 0) return
        val word = WordPrefix.currentWord(target.textBeforeCursor(LOOKBACK), 0, elisionLanguage()).orEmpty()
        if (word.isEmpty() || word.length > cursor) return
        val next = target.textAfterCursor(1)
        if (!next.isNullOrEmpty() && next[0].isLetterOrDigit()) return
        target.setComposingRegion(cursor - word.length, cursor)
        composing = word
        if (wordTaps.isEmpty() && word == endedWord) {
            wordTaps.addAll(endedTaps)
            tapSurface = endedSurface
            surfaceSpatial = endedSpatial
        }
    }

    private fun commit(text: String) {
        finishComposing()
        target.commitText(text)
        selectionLength = 0
        move(text.length)
    }

    private fun finishComposing() {
        if (composing.isEmpty()) return
        target.finishComposingText()
        composing = ""
    }

    private fun apply(edit: TextEdit) {
        if (edit.operations.isEmpty()) return
        finishComposing()
        for (operation in edit.operations) {
            when (operation) {
                is EditOperation.DeleteBeforeCursor -> {
                    target.deleteBefore(operation.count)
                    move(-operation.count)
                }
                is EditOperation.InsertText -> {
                    target.commitText(operation.text)
                    selectionLength = 0
                    move(operation.text.length)
                }
            }
        }
    }

    private fun move(delta: Int) {
        if (cursor != UNKNOWN) cursor = max(0, cursor + delta)
    }

    private inline fun batch(block: () -> Unit) {
        target.beginBatchEdit()
        try {
            block()
        } finally {
            target.endBatchEdit()
        }
        if (cursor != UNKNOWN) {
            pending.addLast(cursor)
            while (pending.size > MAX_PENDING) pending.removeFirst()
        }
    }

    private fun atEnd(): Boolean = target.textAfterCursor(1).isNullOrEmpty()

    /** Frappes du dernier mot terminé : un mot rouvert par ⌫ est jugé comme à sa première validation (§10.4). */
    private var endedWord = ""
    private val endedTaps = ArrayList<TypedTap?>()
    private var endedSurface: KeyboardLayout? = null
    private var endedSpatial: TapSpatialModel = TapSpatialModel.NONE

    private fun forgetTyped() {
        endedWord = ""
        endedTaps.clear()
        endedSurface = null
        endedSpatial = TapSpatialModel.NONE
        clearTaps()
        predictors?.forget()
    }

    private fun currentPrediction(): Prediction? {
        val language = language ?: return null
        if (predictors == null || !field.composes || selectionLength > 0) return null
        val before = target.textBeforeCursor(LOOKBACK)
        return predictorFor(before)?.predict(before, language, field.prediction, currentTaps(), rankerFor(before))
    }

    /** Ajoute la frappe de [letter] (`null` : caractère sans position) ; au plus [MAX_TAPS], les plus anciennes sont retirées. */
    private fun addTap(letter: String?, offset: TapOffset? = null) {
        val c = letter?.singleOrNull()
        wordTaps += if (offset != null && c != null && c in 'a'..'z') TypedTap(c, offset.dx, offset.dy) else null
        while (wordTaps.size > MAX_TAPS) wordTaps.removeAt(0)
    }

    private fun clearTaps() {
        wordTaps.clear()
        tapSurface = null
        surfaceSpatial = TapSpatialModel.NONE
    }

    /**
     * La frappe qui vient a été faite sur [surface] (`null` : disposition normale) : si les précédentes du mot venaient
     * d'une autre disposition, leurs positions sont oubliées.
     */
    private fun useSurface(surface: KeyboardLayout?, spatial: TapSpatialModel) {
        if (surface !== tapSurface) wordTaps.fill(null)
        tapSurface = surface
        surfaceSpatial = spatial
    }

    /** Frappes du mot en cours avec le modèle spatial appris de leur disposition, ou `null` sans frappe. */
    private fun currentTaps(): WordTaps? = when {
        wordTaps.isEmpty() -> null
        tapSurface == null -> WordTaps(ArrayList(wordTaps), learning?.data?.spatial ?: TapSpatialModel.NONE)
        else -> WordTaps(ArrayList(wordTaps), surfaceSpatial, tapSurface)
    }

    /** Prédicteur du niveau de contexte des contacts (§6.3) pour le texte [before]. */
    private fun predictorFor(before: CharSequence?): Predictor? {
        val stack = predictors ?: return null
        if (stack.directory == null) return stack.base
        val typedCapital = wordTypedCapital && composing.isNotEmpty()
        val personName = field.prediction.profile == FieldProfile.PERSON_NAME
        return stack.forContext(ContactContext.read(before, personName, typedCapital, elisionLanguage()))
    }

    private fun context(): EditContext = EditContext(
        textBefore = target.textBeforeCursor(LOOKBACK) ?: "",
        textAfter = target.textAfterCursor(1) ?: "",
        profile = field.textProfile,
        language = sentenceLanguage(),
        capsMode = field.capsMode,
        shift = manualShift,
        state = editState,
    )

    private fun sentenceLanguage(): SentenceLanguage = when (language?.sentenceLanguage) {
        LexiconLanguage.FRENCH -> SentenceLanguage.FRENCH
        LexiconLanguage.ENGLISH -> SentenceLanguage.ENGLISH
        else -> SentenceLanguage.OTHER
    }

    /** Langue dont les élisions sont retirées du mot en cours : le français s'il a un poids non nul. */
    private fun elisionLanguage(): String =
        if ((language?.weight(LexiconLanguage.FRENCH) ?: 0.0) > 0.0) LexiconLanguage.FRENCH else ""

    private fun setLanguage(next: LanguageState) {
        if (next === language) return
        language = next
        languageVersion++
    }

    private fun endSentence() {
        language?.let { setLanguage(it.endSentence()) }
    }

    private fun refresh() {
        // Le mot libre `✦` n'est jamais corrigé, même rouvert après sa validation : ses positions ne sont pas gardées.
        if (free.mode == FreeMode.WORD) wordTaps.fill(null)
        state = if (!field.readsText) {
            offeredShortcut = null
            prediction = null
            clearTaps()
            KeyboardState(shortcutsOrEmpty(), null, null, manualShift, null, languageVersion)
        } else {
            val before = target.textBeforeCursor(LOOKBACK)
            val lang = language
            val predictor = if (lang != null && field.composes && selectionLength == 0) predictorFor(before) else null
            val p = if (predictor != null && lang != null) predictor.predict(before, lang, field.prediction, currentTaps(), rankerFor(before)) else null
            val previousWord = prediction?.word.orEmpty()
            prediction = p
            if (p == null || p.word.isEmpty()) {
                if (previousWord.isNotEmpty() && wordTaps.isNotEmpty()) {
                    endedWord = previousWord
                    endedTaps.clear()
                    endedTaps.addAll(wordTaps)
                    endedSurface = tapSurface
                    endedSpatial = surfaceSpatial
                }
                clearTaps()
            }
            val shift = if (before == null) manualShift else AutoCapitalization.shiftFor(before, field.textProfile, field.capsMode, manualShift)
            val prefix = if (field.adaptation && lang != null) WordPrefix.of(before, selectionLength, elisionLanguage()) else null
            val glided = glide
            val following = if (glided == null && p?.word.isNullOrEmpty()) nextWordSuggestions(lang, shift != ShiftState.OFF) else emptyList()
            nextWordBar = following.isNotEmpty() && field.shortcuts.isEmpty() && (p == null || p.bar.isEmpty)
            val offered = if (glided == null) offerShortcut(before) else null
            offeredShortcut = offered
            val bar = when {
                glided != null -> glideBar(glided)
                offered != null -> shortcutBar(offered)
                else -> bar(p, following)
            }
            if (offered != null) nextWordBar = false
            val sign = dynamicSign(before, p?.word)
            KeyboardState(bar, p?.spaceLabel?.let { "$SPACE_SYMBOL $it" }, languageLabel(lang), shift, prefix, languageVersion, free.mode, sign, contextSigns())
        }
        onStateChanged?.invoke(state)
    }

    /**
     * Signe de la touche dynamique (§5.15), dès qu'un prédicteur existe : un champ d'entraînement (§5.17) ne propose
     * rien mais garde l'apostrophe après une élision. [typed] : mot en cours déjà lu par la prédiction.
     */
    private fun dynamicSign(before: CharSequence?, typed: String?): String {
        val lang = language ?: return KeyboardState.DEFAULT_SIGN
        if (selectionLength > 0) return KeyboardState.DEFAULT_SIGN
        val predictor = predictorFor(before) ?: return KeyboardState.DEFAULT_SIGN
        val word = typed ?: WordPrefix.currentWord(before, 0, elisionLanguage()).orEmpty()
        return predictor.contextSign(word, before, lang)
    }

    /** Signes du menu de la touche dynamique (§5.15) : les plus utilisés d'abord, sauf en incognito. */
    private fun contextSigns(): List<String> {
        val signs = learning?.data?.signs?.takeIf { LearningPolicy.allowsTaps(field.prediction) } ?: return KeyPopups.CONTEXT_SIGNS
        return signs.order(KeyPopups.CONTEXT_SIGNS)
    }

    /**
     * Mots suivants (issue #51) quand le curseur suit une espace (ou une élision) ou le début du champ : aucun mot
     * en cours, réglage actif, pas de sélection, pas de lettre juste après le curseur. [capitalize] : début de phrase.
     */
    private fun nextWordSuggestions(lang: LanguageState?, capitalize: Boolean): List<Suggestion> {
        val predictor = nextWords ?: return emptyList()
        if (lang == null || !field.composes || selectionLength > 0 || !field.prediction.nextWordEnabled) return emptyList()
        val after = target.textAfterCursor(1)
        if (!after.isNullOrEmpty() && after[0].isLetterOrDigit()) return emptyList()
        val before = target.textBeforeCursor(NextWordContext.LOOKBACK)
        // La barre des raccourcis de champ remplace les mots : rien à confier au modèle.
        val tag = lang.sentenceLanguage
        val ranker = if (finished || field.shortcuts.isNotEmpty()) null else neuralFor(tag)
        val frequent = if (ranker == null) emptyList() else this.predictor?.frequentWords(tag, NextWordPredictor.NEURAL_FREQUENT).orEmpty()
        // La phrase n'est lue que si le n-gramme a quelque chose à reclasser.
        val opinion = ranker?.let { background -> CandidateRanker { background.forContext(sentenceBefore("")).rank(it) } }
        return predictor.suggest(before, lang, capitalize, opinion, frequent, tag)
    }

    private fun bar(p: Prediction?, following: List<Suggestion>): Bar = when {
        field.shortcuts.isNotEmpty() -> shortcutsOrEmpty()
        p != null && !p.bar.isEmpty -> Bar(BarMode.WORDS, listOf(p.bar.left, p.bar.center, p.bar.right).map { it?.toItem() })
        following.isNotEmpty() -> SuggestionBar.of(following).let { Bar(BarMode.WORDS, listOf(it.left, it.center, it.right).map { s -> s?.toItem() }) }
        field.composes && editState.trailingSpace == SpaceOrigin.AUTO && p?.word.isNullOrEmpty() ->
            Bar(BarMode.PUNCTUATION, PUNCTUATION_BAR.map { BarItem(it) })
        else -> Bar.EMPTY
    }

    /** Raccourci texte (issue #34) dont l'abréviation termine le texte avant le curseur, si le curseur est à la fin d'un mot. */
    private fun offerShortcut(before: CharSequence?): TextShortcuts.Match? {
        val shortcuts = textShortcuts ?: return null
        if (shortcuts.isEmpty || selectionLength > 0) return null
        val after = target.textAfterCursor(1)
        if (!after.isNullOrEmpty() && !after[0].isWhitespace()) return null
        return shortcuts.match(before)
    }

    /** Une seule case : le texte du raccourci sur une ligne, en évidence ; un tap le substitue. */
    private fun shortcutBar(match: TextShortcuts.Match): Bar =
        Bar(BarMode.SHORTCUTS, listOf(BarItem(match.expansion.replace(Regex("\\s+"), " ").trim(), highlighted = true)))

    private fun shortcutsOrEmpty(): Bar =
        if (field.shortcuts.isEmpty()) Bar.EMPTY else Bar(BarMode.SHORTCUTS, field.shortcuts.map { BarItem(it) })

    private fun languageLabel(lang: LanguageState?): String? {
        if (lang == null || lang.languages.size < 2 || !field.composes) return null
        val locked = lang.locked
        return if (locked != null) "[${locked.uppercase(Locale.ROOT)}]" else lang.dominant.uppercase(Locale.ROOT)
    }

    private fun Suggestion.toItem() = BarItem(text, highlighted, isTyped)

    companion object {
        /** Case centrale de la barre de mots : le mot que l'espace insérera (§5.4). */
        const val CENTER_ITEM: Int = 1

        /** Caractères demandés avant le curseur. */
        const val LOOKBACK: Int = WordPrefix.LOOKBACK

        private const val NEURAL_LOOKBACK = 1000
        private const val SENTENCE_ENDS = ".!?…\n"

        /** Signes de la barre de ponctuation (§5.6). */
        val PUNCTUATION_BAR: List<String> = listOf(",", ".", "?", "!", ":", "…", "'")

        /** Préfixe du libellé de l'espace quand elle insérera un autre mot (§5.5). */
        const val SPACE_SYMBOL: String = "␣"

        private const val UNKNOWN = -1
        private val HEAT_KEYS = SpatialModel.LEARNED_KEYS

        /** Délai maximal entre les deux appuis du verrouillage de `⇧` (§7.1), valeur par défaut d'Android. */
        const val DOUBLE_TAP_MS: Long = 300L

        /** Caractères lus pour vérifier l'insertion du séparateur décimal (§8.1). */
        private const val DECIMAL_LOOKBACK = 32
        private const val MAX_PENDING = 32
        private const val MAX_TAPS = 64
        private const val JOINERS = "'’-‑"

        // Signes après lesquels un mot glissé est précédé d'une espace, comme après une lettre ou un chiffre.
        private const val GLIDE_SPACE_AFTER = ".,!?;:…)»"
        private const val ELISION_ENDS = "'’"
        private const val SENTENCE_END = ".?!…"
    }
}
