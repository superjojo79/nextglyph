package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideLayout
import nextglyph.engine.glide.GlideNetwork
import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.tools.analysis.AnalysisException
import nextglyph.tools.wordlists.Language
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** Définition d'un groupe : fichier du jeu, langue et disposition retenues. */
class GlideSource(val name: String, val file: String, val language: Language, val layout: String)

/**
 * La mesure G1 : lit le jeu de [data] (dossier des fichiers FUTO et des dispositions), les lexiques et bigrammes de
 * [lexicons] (ceux de l'application), évalue les groupes de test, ou cherche les hyperparamètres sur le seul jeu de
 * développement ([tune]). Avec un [network], le décodeur utilise le modèle appris (G1b).
 */
class GlideAnalysis(
    private val data: Path,
    private val lexicons: Path,
    private val config: GlideConfig = GlideConfig(),
    private val network: GlideNetwork? = null,
    private val progress: (String) -> Unit = {},
) {

    private class Resources(val set: LexiconSet, val model: NgramModel?)

    private val resources = HashMap<Language, Resources>()

    private fun bytes(file: Path): ByteBuffer {
        if (!Files.isRegularFile(file)) throw AnalysisException("Fichier absent : $file (lancer :tools:buildLexicons).")
        return ByteBuffer.wrap(Files.readAllBytes(file))
    }

    private fun resources(language: Language): Resources = resources.getOrPut(language) {
        val members = LexiconLanguage.files(language.code).map { Lexicon.load(bytes(lexicons.resolve(it.name))) }
        val ngram = lexicons.resolve("${language.code}.ngrm")
        Resources(LexiconLanguage.assemble(language.code, members), if (Files.isRegularFile(ngram)) NgramModel.load(bytes(ngram)) else null)
    }

    private fun layout(name: String): GlideLayout = GlideFutoLayout.read(data.resolve("$name.json"), config)

    private fun load(sources: List<GlideSource>): List<GlideGroup> {
        val groups = sources.map { GlideGroup(it.name, it.language) }
        val preparations = sources.map { GlidePreparation(resources(it.language).set, layout(it.layout), config) }
        for (file in sources.map { it.file }.distinct()) {
            progress("Lecture de $file")
            GlideReader.read(data.resolve(file), config) { record ->
                for ((i, source) in sources.withIndex()) {
                    if (source.file == file && source.language.code == record.language && source.layout == record.layout) {
                        preparations[i].add(groups[i], record)
                    }
                }
            }
        }
        return groups
    }

    private fun evaluation(source: GlideSource, config: GlideConfig): GlideEvaluation {
        val r = resources(source.language)
        return GlideEvaluation(r.set, layout(source.layout), r.model, config, network)
    }

    /** Évalue les groupes [sources] et rend le rapport Markdown, avec les confusions des groupes français. */
    fun run(sources: List<GlideSource> = TEST_GROUPS): String {
        val report = GlideReport(config)
        val results = load(sources).zip(sources) { group, source ->
            progress("${source.name} : ${group.samples.size} traces")
            val evaluation = evaluation(source, config)
            val outcomes = evaluation.evaluate(group.samples)
            progress("${source.name} : latence et contrôle de l'élagage")
            val sample = spread(group.samples, PRUNING_SAMPLE)
            val narrow = top1(spread(outcomes, PRUNING_SAMPLE))
            val wide = top1(evaluation(source, config.wide()).evaluate(sample))
            GlideGroupResult(group, outcomes, evaluation.latency(group.samples), sample.size, narrow, wide)
        }
        return report.render(results) + results.zip(sources).filter { it.second.language == Language.FR }
            .joinToString("") { (result, source) -> report.confusions(source.name, result.outcomes) }
    }

    /**
     * Grille des hyperparamètres sur [dev] seulement (au plus [size] traces régulièrement espacées) : top-1 et top-3
     * avec contexte pour chaque combinaison (keyBonus, keyWeight, spatialScale, priorWeight).
     */
    fun tune(
        keyBonuses: List<Double> = KEY_BONUSES,
        keyWeights: List<Double> = KEY_WEIGHTS,
        spatialScales: List<Double> = SPATIAL_SCALES,
        priorWeights: List<Double> = PRIOR_WEIGHTS,
        dev: GlideSource = DEV,
        size: Int = DEV_SAMPLE,
    ): String {
        val samples = spread(load(listOf(dev))[0].samples, size)
        val grid = keyBonuses.flatMap { bonus -> keyWeights.map { config.copy(keyBonus = bonus, keyWeight = it) } }
            .flatMap { c -> spatialScales.map { c.copy(spatialScale = it) } }
            .flatMap { c -> priorWeights.map { c.copy(priorWeight = it) } }
        return buildString {
            appendLine("# G1 : grille sur le jeu de développement (${dev.name}, ${samples.size} traces)")
            appendLine()
            appendLine("| keyBonus | keyWeight | spatialScale | priorWeight | Top-1 % | Top-3 % |")
            appendLine("|---|---|---|---|---|---|")
            for (tried in grid) {
                val outcomes = evaluation(dev, tried).evaluate(samples)
                val line = String.format(
                    Locale.ROOT,
                    "| %.2f | %.2f | %.2f | %.2f | %.2f | %.2f |",
                    tried.keyBonus,
                    tried.keyWeight,
                    tried.spatialScale,
                    tried.priorWeight,
                    top1(outcomes) * PERCENT,
                    GlideStatistics.share(outcomes) { it.contextRank in 1..3 } * PERCENT,
                )
                progress(line)
                appendLine(line)
            }
        }
    }

    /** La même grille pour le modèle appris : `keyWeight` n'y sert pas. */
    fun tuneLearned(): String = tune(LEARNED_KEY_BONUSES, listOf(config.keyWeight), LEARNED_SPATIAL_SCALES, LEARNED_PRIOR_WEIGHTS)

    private fun top1(outcomes: List<GlideOutcome>): Double = GlideStatistics.share(outcomes) { it.contextRank == 1 }

    companion object {
        val DEV = GlideSource("swipe5 QWERTY anglais (développement)", "swipe5.jsonl", Language.EN, "qwerty")

        val TEST_GROUPS = listOf(
            GlideSource("Test swipe-1, QWERTY anglais", "test.jsonl", Language.EN, "qwerty"),
            GlideSource("swipe5, AZERTY français", "swipe5.jsonl", Language.FR, "azerty"),
            GlideSource("swipe5, QWERTY français", "swipe5.jsonl", Language.FR, "qwerty"),
        )

        val KEY_BONUSES = listOf(0.0, 0.3, 0.5, 0.7)
        val KEY_WEIGHTS = listOf(1.5, 2.0, 3.0)
        val SPATIAL_SCALES = listOf(0.3, 0.4, 0.6)
        val PRIOR_WEIGHTS = listOf(0.4, 0.5, 0.6)

        val LEARNED_KEY_BONUSES = listOf(0.0, 0.5, 1.0)
        val LEARNED_SPATIAL_SCALES = listOf(1.0)
        val LEARNED_PRIOR_WEIGHTS = listOf(0.3, 0.5, 0.7, 1.0)
        private const val DEV_SAMPLE = 4_000
        private const val PRUNING_SAMPLE = 1_500
        private const val PERCENT = 100.0

        /** Au plus [size] éléments régulièrement espacés de [items]. */
        fun <T> spread(items: List<T>, size: Int): List<T> {
            require(size >= 1) { "L'échantillon compte au moins un élément ($size)." }
            return if (items.size <= size) items else List(size) { items[(it.toLong() * items.size / size).toInt()] }
        }
    }
}
