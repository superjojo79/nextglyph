package nextglyph.ime.settings

import android.animation.ValueAnimator
import android.os.Bundle
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.util.TypedValue
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.game.FallingBadge
import nextglyph.engine.training.game.FallingGame
import nextglyph.engine.training.game.FallingSpeed
import nextglyph.engine.training.game.FallingSubmission
import nextglyph.engine.training.game.GameState
import nextglyph.engine.training.game.PlayedLetters
import nextglyph.engine.training.game.PoolWord
import nextglyph.engine.training.game.TypedOutcome
import nextglyph.engine.training.game.WordPool
import nextglyph.ime.R
import nextglyph.ime.SystemLocales
import kotlin.random.Random

/**
 * Jeu « mots qui tombent » (issue #109), ouvert depuis l'écran d'entraînement : les mots des phrases du projet
 * descendent, et se tapent avec le vrai clavier avant d'atteindre le bas.
 *
 * La disposition et la langue sont celles choisies à l'entraînement. Le champ ne calibre pas : aucune frappe de jeu
 * n'alimente un modèle, le dictionnaire, les mesures ni les résultats d'entraînement. Seuls les meilleurs scores et
 * les badges sont gardés (§12). La partie elle-même est dans [FallingGame] : ici, on l'affiche et on lui passe le
 * temps et la frappe.
 */
class FallingActivity : PracticeActivity() {

    private class Retained(val game: FallingGame?, val speed: FallingSpeed, val result: String?, val played: PlayedLetters)

    private var disposition = TrainingDisposition.NORMAL
    private var language = ""
    private var speed = FallingSpeed.SLOW
    private var game: FallingGame? = null

    /** Ordre des lettres de la partie : le score est rangé sous lui. */
    private var played = PlayedLetters()

    /** Le message « pas assez de place pour reprendre » est à l'écran. */
    private var toldCramped = false

    /** Le message « clavier masqué » est à l'écran. */
    private var toldHidden = false
    private val hiddenKeyboard = Runnable { tellHiddenKeyboard() }

    /** Bilan de la dernière partie. */
    private var result: String? = null

    /** Ce que le dernier affichage du choix montrait ([state]). */
    private var shownState = ""

    private var view: FallingView? = null
    private var hud: TextView? = null
    private var word: TextView? = null
    private var pauseButton: Button? = null
    private var resumed = false

    /** Le champ est à vider : lu par le socle juste après la frappe. */
    private var consumed = false

    private val pool: List<PoolWord> by lazy { WordPool.of(sentencesOf(language)) }

