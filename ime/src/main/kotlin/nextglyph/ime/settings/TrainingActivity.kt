package nextglyph.ime.settings

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.stats.KeyHeatmap
import nextglyph.engine.training.CalibrationWord
import nextglyph.engine.training.TrainingCalibration
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.TrainingRun
import nextglyph.engine.training.TrainingScore
import nextglyph.engine.training.TrainingSentences
import nextglyph.engine.training.TrainingTap
import nextglyph.ime.R
import nextglyph.ime.SystemLocales
import nextglyph.ime.view.HeatmapDescriptions
import nextglyph.ime.view.HeatmapMode
import nextglyph.ime.view.HeatmapView
import java.text.NumberFormat

/**
 * Entraînement à la frappe (issue #107), ouvert depuis les réglages : cinq phrases recopiées avec le vrai clavier
 * NextGlyph. Le champ demande la disposition et la langue choisies par ses options privées ([TrainingFieldOptions]),
 * sans modifier les réglages ; le clavier n'y corrige, ne propose et n'apprend rien.
 *
 * Ni le texte tapé ni les frappes ne sont enregistrés : la séance vit en mémoire, et seuls ses totaux par touche et
 * par disposition sont gardés une fois les cinq phrases finies.
 */
class TrainingActivity : PracticeActivity() {

    /** Séance en cours, conservée à la rotation. [first] : rang de sa première phrase. */
    private class Session(val run: TrainingRun, val options: TrainingFieldOptions, val first: Int) {
        /** Disposition des lettres du clavier qui a servi à taper, annoncée par le service. */
        var layout: LayoutKind? = null
    }

    private class Retained(val session: Session?, val disposition: TrainingDisposition, val language: String, val done: TrainingScore?)

    private var session: Session? = null
    private var disposition = TrainingDisposition.NORMAL
    private var language = ""
    private var done: TrainingScore? = null

    /** Langues proposées par l'écran de choix, pour le refaire si les réglages ont changé. */
    private var shownLanguages = emptyList<String>()

    private val tapListener: (TrainingTap) -> Unit = { tap -> session?.run?.attempt?.onTap(tap) }

    // Dans la langue des textes de l'écran : « 0,8 % » en français.
    private val speed: NumberFormat by lazy { NumberFormat.getIntegerInstance(resources.configuration.locales[0]) }
    private val percent: NumberFormat by lazy {
        NumberFormat.getPercentInstance(resources.configuration.locales[0]).apply { maximumFractionDigits = 1 }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.training_title)

        @Suppress("DEPRECATION")
        val retained = lastNonConfigurationInstance as? Retained
        val active = services.settings.languages
        session = retained?.session
        disposition = retained?.disposition ?: TrainingDisposition.NORMAL
        language = retained?.language?.takeIf { it in active }
            ?: services.settings.preferredFor(SystemLocales.primary(this)?.toLanguageTag()).takeIf { it in active }
            ?: active.first()
        done = retained?.done

