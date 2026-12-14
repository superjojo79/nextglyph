package nextglyph.tools.analysis.nc2

import nextglyph.engine.predict.PredictionConfig

/**
 * Paramètres de l'expérience NC2 (suite de NC1, `docs/analysis/NC2-*.md`).
 *
 * Volet 1 (fautes de structure) : [sentences], [unknownSentences], [sigmas] (écart-type réel de l'utilisateur),
 * [decoderSigma] (celui que suppose le décodeur : il se trompe), [rates], [offsetSdX]/[offsetSdY] (habitude de visée par lettre).
 * Volet 2 (modèle spatial du mode extrême) : [offsetScales] (facteurs appliqués aux décalages pour mesurer la sensibilité), [users] utilisateurs simulés tapant chacun [streamWords] mots, résultats par tranche
 * de [buckets] mots déjà tapés, [transferCorrelation] (ressemblance entre habitudes des modes normal et extrême),
 * [priorWeight] (poids du point de départ du modèle appris, en frappes).
 * Volet 3 (entraînement guidé) : [trainingWords] (mots recopiés avant l'usage), [trainingCalm] (facteur appliqué à σ et aux
 * décalages en recopie), [trainingWeight] (poids d'une frappe d'entraînement).
 */
class Nc2Config(
    val sentences: Int = 3_000,
    val unknownSentences: Int = 20_000,
    val sigmas: List<Double> = listOf(0.25, 0.35),
    val decoderSigma: Double = 0.30,
    val rates: StructureRates = StructureRates(),
    val offsetSdX: Double = 0.10,
    val offsetSdY: Double = 0.06,
    val thresholds: List<Double> = listOf(0.9, 0.95, 0.98),
    val oovPrior: Double = 0.03,
    val beam: Int = EditDecoder.DEFAULT_BEAM,
    val offsetScales: List<Double> = listOf(1.0, 2.0),
    val users: Int = 30,
    val streamWords: Int = 2_000,
    val buckets: List<Int> = listOf(100, 300, 1_000),
    val transferCorrelation: Double = 0.5,
    val priorWeight: Double = 10.0,
    val trainingWords: List<Int> = listOf(20, 50, 100),
    val trainingCalm: Double = 0.8,
    val trainingWeight: Double = 0.5,
    val seed: Long = 20261214L,
    val threads: Int = Runtime.getRuntime().availableProcessors(),
    val engine: PredictionConfig = PredictionConfig(),
) {
    init {
        require(sentences >= 1) { "Au moins une phrase est nécessaire ($sentences)." }
        require(unknownSentences >= 0) { "Le nombre de phrases hors lexique ne peut pas être négatif ($unknownSentences)." }
        require(sigmas.isNotEmpty() && sigmas.all { it > 0.0 }) { "Les σ doivent être strictement positifs ($sigmas)." }
        require(decoderSigma > 0.0) { "Le σ du décodeur doit être strictement positif ($decoderSigma)." }
        require(offsetSdX >= 0.0 && offsetSdY >= 0.0) { "Les écarts-types des décalages ne peuvent pas être négatifs ($offsetSdX, $offsetSdY)." }
        require(thresholds.isNotEmpty() && thresholds.all { it > 0.0 && it < 1.0 }) { "Les seuils doivent être dans ]0 ; 1[ ($thresholds)." }
        require(oovPrior > 0.0 && oovPrior < 1.0) { "oovPrior doit être dans ]0 ; 1[ ($oovPrior)." }
        require(beam >= 1) { "Le faisceau doit garder au moins un préfixe ($beam)." }
        require(offsetScales.isNotEmpty() && offsetScales.all { it >= 0.0 && it.isFinite() }) { "Les facteurs de décalage doivent être positifs ($offsetScales)." }
        require(users >= 1) { "Au moins un utilisateur est nécessaire ($users)." }
        require(streamWords >= 1) { "Au moins un mot par utilisateur est nécessaire ($streamWords)." }
        require(buckets.zipWithNext().all { (a, b) -> a < b } && buckets.all { it >= 1 }) { "Les tranches doivent être strictement croissantes et positives ($buckets)." }
        require(transferCorrelation in 0.0..1.0) { "La corrélation doit être dans [0 ; 1] ($transferCorrelation)." }
        require(priorWeight > 0.0) { "Le poids du point de départ doit être strictement positif ($priorWeight)." }
        require(trainingWords.all { it >= 1 }) { "Un entraînement compte au moins un mot ($trainingWords)." }
        require(trainingCalm > 0.0) { "Le facteur de recopie doit être strictement positif ($trainingCalm)." }
        require(trainingWeight > 0.0) { "Le poids d'une frappe d'entraînement doit être strictement positif ($trainingWeight)." }
        require(threads >= 1) { "Au moins un fil est nécessaire ($threads)." }
    }

    /** Le plus grand index de tranche : les mots au-delà du dernier seuil forment la dernière tranche. */
    fun bucketLabels(): List<String> {
        val edges = listOf(0) + buckets
        return edges.indices.map { i -> if (i == edges.lastIndex) "≥ ${edges[i]} mots" else "${edges[i]}–${edges[i + 1]} mots" }
    }

    fun bucketOf(wordIndex: Int): Int {
        val i = buckets.indexOfFirst { wordIndex < it }
        return if (i < 0) buckets.size else i
    }
}
