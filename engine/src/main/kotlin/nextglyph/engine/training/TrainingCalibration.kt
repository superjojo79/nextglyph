package nextglyph.engine.training

import nextglyph.engine.extreme.ExtremeTapLearner
import nextglyph.engine.learn.SpatialModel
import nextglyph.engine.predict.PredictionSettings

/**
 * Calibration du modèle spatial par la recopie (issue #107) : l'étiquette d'une frappe est la lettre de la phrase
 * **attendue**, avec les règles de [ExtremeTapLearner] (mot de la bonne longueur, au plus deux lettres différentes,
 * frappes informatives).
 *
 * **Poids limité.** L'entraînement ne sert qu'au démarrage à froid : une touche dont le modèle compte déjà
 * [MAX_SAMPLES_PER_KEY] frappes, naturelles ou non, n'en reçoit plus. La frappe naturelle, elle, continue d'entrer dans
 * la même moyenne et dilue ces premières frappes.
 */
object TrainingCalibration {

    /** Frappes au-delà desquelles une touche n'est plus calibrée par l'entraînement (voir `TrainingCapSimulationTest`). */
    const val MAX_SAMPLES_PER_KEY: Int = 20

    /** Intègre les mots d'une phrase dans [model] ; renvoie le nombre de frappes retenues. */
    fun apply(
        words: List<CalibrationWord>,
        model: SpatialModel,
        settings: PredictionSettings = PredictionSettings(),
        maxSamples: Int = MAX_SAMPLES_PER_KEY,
    ): Int {
        var kept = 0
        for (word in words) {
            val cells = word.taps.firstNotNullOfOrNull { it?.cells } ?: continue
            val learner = ExtremeTapLearner()
            word.taps.forEachIndexed { i, tap ->
                if (tap == null) {
                    // Lettre sans frappe (menu, glissé) : sa place reste occupée, rien n'en est appris.
                    learner.stage(cells, 0f, 0f, word.expected[i], informative = false)
                } else {
                    learner.stage(tap.cells, tap.x, tap.y, tap.decoded, tap.informative)
                }
            }
            kept += learner.confirm(word.expected, model, settings, maxSamples)
        }
        return kept
    }
}
