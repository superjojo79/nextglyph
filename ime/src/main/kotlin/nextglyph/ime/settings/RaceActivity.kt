package nextglyph.ime.settings

import android.animation.ValueAnimator
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.TrainingSentence
import nextglyph.engine.training.game.Badge
import nextglyph.engine.training.game.Ghost
import nextglyph.engine.training.game.Race
import nextglyph.engine.training.game.RaceOutcome
import nextglyph.engine.training.game.RaceGhost
import nextglyph.engine.training.game.RaceResult
import nextglyph.engine.training.game.Submission
import nextglyph.ime.R
import nextglyph.ime.SystemLocales
import java.text.NumberFormat
import kotlin.math.roundToInt

/**
 * Jeu « Bats ton record » (issue #108), ouvert depuis l'écran d'entraînement : une course sur une phrase du projet,
 * avec le vrai clavier, contre le fantôme de son meilleur temps mot par mot.
 *
 * La disposition et la langue sont celles choisies à l'entraînement. Le champ ne calibre pas : aucune frappe de jeu
 * n'alimente un modèle, le dictionnaire, les mesures ni les résultats d'entraînement. Seuls les records par mot et les
 * badges sont gardés (§12).
 */
class RaceActivity : PracticeActivity() {

    private class Retained(val index: Int, val result: String?, val racing: Boolean)

    /** Une ligne d'avancement : le texte porte l'information, la barre n'est qu'une image. */
    private class Lane(val label: TextView, val bar: ProgressBar)

    private var disposition = TrainingDisposition.NORMAL
    private var language = ""

    /** Rang de la phrase choisie dans la liste servie de la langue (variante anglaise comprise). */
    private var index = 0

    /** Bilan de la dernière course, tant que la phrase n'a pas changé. */
    private var result: String? = null

    /** Ce que le dernier affichage montrait ([state]). */
    private var shownState = ""

    private var race: Race? = null
    private var ghost: RaceGhost? = null
    private var noGhost: TextView? = null
    private var mine: Lane? = null
    private var theirs: Lane? = null

    private val tick = object : Runnable {
        override fun run() {
            val current = race ?: return
            showProgress(current)
            if (current.started && !current.complete) scroll.postDelayed(this, if (animated()) FRAME_MS else STEP_MS)
        }
    }

    // Dans la langue des textes de l'écran.
    private val seconds: NumberFormat by lazy {
        NumberFormat.getNumberInstance(resources.configuration.locales[0]).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
    }
    private val speed: NumberFormat by lazy { NumberFormat.getIntegerInstance(resources.configuration.locales[0]) }
    private val percent: NumberFormat by lazy {
        NumberFormat.getPercentInstance(resources.configuration.locales[0]).apply { maximumFractionDigits = 1 }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.race_title)

        @Suppress("DEPRECATION")
        val retained = lastNonConfigurationInstance as? Retained
        val active = services.settings.languages
        disposition = TrainingDisposition.of(intent.getStringExtra(EXTRA_DISPOSITION).orEmpty()) ?: TrainingDisposition.NORMAL
        language = intent.getStringExtra(EXTRA_LANGUAGE)?.takeIf { it in active } ?: active.first()
        purgeRecords()
        val all = servedSentences(language)
        // D'abord la première phrase qui n'a pas encore de record.
        index = retained?.index
            ?: services.gameRecords().let { records ->
                all.indexOfFirst { records.ghost(disposition, letters(), language, it, newRace(it).wordCount) == null }
                    .coerceAtLeast(0)
            }
        result = retained?.result

