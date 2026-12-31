package nextglyph.ime.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.lexicon.SpellingVariants
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.game.DictationAnswer
import nextglyph.engine.training.game.DictationSession
import nextglyph.engine.training.game.DictationSubmission
import nextglyph.engine.training.game.DictationTyped
import nextglyph.engine.training.game.DictationVerdict
import nextglyph.engine.training.game.DictationWords
import nextglyph.engine.training.game.Narrator
import nextglyph.engine.training.game.NarratorState
import nextglyph.engine.training.game.PlayedLetters
import nextglyph.engine.training.screen.BestLine
import nextglyph.engine.training.screen.DictationRules
import nextglyph.engine.training.screen.ResultRules
import nextglyph.engine.training.screen.VoiceMessage
import nextglyph.ime.R
import nextglyph.ime.SystemLocales
import kotlin.random.Random

/**
 * Jeu « mots dictés » (issue #110) : la voix hors ligne du téléphone dit un mot d'une phrase du projet, et on l'écrit
 * avec le vrai clavier. Le champ ne calibre pas. La séance est dans [DictationSession], la voix dans [Narrator] : ici,
 * on affiche, et on arrête la voix dès que l'écran n'est plus devant.
 */
class DictationActivity : PracticeActivity(), SystemSpeech.Listener {

    private class Retained(val session: DictationSession?, val result: String?, val feedback: String, val played: PlayedLetters)

    private var disposition = TrainingDisposition.NORMAL
    private var language = ""
    private var session: DictationSession? = null

    /** Bilan de la dernière séance. */
    private var result: String? = null

    /** Ce qu'il en est du mot précédent. */
    private var feedback = ""

    /** Ordre des lettres affiché à la première frappe de la séance : le score est rangé sous lui. */
    private var played = PlayedLetters()

    /** Ce que le dernier affichage du choix montrait ([state]). */
    private var shownState = ""

    private var narrator: Narrator? = null

    /** Rang du mot que dit la voix. */
    private var spokenRank = 0

    /** Volume nul ou son pris par une autre application. */
    private var warning: Int? = null

    private var voiceStatus: TextView? = null
    private var voiceSettings: Button? = null
    private var voiceRetry: Button? = null
    private var listen: Button? = null
    private var counters: TextView? = null
    private var previous: TextView? = null
    private var sentence: TextView? = null
    private var resumed = false

    /** Le champ est à vider : lu par le socle juste après la frappe. */
    private var consumed = false

    private val handler = Handler(Looper.getMainLooper())
    private val startTimeout = Runnable {
        narrator?.onTimeout()
        updateVoice()
    }
    private var utterance: Runnable? = null
    private var delayed: Runnable? = null