        render()
    }

    @Deprecated("Seul moyen du cadre Android de garder un objet à la rotation sans AndroidX.")
    override fun onRetainNonConfigurationInstance(): Any = Retained(session, disposition, language, done)

    override fun onResume() {
        super.onResume()
        services.trainingTapListener = tapListener
        followLanguages()
    }

    /** Une langue retirée des réglages arrête sa séance et disparaît du choix. */
    private fun followLanguages() {
        val active = services.settings.languages
        if (language !in active) language = active.first()
        val current = session
        if (current != null && !current.options.isOffered(active)) {
            quit()
        } else if (current == null && active != shownLanguages) {
            render()
        }
    }

    override fun onPause() {
        if (services.trainingTapListener === tapListener) services.trainingTapListener = null
        super.onPause()
    }

    override fun render() {
        val current = session
        clearScreen(buttons = current != null, typing = current != null)
        if (current == null) renderSetup() else renderSession(current)
        refreshKeyboard()
    }

    // Choix de la séance et résultats.

    private fun renderSetup() {
        val banner = done?.let { score ->
            text(content, getString(R.string.training_done, speed.format(score.wordsPerMinute), percent.format(score.errorRate)))
                .apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        }
        text(content, getString(R.string.training_intro))
        keyboardBlock()

        // Un choix ne refait que ce qui en dépend : reconstruire les boutons radio ferait perdre le focus de TalkBack.
        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        subtitle(content, getString(R.string.training_disposition))
        radios(
            content,
            TrainingDisposition.entries.map { it.storedName to getString(dispositionTitle(it)) },
            disposition.storedName,
        ) { value ->
            disposition = TrainingDisposition.of(value) ?: disposition
            done = null
            banner?.visibility = View.GONE
            renderDetails(details)
        }

        subtitle(content, getString(R.string.training_language))
        shownLanguages = services.settings.languages
        radios(content, shownLanguages.map { it to languageName(it) }, language) { value ->
            language = value
            renderDetails(details)
        }
        content.addView(details)
        renderDetails(details)
    }

    /** Ce qui dépend de la disposition et de la langue choisies : avertissements, départ et résultats. */
    private fun renderDetails(root: LinearLayout) {
        root.removeAllViews()
        val blocked = extremeBlock(disposition)
        if (blocked != null) text(root, getString(blocked))
        if (!calibrates(disposition)) text(root, getString(R.string.training_no_calibration))
        val available = servedSentences(language).isNotEmpty()
        if (!available) text(root, getString(R.string.training_no_sentences))
        startButton = button(root, R.string.training_start) { start() }.apply { tag = blocked == null && available }
        button(root, R.string.race_open) {
            startActivity(
                Intent(this, RaceActivity::class.java)
                    .putExtra(RaceActivity.EXTRA_DISPOSITION, disposition.storedName)
                    .putExtra(RaceActivity.EXTRA_LANGUAGE, language),
            )
        }
        button(root, R.string.falling_open) {
            startActivity(
                Intent(this, FallingActivity::class.java)
                    .putExtra(RaceActivity.EXTRA_DISPOSITION, disposition.storedName)
                    .putExtra(RaceActivity.EXTRA_LANGUAGE, language),
            )
        }
        button(root, R.string.dictation_open) {
            startActivity(
                Intent(this, DictationActivity::class.java)
                    .putExtra(RaceActivity.EXTRA_DISPOSITION, disposition.storedName)
                    .putExtra(RaceActivity.EXTRA_LANGUAGE, language),
            )
        }
        renderResults(root)
        refreshKeyboard()
    }

    private fun renderResults(root: LinearLayout) {
        val results = services.trainingResults(disposition)
        heading(root, getString(R.string.training_results, getString(dispositionTitle(disposition))))
        val last = results.last
        val best = results.best
        val layout = results.layout
        if (last == null || best == null || layout == null) {
            text(root, getString(R.string.training_no_result))
        } else {
            text(root, getString(R.string.training_last, speed.format(last.wordsPerMinute), percent.format(last.errorRate)))
            text(root, getString(R.string.training_best, speed.format(best.wordsPerMinute), percent.format(best.errorRate)))
            val descriptions = HeatmapDescriptions(
                text = { id, args -> getString(id, *args.toTypedArray()) },
                plural = { id, quantity, args -> resources.getQuantityString(id, quantity, *args.toTypedArray()) },
                percent = { percent.format(it) },
            )
            val map = HeatmapView(this)
            root.addView(map, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
            map.show(layout, HeatmapMode.ERRORS, results.heatmap(), null, descriptions, disposition.extremeKind?.let { ExtremeLayouts.of(it, layout) })
            text(root, getString(R.string.training_keys_legend, KeyHeatmap.MIN_TAPS_FOR_RATE))
        }
        text(root, getString(R.string.training_privacy))
    }

    private fun start() {
        val all = servedSentences(language)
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
        val progress = getString(R.string.training_progress, run.position + 1, run.sentences.size)
        if (!landscape) heading(content, progress)
        sentenceView(run.sentence.text)
        keyboardBlock()

        val blocked = extremeBlock(current.options.disposition)
        typingBlock(typing(current), blocked)

        button(actions, R.string.training_quit) { quit() }
        if (blocked == null) button(actions, R.string.training_validate) { validate() }
        if (landscape) heading(actions, progress)
        openKeyboard()
    }

    private fun typing(current: Session) = Typing(
        options = current.options,
        text = { current.run.attempt.text },
        onText = { text ->
            current.layout = services.trainingLayout ?: current.layout
            current.run.attempt.onText(text)
            null
        },
        bulkInserted = { current.run.attempt.bulkInserted },
        restart = { current.run.restart() },
        // Entrée vaut « Phrase suivante ».
        submit = { validate() },
    )

    private fun validate() {
        val current = session ?: return
        val run = current.run
        // La disposition a pu changer depuis la dernière frappe : la phrase est alors recommencée.
        val shown = services.trainingExtremeShown()
        if (run.attempt.started && services.trainingField == current.options && !current.options.disposition.isShownBy(shown)) {
            run.restart()
            field?.text?.clear()
            say(extremeBlock(current.options.disposition) ?: R.string.training_other_layout)
            return
        }
        val outcome = run.validate()
        if (outcome == null) {
            say(R.string.training_empty)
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
        closeKeyboard()
        session = null
        render()
        scroll.scrollTo(0, 0)
    }

    /** Le mode extrême suit « Apprendre mes frappes en mode extrême » ; le clavier normal apprend toujours ses zones. */
    private fun calibrates(disposition: TrainingDisposition): Boolean =
        disposition.extremeKind == null || services.settings.extremeLearning
}