        // La rotation recommence la course.
        if (retained?.racing == true) start() else render()
    }

    @Deprecated("Seul moyen du cadre Android de garder un objet à la rotation sans AndroidX.")
    override fun onRetainNonConfigurationInstance(): Any = Retained(index, result, race != null)

    override fun onResume() {
        super.onResume()
        // Une langue retirée des réglages ferme le jeu.
        if (language !in services.settings.languages) {
            finish()
            return
        }
        // Records effacés ou réglages changés pendant l'absence. Sinon l'écran reste, et TalkBack ne répète pas le bilan.
        if (race?.started != true && state() != shownState) {
            if (race == null) render() else start()
        }
        if (race != null) scroll.post(tick)
    }

    private fun state(): String =
        "${services.gameRecords().serialize()}|${letters()}|${extremeBlock(disposition)}|${englishVariant().code}"

    /** Ordre des lettres que le clavier affiche, tel que le service le publie : il entre dans la clé d'un record. */
    private fun letters(): LayoutKind = services.trainingLayout ?: services.settings.layoutFor(SystemLocales.primary(this)?.language)

    /** Les records des phrases retirées ou modifiées ne doivent pas occuper la place des autres. */
    private fun purgeRecords() {
        val languages = listOf(LexiconLanguage.FRENCH, LexiconLanguage.ENGLISH, LexiconLanguage.SPANISH, LexiconLanguage.DUTCH)
        val records = services.gameRecords()
        // Liste brute, pas la liste servie : en UK les quatre phrases américaines restent au corpus, et leurs records
        // gardent leur clé (`en`, sans variante) pour rester valables en US (#143).
        if (records.purge(languages.associateWith(::sentencesOf))) services.saveGameRecords(records)
    }

    override fun onPause() {
        // Quitter l'écran en pleine course : elle ne vaudra pas de record.
        race?.interrupt()
        scroll.removeCallbacks(tick)
        super.onPause()
    }

    override fun render() {
        val current = race
        clearScreen(buttons = true, typing = current != null)
        scroll.removeCallbacks(tick)
        mine = null
        theirs = null
        noGhost = null
        val all = servedSentences(language)
        if (index !in all.indices) index = 0
        val sentence = all.getOrNull(index)
        if (current == null || sentence == null) renderChoice(sentence, all.size) else renderRace(sentence, current)
        shownState = state()
        refreshKeyboard()
    }

    // Choix de la phrase, bilan et badges.

    private fun renderChoice(sentence: TrainingSentence?, count: Int) {
        result?.let { message ->
            text(content, "").apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                // Posé après l'affichage : TalkBack annonce le changement d'une zone, pas son apparition.
                post { text = message }
            }
        }
        text(content, getString(R.string.race_intro))
        text(content, getString(R.string.race_setup, getString(dispositionTitle(disposition)), languageName(language)))
        keyboardBlock()
        val blocked = extremeBlock(disposition)
        if (blocked != null) text(content, getString(blocked))

        if (sentence == null) {
            text(content, getString(R.string.training_no_sentences))
            return
        }
        subtitle(content, getString(R.string.training_progress, index + 1, count))
        sentenceView(sentence.text)
        val record = record(sentence)
        text(content, record?.let { getString(R.string.race_record, seconds.format(it.totalMs / MS_PER_SECOND)) } ?: getString(R.string.race_no_record))

        renderBadges()
        text(content, getString(R.string.race_privacy))

        // Le départ a sa propre ligne : à texte agrandi, trois boutons côte à côte l'écraseraient.
        actions.orientation = LinearLayout.VERTICAL
        val choose = if (landscape) actions else LinearLayout(this).apply { gravity = Gravity.END }.also(actions::addView)
        val previous = button(choose, R.string.race_previous) { select(index - 1) }
        previous.contentDescription = getString(R.string.race_previous_description)
        val next = button(choose, R.string.race_next) { select(index + 1) }
        next.contentDescription = getString(R.string.race_next_description)
        if (!landscape) {
            for (arrow in listOf(previous, next)) {
                arrow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        }
        startButton = button(actions, if (result == null) R.string.training_start else R.string.race_again) { start() }
            .apply { tag = blocked == null }
    }

    private fun renderBadges() {
        heading(content, getString(R.string.race_badges))
        val earned = services.gameRecords().badges
        for (badge in Badge.entries) {
            val state = if (badge in earned) R.string.race_badge_earned else R.string.race_badge_missing
            text(content, getString(state, getString(badgeName(badge))))
        }
    }

    private fun select(next: Int) {
        val all = servedSentences(language)
        if (all.isEmpty()) return
        index = next.mod(all.size)
        result = null
        render()
        scroll.scrollTo(0, 0)
    }

    private fun start() {
        val all = servedSentences(language)
        if (index !in all.indices) index = 0
        val sentence = all.getOrNull(index)
        if (sentence == null || extremeBlock(disposition) != null || !isCurrentKeyboard()) {
            race = null
            render()
            return
        }
        ghost = RaceGhost { record(sentence, it) }.apply { start(letters()) }
        race = newRace(sentence)
        result = null
        render()
        scroll.scrollTo(0, 0)
    }

    private fun record(sentence: TrainingSentence, order: LayoutKind = letters()): Ghost? =
        services.gameRecords().ghost(disposition, order, language, sentence, newRace(sentence).wordCount)

    private fun newRace(sentence: TrainingSentence) = Race(sentence.text, SystemClock::elapsedRealtime)

    // Course.

    private fun renderRace(sentence: TrainingSentence, current: Race) {
        sentenceView(sentence.text)
        keyboardBlock()
        // En paysage, l'avancement tient dans la colonne des boutons, à côté du champ.
        val lanes = if (landscape) actions else content
        mine = lane(lanes)
        // Les deux sont posés : le fantôme peut apparaître ou disparaître à la première frappe.
        noGhost = text(lanes, getString(R.string.race_no_ghost))
        theirs = lane(lanes)
        val blocked = extremeBlock(disposition)
        typingBlock(typing(sentence), blocked)

        button(actions, R.string.training_quit) { quit() }
        if (blocked == null) button(actions, R.string.race_restart) { start() }
        showProgress(current)
        if (current.started) scroll.post(tick)
        openKeyboard()
    }

    private fun lane(root: LinearLayout): Lane {
        val width = if (landscape) dp(LANE_WIDTH_DP) else ViewGroup.LayoutParams.MATCH_PARENT
        val label = text(root, "")
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = BAR_STEPS
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // Une barre qui glisse enverrait un événement à chaque image : le texte suffit à TalkBack.
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun sendAccessibilityEvent(host: View, eventType: Int) = Unit
            }
        }
        root.addView(bar, LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
        return Lane(label, bar)
    }

    private fun typing(sentence: TrainingSentence) = Typing(
        // Le jeu ne calibre pas : la frappe sous pression n'alimente aucun modèle.
        options = TrainingFieldOptions(disposition, language, calibrate = false),
        text = { race?.attempt?.text.orEmpty() },
        onText = { typed -> onTyped(sentence, typed) },
        bulkInserted = { race?.attempt?.bulkInserted == true },
        restart = { restart(sentence) },
        // Entrée ne termine pas une course : seul un texte juste l'arrête.
        submit = { if (race?.complete == false) say(R.string.race_not_right) },
    )

    private fun onTyped(sentence: TrainingSentence, typed: String): Int? {
        val current = race ?: return null
        if (typed.isNotEmpty() && ghost?.accept(letters()) == false) {
            // Hors du suivi du champ, que l'arrêt retire de l'écran.
            scroll.post { if (race === current) stopForLayout() }
            return R.string.race_layout_changed
        }
        current.onText(typed)
        scroll.removeCallbacks(tick)
        scroll.post(tick)
        // Hors du suivi du champ, que la fin de course retire de l'écran.
        if (current.complete) scroll.post { if (race === current) complete(sentence, current) }
        return if (current.mistaken) R.string.race_not_right else null
    }

    /** Le champ vient d'être vidé : la course repart de zéro. */
    private fun restart(sentence: TrainingSentence) {
        if (race == null) return
        race = newRace(sentence)
        ghost?.start(letters())
        scroll.removeCallbacks(tick)
        race?.let(::showProgress)
    }

    private fun showProgress(current: Race) {
        val words = current.wordCount
        mine?.show(getString(R.string.race_you, current.wordsDone, words), current.wordsDone.toDouble() / words)
        val record = ghost?.ghost
        noGhost?.visibility = if (record == null) View.VISIBLE else View.GONE
        theirs?.visibility(record != null)
        if (record == null) return
        val elapsed = current.elapsedMs
        val done = if (current.started) record.wordsAt(elapsed) else 0
        // Sans les animations du système, la barre saute d'un mot à l'autre.
        val progress = when {
            !current.started -> 0.0
            animated() -> record.progressAt(elapsed)
            else -> done.toDouble() / words
        }
        theirs?.show(getString(R.string.race_ghost, done, words), progress)
    }

    private fun Lane.show(value: String, progress: Double) {
        // Ne pas réécrire un texte inchangé : chaque écriture réveille les services d'accessibilité.
        if (label.text.toString() != value) label.text = value
        bar.progress = (progress * BAR_STEPS).roundToInt()
    }

    private fun Lane.visibility(shown: Boolean) {
        val value = if (shown) View.VISIBLE else View.GONE
        label.visibility = value
        bar.visibility = value
    }

    private fun animated(): Boolean = ValueAnimator.areAnimatorsEnabled()

    private fun complete(sentence: TrainingSentence, current: Race) {
        val outcome = current.result() ?: return
        // Relus ici : ils ont pu être effacés pendant la course.
        val records = services.gameRecords()
        val submission = records.submit(disposition, ghost?.letters ?: letters(), language, sentence, outcome, servedSentences(language))
        services.saveGameRecords(records)
        result = describe(outcome, submission)
        quit()
    }

    private fun stopForLayout() {
        result = getString(R.string.race_layout_changed)
        quit()
    }

    private fun describe(race: RaceResult, submission: Submission): String {
        val lines = ArrayList<String>()
        lines += getString(
            R.string.race_result,
            seconds.format(race.netMs / MS_PER_SECOND),
            speed.format(race.score.netWordsPerMinute),
            percent.format(race.errorRate),
        )
        if (race.errors > 0) {
            lines += getString(
                R.string.race_penalty,
                seconds.format(race.durationMs / MS_PER_SECOND),
                seconds.format((race.netMs - race.durationMs) / MS_PER_SECOND),
            )
        }
        val record = submission.recordMs
        lines += when (submission.outcome) {
            RaceOutcome.FIRST_RECORD -> getString(R.string.race_first_record)
            RaceOutcome.RECORD_BEATEN -> getString(R.string.race_beaten, seconds.format((checkNotNull(record) - race.netMs) / MS_PER_SECOND))
            RaceOutcome.NOT_BEATEN -> getString(R.string.race_not_beaten, seconds.format(checkNotNull(record) / MS_PER_SECOND))
            RaceOutcome.INTERRUPTED -> getString(R.string.race_interrupted)
            RaceOutcome.TOO_MANY_ERRORS -> getString(R.string.race_too_many_errors)
        }
        // Le fantôme avance au temps net, le joueur au temps du chronomètre : on peut arriver avant lui sans le battre.
        if (submission.outcome == RaceOutcome.NOT_BEATEN && race.durationMs < checkNotNull(record)) {
            lines += getString(R.string.race_before_ghost)
        }
        for (badge in submission.newBadges) lines += getString(R.string.race_new_badge, getString(badgeName(badge)))
        return lines.joinToString("\n")
    }

    private fun quit() {
        closeKeyboard()
        race = null
        render()
        scroll.scrollTo(0, 0)
    }

    private fun badgeName(badge: Badge): Int = when (badge) {
        Badge.FIRST_RACE -> R.string.race_badge_first
        Badge.RECORD_BEATEN -> R.string.race_badge_beaten
        Badge.FLAWLESS -> R.string.race_badge_flawless
        Badge.ALPHABET -> R.string.race_badge_alphabet
    }

    companion object {
        const val EXTRA_DISPOSITION = "nextglyph.disposition"
        const val EXTRA_LANGUAGE = "nextglyph.language"

        private const val BAR_STEPS = 1000
        private const val LANE_WIDTH_DP = 160
        private const val FRAME_MS = 50L
        private const val STEP_MS = 200L
        private const val MS_PER_SECOND = 1000.0
    }
}