    private val audio: AudioManager by lazy { getSystemService(AudioManager::class.java) }
    private val focus: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(SystemSpeech.ATTRIBUTES)
            .setOnAudioFocusChangeListener({ change ->
                // Appel, autre lecteur : la voix se tait, « Réécouter » la redemandera.
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    // En cours de mot, l'écran dit pourquoi la voix s'est tue.
                    if (narrator?.speaking != null) warning = R.string.dictation_focus
                    silence()
                    updateVoice()
                }
            }, handler)
            .build()
    }

    /** Graphies américaines et britanniques (table de l'anglais britannique, §10.6) ; illisible : aucune. */
    private val spellings: SpellingVariants? by lazy {
        if (language != LexiconLanguage.ENGLISH) return@lazy null
        runCatching {
            assets.open(LexiconLanguage.BRITISH_SPELLINGS).bufferedReader(Charsets.UTF_8).use { SpellingVariants.parse(it.lineSequence()) }
        }.onFailure { Log.w(LOG_TAG, "Table des graphies illisible : seule la graphie de la phrase est admise", it) }.getOrNull()
    }

    private val available: Boolean by lazy { sentencesOf(language).any { DictationWords.candidates(it, language).isNotEmpty() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.dictation_title)
        volumeControlStream = AudioManager.STREAM_MUSIC

        @Suppress("DEPRECATION")
        val retained = lastNonConfigurationInstance as? Retained
        val active = services.settings.languages
        disposition = TrainingDisposition.of(intent.getStringExtra(RaceActivity.EXTRA_DISPOSITION).orEmpty()) ?: TrainingDisposition.NORMAL
        language = intent.getStringExtra(RaceActivity.EXTRA_LANGUAGE)?.takeIf { it in active } ?: active.first()
        session = retained?.session
        result = retained?.result
        feedback = retained?.feedback.orEmpty()
        played = retained?.played ?: PlayedLetters()
        render()
    }

    @Deprecated("Seul moyen du cadre Android de garder un objet à la rotation sans AndroidX.")
    override fun onRetainNonConfigurationInstance(): Any = Retained(session, result, feedback, played)

    // La voix vit entre onStart et onStop : au retour des réglages de synthèse vocale, elle est cherchée de nouveau.
    override fun onStart() {
        super.onStart()
        startVoice()
    }

    override fun onStop() {
        stopVoice()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        // Une langue retirée des réglages ferme le jeu.
        if (language !in services.settings.languages) {
            finish()
            return
        }
        // Scores effacés ou réglages changés pendant l'absence. Sinon l'écran reste, et TalkBack ne répète rien.
        if (session == null && state() != shownState) render()
        if (hasWindowFocus()) carryOn()
    }

    override fun onPause() {
        resumed = false
        hold()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) carryOn() else hold()
    }

    /** L'écran n'est plus devant : la voix se tait et le chronomètre s'arrête. */
    private fun hold() {
        session?.pause()
        silence()
    }

    private fun carryOn() {
        if (!resumed || extremeBlock(disposition) != null) return
        // Si la voix va redire le mot, le chronomètre l'attend ; sinon il repart tout de suite.
        session?.resume(awaitVoice = DictationRules.awaitsVoice(talkBack(), narrator?.state))
        speakNewWord()
    }

    // La voix.

    private fun startVoice() {
        // Un message d'avant la sortie ferait repartir le chronomètre avant la voix ([updateVoice]).
        warning = null
        narrator = Narrator(SystemSpeech(this, this), language)
        handler.postDelayed(startTimeout, START_TIMEOUT_MS)
        updateVoice()
    }

    private fun stopVoice() {
        handler.removeCallbacks(startTimeout)
        silence()
        narrator?.close()
        narrator = null
    }

    private fun silence() {
        delayed?.let(handler::removeCallbacks)
        utterance?.let(handler::removeCallbacks)
        if (narrator?.stop() == true) session?.interrupted(spokenRank, audible())
        audio.abandonAudioFocusRequest(focus)
    }

    override fun onInit(success: Boolean) {
        handler.removeCallbacks(startTimeout)
        narrator?.onInit(success)
        updateVoice()
        if (resumed && hasWindowFocus()) speakNewWord()
    }

    override fun onDone(id: Int) {
        if (narrator?.onDone(id) != true) return
        utterance?.let(handler::removeCallbacks)
        audio.abandonAudioFocusRequest(focus)
        heard(whole = true)
    }

    override fun onWord(id: Int) {
        if (narrator?.onWord(id) == true) heard(whole = false)
    }

    private fun audible(): Boolean =
        audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 0 && !audio.isStreamMute(AudioManager.STREAM_MUSIC)

    /** La voix commence le mot, ou a tout dit : le chronomètre part, sauf à volume nul. */
    private fun heard(whole: Boolean) {
        val audible = audible()
        if (whole) session?.heard(spokenRank, audible) else session?.wordStarted(spokenRank, audible)
        if (!audible) {
            warning = R.string.dictation_volume
            updateVoice()
        }
    }

    override fun onError(id: Int) {
        if (narrator?.onError(id) != true) return
        utterance?.let(handler::removeCallbacks)
        audio.abandonAudioFocusRequest(focus)
        updateVoice()
    }

    private fun talkBack(): Boolean = getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled

    private fun speakNewWord() {
        val current = session ?: return
        val speaking = narrator?.speaking != null
        if (DictationRules.speaksNewWord(talkBack(), current.over, current.paused, current.heard, speaking)) speak()
    }

    /** « Réécouter ». Sous TalkBack, la voix attend qu'il ait fini d'annoncer le bouton. */
    private fun listenAgain() {
        silence()
        if (!talkBack()) {
            speak()
            return
        }
        delayed = Runnable { speak() }.also { handler.postDelayed(it, TALKBACK_DELAY_MS) }
    }

    private fun speak() {
        val current = session ?: return
        val item = current.current ?: return
        val voice = narrator ?: return
        if (current.paused || voice.state != NarratorState.READY) return
        // À volume nul, rien n'est dit : le mot n'est pas entendu et le chronomètre ne part pas.
        if (!audible()) {
            warning = R.string.dictation_volume
            updateVoice()
            return
        }
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            warning = R.string.dictation_focus
            updateVoice()
            return
        }
        warning = null
        spokenRank = current.index
        val id = voice.say(item.spoken)
        utterance?.let(handler::removeCallbacks)
        if (id == null) {
            audio.abandonAudioFocusRequest(focus)
        } else {
            // Un moteur qui ne répond jamais ne doit pas laisser le jeu en attente.
            utterance = Runnable { onError(id) }.also { handler.postDelayed(it, UTTERANCE_TIMEOUT_MS) }
        }
        updateVoice()
    }

    private fun updateVoice() {
        val state = narrator?.state ?: NarratorState.STARTING
        val shown = DictationRules.voiceView(state, warning != null)
        val message = when (shown.message) {
            VoiceMessage.STARTING -> R.string.dictation_voice_starting
            VoiceMessage.NO_VOICE -> R.string.dictation_voice_none
            VoiceMessage.FAILED -> R.string.dictation_voice_failed
            VoiceMessage.WARNING -> warning
            null -> null
        }
        voiceStatus?.let { view ->
            val value = message?.let(::getString).orEmpty()
            // Un message inchangé n'est pas annoncé de nouveau.
            if (view.text.toString() != value) view.text = value
            view.visibility = if (message == null) View.GONE else View.VISIBLE
        }
        voiceSettings?.visibility = if (shown.broken) View.VISIBLE else View.GONE
        voiceRetry?.visibility = if (shown.broken) View.VISIBLE else View.GONE
        listen?.isEnabled = shown.canListen
        // Panne, volume nul ou son pris : le chronomètre n'attend plus la voix.
        if (shown.stopsWaiting) session?.stopWaiting()
        startButton?.tag = state == NarratorState.READY && available && extremeBlock(disposition) == null
        refreshKeyboard()
    }

    private fun voiceBlock() {
        voiceStatus = text(content, "").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        voiceSettings = button(content, R.string.dictation_voice_settings) { openVoiceSettings() }
        voiceRetry = button(content, R.string.dictation_voice_retry) {
            stopVoice()
            startVoice()
        }
    }

    /** NextGlyph ne télécharge rien : installer une voix se fait dans les réglages du système. */
    private fun openVoiceSettings() {
        try {
            startActivity(Intent(TTS_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    // Écrans.

    private fun state(): String = "${services.dictationScores().serialize()}|${letters()}|${extremeBlock(disposition)}"

    /** Ordre des lettres que le clavier affiche, tel que le service le publie : il entre dans la clé d'un score. */
    private fun letters(): LayoutKind = services.trainingLayout ?: services.settings.layoutFor(SystemLocales.primary(this)?.language)

    override fun render() {
        val current = session
        clearScreen(buttons = true, typing = current != null)
        voiceStatus = null
        voiceSettings = null
        voiceRetry = null
        listen = null
        counters = null
        previous = null
        sentence = null
        if (current == null) renderChoice() else renderGame(current)
        shownState = state()
        updateVoice()
    }

    private fun renderChoice() {
        result?.let { message ->
            text(content, "").apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                // Posé après l'affichage : TalkBack annonce le changement d'une zone, pas son apparition.
                post { text = message }
            }
        }
        text(content, getString(R.string.dictation_intro, DictationWords.SESSION_SIZE))
        text(content, getString(R.string.race_setup, getString(dispositionTitle(disposition)), languageName(language)))
        keyboardBlock()
        val blocked = extremeBlock(disposition)
        if (blocked != null) text(content, getString(blocked))
        if (!available) {
            text(content, getString(R.string.dictation_no_words))
            return
        }
        voiceBlock()
        text(content, getString(R.string.dictation_audio))
        button(content, R.string.race_open) {
            startActivity(
                Intent(this, RaceActivity::class.java)
                    .putExtra(RaceActivity.EXTRA_DISPOSITION, disposition.storedName)
                    .putExtra(RaceActivity.EXTRA_LANGUAGE, language),
            )
        }
        val best = services.dictationScores().best(disposition, letters(), language)
        text(content, best?.let { getString(R.string.falling_best, it) } ?: getString(R.string.falling_no_best))
        text(content, getString(R.string.dictation_engine))
        text(content, getString(R.string.dictation_privacy))
        startButton = button(actions, if (result == null) R.string.training_start else R.string.race_again) { start() }
    }

    private fun start() {
        if (narrator?.state != NarratorState.READY || extremeBlock(disposition) != null || !isCurrentKeyboard()) {
            render()
            return
        }
        val items = DictationWords.draw(sentencesOf(language), language, Random(SystemClock.elapsedRealtimeNanos()))
        session = DictationSession(items, spellings, clock)
        result = null
        feedback = ""
        played.reset()
        render()
        scroll.scrollTo(0, 0)
        speakNewWord()
    }

    private fun renderGame(current: DictationSession) {
        counters = text(content, "")
        keyboardBlock()
        voiceBlock()
        previous = text(content, "").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        sentence = sentenceView("").apply {
            // Lue à la demande : annoncée d'elle-même, elle couvrirait la voix.
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
        }
        val blocked = extremeBlock(disposition)
        if (blocked != null) hold()
        typingBlock(typing(current), blocked)
        // Trois boutons et un très grand texte ne tiennent pas sur une ligne.
        if (resources.configuration.fontScale > LARGE_TEXT) actions.orientation = LinearLayout.VERTICAL
        // En paysage, trois boutons l'un sous l'autre passent sous le clavier : les deux derniers vont côte à côte.
        var last = actions
        if (blocked == null) {
            listen = button(actions, R.string.dictation_listen) { listenAgain() }
            if (landscape) last = LinearLayout(this).also(actions::addView)
            button(last, R.string.dictation_skip) { skip() }
        }
        button(last, R.string.training_quit) { quit() }
        refresh(current)
        openKeyboard()
    }

    private fun typing(current: DictationSession) = Typing(
        // Le jeu ne calibre pas : la frappe sous dictée n'alimente aucun modèle.
        options = TrainingFieldOptions(disposition, language, calibrate = false),
        text = { current.input },
        onText = { typed -> onTyped(current, typed) },
        bulkInserted = { false },
        restart = { current.type("") },
        submit = {
            if (current.submit()) {
                field?.text?.clear()
                advance(current)
            }
        },
        consumed = { consumed },
        otherLayout = R.string.falling_other_layout,
        hint = R.string.dictation_field,
    )

    private fun onTyped(current: DictationSession, typed: String): Int? {
        consumed = false
        if (typed.isNotEmpty() && !played.accept(letters())) {
            // Hors du suivi du champ, que l'arrêt retire de l'écran.
            scroll.post {
                if (session === current) {
                    result = getString(R.string.dictation_layout_changed)
                    quit()
                }
            }
            return R.string.dictation_layout_changed
        }
        val outcome = current.type(typed)
        consumed = current.input != typed
        // La validation change l'écran : hors du suivi du champ.
        if (outcome == DictationTyped.ANSWERED) scroll.post { if (session === current) advance(current) }
        return if (outcome == DictationTyped.BULK) R.string.falling_bulk else null
    }

    private fun skip() {
        val current = session ?: return
        if (!current.skip()) return
        consumed = false
        field?.text?.clear()
        advance(current)
    }

    /** Après une réponse ou un mot passé : le suivant, ou le bilan. */
    private fun advance(current: DictationSession) {
        silence()
        feedback = describe(current.answers.last())
        if (current.over) {
            finishSession(current)
            return
        }
        say(null)
        refresh(current)
        speakNewWord()
    }

    private fun refresh(current: DictationSession) {
        val item = current.current ?: return
        counters?.text = getString(R.string.dictation_counters, current.index + 1, current.items.size, current.score)
        previous?.let {
            if (it.text.toString() != feedback) it.text = feedback
            it.visibility = if (feedback.isEmpty()) View.GONE else View.VISIBLE
        }
        sentence?.let {
            it.text = buildString { append(item.before).append(MASK).append(item.after) }
            it.contentDescription = getString(R.string.dictation_masked, item.before, item.after)
        }
    }

    private fun describe(answer: DictationAnswer): String {
        val word = answer.item.word
        return when (answer.verdict) {
            DictationVerdict.EXACT -> getString(R.string.dictation_right, word)
            DictationVerdict.ACCENTS -> getString(R.string.dictation_accents, word)
            DictationVerdict.WRONG -> getString(R.string.dictation_wrong, answer.typed, word)
            DictationVerdict.SKIPPED -> getString(R.string.dictation_skipped, word)
        }
    }

    private fun finishSession(current: DictationSession) {
        // Relus ici : ils ont pu être effacés pendant la séance.
        val scores = services.dictationScores()
        val submission = scores.submit(disposition, played.value ?: letters(), language, current)
        services.saveDictationScores(scores)
        result = summary(current, submission)
        quit()
    }

    private fun summary(current: DictationSession, submission: DictationSubmission): String {
        val lines = ArrayList<String>()
        lines += feedback
        lines += getString(R.string.dictation_over, current.correct, current.items.size, current.score)
        val best = submission.bestBefore
        lines += when (ResultRules.bestLine(submission.newBest, best)) {
            BestLine.NEW_BEST -> getString(R.string.falling_new_best, best)
            BestLine.FIRST_BEST -> getString(R.string.falling_first_best)
            BestLine.BEST -> getString(R.string.falling_best, best)
            BestLine.NONE -> getString(R.string.falling_no_best)
        }
        val review = current.answers.filter { it.verdict != DictationVerdict.EXACT }.map { it.item.word }
        if (review.isNotEmpty()) lines += getString(R.string.dictation_review, review.joinToString(", "))
        return lines.joinToString("\n")
    }

    /** Fin de séance, ou abandon : une séance quittée ne laisse rien. */
    private fun quit() {
        silence()
        closeKeyboard()
        session = null
        render()
        scroll.scrollTo(0, 0)
    }

    private companion object {
        const val MASK = "_____"
        const val LOG_TAG = "Nextglyph"
        const val TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"
        const val START_TIMEOUT_MS = 8_000L

        /** Un mot, une phrase et le mot encore, dits lentement. */
        const val UTTERANCE_TIMEOUT_MS = 30_000L
        const val TALKBACK_DELAY_MS = 900L
        const val LARGE_TEXT = 1.3f

        /** Ne retient aucune activité : la séance survit à la rotation. */
        val clock: () -> Long = { SystemClock.elapsedRealtime() }
    }
}