    private var looping = false
    private var lastFrame = 0L
    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) = step(frameTimeNanos)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.falling_title)

        @Suppress("DEPRECATION")
        val retained = lastNonConfigurationInstance as? Retained
        val active = services.settings.languages
        disposition = TrainingDisposition.of(intent.getStringExtra(RaceActivity.EXTRA_DISPOSITION).orEmpty()) ?: TrainingDisposition.NORMAL
        language = intent.getStringExtra(RaceActivity.EXTRA_LANGUAGE)?.takeIf { it in active } ?: active.first()
        speed = retained?.speed ?: speed
        game = retained?.game
        result = retained?.result
        played = retained?.played ?: PlayedLetters()
        render()
    }

    @Deprecated("Seul moyen du cadre Android de garder un objet à la rotation sans AndroidX.")
    override fun onRetainNonConfigurationInstance(): Any = Retained(game, speed, result, played)

    override fun onResume() {
        super.onResume()
        resumed = true
        // Une langue retirée des réglages ferme le jeu.
        if (language !in services.settings.languages) {
            finish()
            return
        }
        val current = game
        if (current != null && modeChanged(current)) {
            render()
        } else if (current == null && state() != shownState) {
            // Scores effacés ou réglages changés pendant l'absence. Sinon l'écran reste, et TalkBack ne répète rien.
            render()
        } else if (current?.falling == false) {
            current.resume()
            openKeyboard()
        }
    }

    override fun onPause() {
        resumed = false
        suspendGame()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) suspendGame()
    }

    override fun onKeyboardVisibility(shown: Boolean) {
        // Clavier masqué (retour) : rien ne tombe pendant qu'on ne peut pas taper.
        if (!shown) {
            suspendGame()
        } else if (toldHidden) {
            toldHidden = false
            say(null)
        }
    }

    /** Un clavier physique peut garder celui de l'écran masqué : sans message, le jeu attendrait en silence. */
    private fun watchKeyboard() {
        scroll.removeCallbacks(hiddenKeyboard)
        scroll.postDelayed(hiddenKeyboard, HIDDEN_KEYBOARD_MS)
    }

    private fun tellHiddenKeyboard() {
        val current = game ?: return
        if (!resumed || keyboardShown || current.state == GameState.PAUSED || current.state == GameState.OVER) return
        toldHidden = true
        say(R.string.falling_keyboard_hidden)
    }

    private fun state(): String = "${services.fallingScores().serialize()}|${letters()}|${extremeBlock(disposition)}|${shouldFall()}"

    /** Ordre des lettres que le clavier affiche, tel que le service le publie : il entre dans la clé d'un score. */
    private fun letters(): LayoutKind = services.trainingLayout ?: services.settings.layoutFor(SystemLocales.primary(this)?.language)

    /** Ni chute quand les animations sont coupées, ni sous TalkBack. */
    private fun shouldFall(): Boolean =
        ValueAnimator.areAnimatorsEnabled() && !getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled

    /** Une partie commencée ne change pas de mode ; une chute arrêtée faute de place reste arrêtée. */
    private fun modeChanged(game: FallingGame): Boolean =
        if (game.falling) !shouldFall() else !game.cramped && shouldFall()

    override fun render() {
        stopLoop()
        var current = game
        if (current != null && modeChanged(current)) {
            current = null
            game = null
            result = getString(R.string.falling_mode_changed)
            closeKeyboard()
        }
        clearScreen(buttons = true, typing = current != null)
        view = null
        hud = null
        word = null
        pauseButton = null
        if (current == null) {
            actionBar?.show()
            renderChoice()
        } else {
            // La hauteur va aux mots.
            actionBar?.hide()
            renderGame(current)
        }
        shownState = state()
        refreshKeyboard()
    }

    // Choix, bilan et badges.

    private fun renderChoice() {
        result?.let { message ->
            text(content, "").apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                // Posé après l'affichage : TalkBack annonce le changement d'une zone, pas son apparition.
                post { text = message }
            }
        }
        val falls = shouldFall()
        text(content, getString(if (falls) R.string.falling_intro else R.string.falling_intro_still, FallingGame.WORDS))
        text(content, getString(R.string.race_setup, getString(dispositionTitle(disposition)), languageName(language)))
        keyboardBlock()
        val blocked = extremeBlock(disposition)
        if (blocked != null) text(content, getString(blocked))
        if (pool.isEmpty()) {
            text(content, getString(R.string.training_no_sentences))
            return
        }
        if (falls) {
            heading(content, getString(R.string.falling_speed))
            radios(content, FallingSpeed.entries.map { it.storedName to getString(speedName(it)) }, speed.storedName) { value ->
                speed = FallingSpeed.entries.firstOrNull { it.storedName == value } ?: speed
                val position = scroll.scrollY
                render()
                scroll.post { scroll.scrollTo(0, position) }
            }
            val best = services.fallingScores().best(disposition, letters(), language, speed)
            text(content, best?.let { getString(R.string.falling_best, it) } ?: getString(R.string.falling_no_best))
        }
        renderBadges()
        text(content, getString(R.string.falling_privacy))
        startButton = button(actions, if (result == null) R.string.training_start else R.string.race_again) { start() }
            .apply { tag = blocked == null }
    }

    private fun renderBadges() {
        heading(content, getString(R.string.race_badges))
        val earned = services.fallingScores().badges
        for (badge in FallingBadge.entries) {
            val state = if (badge in earned) R.string.race_badge_earned else R.string.race_badge_missing
            text(content, getString(state, getString(badgeName(badge))))
        }
    }

    private fun start() {
        if (pool.isEmpty() || extremeBlock(disposition) != null || !isCurrentKeyboard()) {
            render()
            return
        }
        val started = FallingGame(pool, speed, shouldFall(), Random(SystemClock.elapsedRealtimeNanos()))
        game = started
        result = null
        played.reset()
        started.resume()
        render()
        scroll.scrollTo(0, 0)
    }

    // Partie.

    private fun renderGame(current: FallingGame) {
        if (!landscape) hud = counters(content)
        keyboardBlock()
        if (current.cramped) text(content, getString(R.string.falling_cramped))
        if (current.falling) {
            view = FallingView(this, current, getString(R.string.falling_paused)).also {
                content.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                // En pause, le manque de place se dit avant « Reprendre », qui ferait perdre la chute.
                it.addOnLayoutChangeListener { area, _, _, _, _, _, _, _, _ -> area.post { warnCramped(current) } }
            }
        } else {
            word = sentenceView("").apply { gravity = Gravity.CENTER_HORIZONTAL }
        }
        val blocked = extremeBlock(disposition)
        typingBlock(typing(current), blocked)
        // La place des messages est prise d'avance : un message ne doit pas pousser les mots hors de l'écran.
        // Une seule ligne en paysage, où la hauteur manque.
        if (current.falling) reserveStatusLines(if (landscape) 1 else MESSAGE_LINES)
        toldCramped = false

        // En paysage, les deux boutons d'une chute sont côte à côte, pour que « Manqué : … » reste au-dessus du
        // clavier. Pas à texte agrandi : les libellés ne tiendraient pas.
        val paired = landscape && current.falling && resources.configuration.fontScale <= PAIRED_MAX_FONT_SCALE
        val row = if (paired) LinearLayout(this).also { actions.addView(it, dp(SIDE_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT) } else actions
        if (blocked == null) {
            if (current.falling) {
                pauseButton = button(row, R.string.falling_pause) { togglePause() }
            } else {
                button(row, R.string.falling_skip) { skip() }
            }
        }
        button(row, R.string.training_quit) { quit() }
        if (paired) pair(row)
        // En paysage, les compteurs vont sous les boutons, dans leur colonne : la hauteur va aux mots et au champ, et
        // les boutons restent au-dessus du clavier.
        if (landscape) hud = counters(actions).apply { width = dp(SIDE_WIDTH_DP) }
        refresh(current)
        if (!current.falling) current.resume()
        openKeyboard()
        startLoop()
        toldHidden = false
        // Sans champ (mode extrême indisponible), aucun clavier n'est attendu.
        if (blocked == null) watchKeyboard()
    }

    /** Deux boutons de même taille sur une ligne : un libellé long rétrécit au lieu de passer à la ligne. */
    private fun pair(row: LinearLayout) {
        row.isBaselineAligned = false
        for (index in 0 until row.childCount) {
            val button = row.getChildAt(index) as Button
            // Hauteur fixe : la réduction automatique du texte en a besoin.
            button.layoutParams = LinearLayout.LayoutParams(0, dp(PAIRED_HEIGHT_DP), 1f)
            button.setPadding(dp(4), 0, dp(4), 0)
            button.maxLines = 1
            button.setAutoSizeTextTypeUniformWithConfiguration(PAIRED_MIN_TEXT_SP, PAIRED_MAX_TEXT_SP, 1, TypedValue.COMPLEX_UNIT_SP)
        }
    }

    private fun counters(parent: LinearLayout): TextView =
        text(parent, "").apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            // « Manqué : … » ajoute une ligne après le premier mot manqué.
            minLines = MESSAGE_LINES
        }

    private fun typing(current: FallingGame) = Typing(
        // Le jeu ne calibre pas : la frappe sous pression n'alimente aucun modèle.
        options = TrainingFieldOptions(disposition, language, calibrate = false),
        text = { current.input },
        onText = { typed -> onTyped(current, typed) },
        bulkInserted = { false },
        restart = {
            // Autre clavier ou autre disposition : la partie avec chute attend.
            current.refuseInput()
            refresh(current)
        },
        submit = {
            // Entrée abandonne le mot entamé, comme une espace.
            field?.text?.clear()
        },
        consumed = { consumed },
        otherLayout = R.string.falling_other_layout,
        hint = R.string.falling_field,
    )

    private fun onTyped(current: FallingGame, typed: String): Int? {
        val shown = letters()
        if (typed.isNotEmpty() && !played.accept(shown)) {
            // Hors du suivi du champ, que l'arrêt retire de l'écran.
            consumed = false
            scroll.post { if (game === current) stopForLayout() }
            return R.string.falling_layout_changed
        }
        val outcome = current.type(typed)
        consumed = current.input != typed
        refresh(current)
        // Hors du suivi du champ, que la fin de partie retire de l'écran.
        if (current.state == GameState.OVER) scroll.post { if (game === current) finishGame(current) }
        return when (outcome) {
            TypedOutcome.UNKNOWN -> R.string.falling_unknown
            TypedOutcome.BULK -> R.string.falling_bulk
            TypedOutcome.IGNORED -> R.string.falling_wait
            TypedOutcome.TOO_EARLY -> R.string.falling_too_early
            TypedOutcome.TOO_LATE -> R.string.falling_too_late
            else -> null
        }
    }

    private fun refresh(current: FallingGame) {
        val target = current.target()
        view?.aim(target, target?.word?.shownLength(current.typedLetters) ?: 0)
        word?.let { label ->
            val shown = current.words.firstOrNull()?.word?.shown.orEmpty()
            // Un mot inchangé n'est pas annoncé à chaque frappe.
            if (label.text.toString() != shown) label.text = shown
        }
        pauseButton?.setText(if (current.state == GameState.PAUSED) R.string.falling_resume else R.string.falling_pause)
        showCounters(current)
    }

    private fun showCounters(current: FallingGame) {
        val label = hud ?: return
        val number = current.spawned
        val lines = ArrayList<String>()
        if (current.falling) {
            lines += getString(R.string.falling_counters, current.lives, current.score, number, current.wordTotal)
        } else {
            lines += getString(R.string.falling_counters_still, number, current.wordTotal)
        }
        current.lastMissed?.let { lines += getString(if (current.falling) R.string.falling_missed else R.string.falling_skipped, it) }
        val value = lines.joinToString("\n")
        if (label.text.toString() != value) label.text = value
    }

    private fun togglePause() {
        val current = game ?: return
        if (current.state != GameState.PAUSED) {
            suspendGame()
            return
        }
        if (!isCurrentKeyboard() || extremeBlock(disposition) != null) {
            say(extremeBlock(disposition) ?: R.string.training_inactive)
            return
        }
        say(null)
        toldCramped = false
        current.resume()
        openKeyboard()
        refresh(current)
        startLoop()
        watchKeyboard()
    }

    private fun suspendGame() {
        val current = game ?: return
        // Sans chute, rien ne presse : pas de pause à reprendre à la main.
        if (!current.falling) return
        current.pause()
        stopLoop()
        refresh(current)
    }

    private fun skip() {
        val current = game ?: return
        current.skip()
        consumed = false
        field?.text?.clear()
        refresh(current)
        if (current.state == GameState.OVER) finishGame(current)
    }

    // Boucle d'images : seulement partie en route et écran devant.

    private fun startLoop() {
        val current = game ?: return
        if (looping || !resumed || !current.falling || !current.moving()) return
        looping = true
        lastFrame = 0
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun stopLoop() {
        looping = false
        Choreographer.getInstance().removeFrameCallback(frame)
    }

    private fun FallingGame.moving(): Boolean = state == GameState.RUNNING || state == GameState.COUNTDOWN

    private fun step(now: Long) {
        val current = game
        if (current == null || !looping) return
        var elapsed = 0L
        if (lastFrame != 0L) {
            elapsed = (now - lastFrame) / NANOS_PER_MS
            // Le reste de la milliseconde compte à l'image suivante.
            lastFrame += elapsed * NANOS_PER_MS
        } else {
            lastFrame = now
        }
        // Le décompte attend le clavier : rien ne tombe tant qu'on ne peut pas taper.
        if (keyboardShown || current.state != GameState.COUNTDOWN) {
            val spawned = current.spawned
            if (current.advance(elapsed)) {
                // La saisie entamée pour le mot manqué est partie avec lui.
                if (current.input.isEmpty()) field?.text?.clear()
                refresh(current)
            } else if (spawned != current.spawned) {
                refresh(current)
            }
        }
        if (cramped(current)) {
            current.stopFalling()
            render()
            return
        }
        view?.invalidate()
        when {
            current.state == GameState.OVER -> finishGame(current)
            current.moving() -> Choreographer.getInstance().postFrameCallback(frame)
            else -> looping = false
        }
    }

    /** Vrai si la zone de jeu montre trop peu de lignes (paysage, très grand texte), une fois le clavier installé. */
    private fun cramped(current: FallingGame): Boolean {
        val area = view ?: return false
        val settled = current.state == GameState.RUNNING ||
            (current.state == GameState.COUNTDOWN && current.countdownMs <= FallingGame.COUNTDOWN_MS - SETTLE_MS)
        return settled && noRoom(area)
    }

    private fun noRoom(area: FallingView): Boolean {
        val typing = field ?: return false
        if (!keyboardShown || area.height == 0) return false
        // Mesuré jusqu'au champ : la place réservée aux messages, dessous, ne compte pas.
        return !area.hasRoom(hidden = (typing.bottom - scroll.height).coerceAtLeast(0))
    }

    private fun warnCramped(current: FallingGame) {
        val area = view ?: return
        if (toldCramped || game !== current || current.state != GameState.PAUSED || !noRoom(area)) return
        toldCramped = true
        say(R.string.falling_cramped_on_resume)
    }

    private fun stopForLayout() {
        result = getString(R.string.falling_layout_changed)
        quit()
    }

    private fun finishGame(current: FallingGame) {
        // Relus ici : ils ont pu être effacés pendant la partie.
        val scores = services.fallingScores()
        val submission = scores.submit(disposition, played.value ?: letters(), language, current)
        services.saveFallingScores(scores)
        result = describe(current, submission)
        quit()
    }

    private fun describe(current: FallingGame, submission: FallingSubmission): String {
        val lines = ArrayList<String>()
        lines += getString(if (current.completed) R.string.falling_over_completed else R.string.falling_over_lost)
        current.lastMissed?.takeIf { !current.completed }?.let { lines += getString(R.string.falling_missed, it) }
        if (current.falling) {
            lines += getString(R.string.falling_result, current.hits, current.score)
            val best = submission.bestBefore
            lines += when {
                submission.newBest && best != null -> getString(R.string.falling_new_best, best)
                submission.newBest -> getString(R.string.falling_first_best)
                best != null -> getString(R.string.falling_best, best)
                else -> getString(R.string.falling_no_best)
            }
        } else {
            lines += getString(R.string.falling_result_still, current.hits, current.missed)
            if (current.cramped) lines += getString(R.string.falling_cramped)
        }
        for (badge in submission.newBadges) lines += getString(R.string.race_new_badge, getString(badgeName(badge)))
        return lines.joinToString("\n")
    }

    /** Fin de partie, ou abandon : une partie quittée ne laisse rien. */
    private fun quit() {
        closeKeyboard()
        stopLoop()
        game = null
        render()
        scroll.scrollTo(0, 0)
    }

    private fun speedName(speed: FallingSpeed): Int = when (speed) {
        FallingSpeed.SLOW -> R.string.falling_speed_slow
        FallingSpeed.NORMAL -> R.string.falling_speed_normal
        FallingSpeed.FAST -> R.string.falling_speed_fast
    }

    private fun badgeName(badge: FallingBadge): Int = when (badge) {
        FallingBadge.FIRST_GAME -> R.string.falling_badge_first
        FallingBadge.FLAWLESS -> R.string.falling_badge_flawless
        FallingBadge.GRID -> R.string.falling_badge_grid
    }

    private companion object {
        const val SIDE_WIDTH_DP = 160
        const val PAIRED_MAX_FONT_SCALE = 1.15f
        const val PAIRED_MIN_TEXT_SP = 10
        const val PAIRED_MAX_TEXT_SP = 14
        const val PAIRED_HEIGHT_DP = 48
        const val MESSAGE_LINES = 2

        /** Le temps que le clavier finisse de monter avant de mesurer la place. */
        const val SETTLE_MS = 500
        const val HIDDEN_KEYBOARD_MS = 1500L
        const val NANOS_PER_MS = 1_000_000L
    }
}
