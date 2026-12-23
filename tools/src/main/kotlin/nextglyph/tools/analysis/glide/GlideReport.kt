package nextglyph.tools.analysis.glide

import java.util.Locale

/** Résultats d'un groupe d'évaluation. [wideTop1]/[narrowTop1] : contrôle de l'élagage sur un échantillon. */
class GlideGroupResult(
    val group: GlideGroup,
    val outcomes: List<GlideOutcome>,
    val latency: Latency,
    val pruningSample: Int,
    val narrowTop1: Double,
    val wideTop1: Double,
)

/** Mise en forme Markdown des résultats de G1. */
class GlideReport(private val config: GlideConfig) {

    fun render(results: List<GlideGroupResult>): String = buildString {
        appendLine("# G1 : résultats du décodeur de glissement")
        appendLine()
        appendLine(
            "Paramètres : keyWeight ${number(config.keyWeight)}, keyBonus ${number(config.keyBonus)}, spatialScale ${number(config.spatialScale)}, " +
                "priorWeight ${number(config.priorWeight)}, ${config.points} points, faisceau ${config.beam}, marge ${number(config.margin)}, " +
                "rayons ${number(config.startRadius)} / ${number(config.endRadius)}, budget ${config.budget}, λ ${number(config.lambda)}.",
        )
        for (result in results) group(result)
    }

    private fun StringBuilder.group(result: GlideGroupResult) {
        val group = result.group
        val outcomes = result.outcomes
        appendLine()
        appendLine("## ${group.name}")
        appendLine()
        appendLine("Saisies : ${group.total}, évaluées : ${group.samples.size}, hors lexique : ${percent(group.outOfLexiconRate)} %.")
        for (exclusion in Exclusion.entries) appendLine("- écartées, ${exclusion.label} : ${group.excluded[exclusion] ?: 0}")
        appendLine()
        appendLine("| Traces | n | Contexte | Top-1 % [IC 95 %] | Top-3 % [IC 95 %] |")
        appendLine("|---|---|---|---|---|")
        val plausible = outcomes.filter { it.sample.plausible }
        for ((label, part) in listOf("toutes" to outcomes, "plausibles" to plausible)) {
            row(label, part, "sans", { it.rank })
            row(label, part, "avec", { it.contextRank })
        }
        appendLine()
        val all = criterion(outcomes)
        val kept = criterion(plausible)
        appendLine("Critère (top-1 ≥ 85 % et top-3 ≥ 94 %, avec contexte) : toutes les traces **$all**, traces plausibles **$kept**.")
        val unknown = group.excluded[Exclusion.OUT_OF_LEXICON] ?: 0
        val denominator = outcomes.size + unknown
        if (denominator > 0) {
            val top1 = outcomes.filter { it.contextRank == 1 }.size.toDouble() / denominator
            val top3 = outcomes.filter { it.contextRank in 1..3 }.size.toDouble() / denominator
            appendLine("En comptant les mots hors lexique comme des échecs : top-1 ${percent(top1)} %, top-3 ${percent(top3)} %.")
        }
        appendLine()
        appendLine("| Longueur | n | Top-1 % | Top-3 % |")
        appendLine("|---|---|---|---|")
        for ((label, range) in LENGTHS) {
            val part = outcomes.filter { it.sample.length in range }
            appendLine("| $label | ${part.size} | ${share(part) { it.contextRank == 1 }} | ${share(part) { it.contextRank in 1..3 }} |")
        }
        val elided = outcomes.filter { '\'' in it.sample.target }
        appendLine("| mots à apostrophe | ${elided.size} | ${share(elided) { it.contextRank == 1 }} | ${share(elided) { it.contextRank in 1..3 }} |")
        appendLine()
        val sessions = GlideStatistics.perSession(outcomes, MINIMUM_PER_SESSION)
        if (sessions.isNotEmpty()) {
            val q = listOf(0.0, 0.1, 0.5, 0.9, 1.0).joinToString(" / ") { percent(GlideStatistics.quantile(sessions, it)) }
            appendLine("Top-1 par session (${sessions.size} sessions d'au moins $MINIMUM_PER_SESSION traces), min / p10 / médiane / p90 / max : $q %.")
        }
        appendLine(
            "Latence (un fil, ${result.latency.count} décodages) : médiane ${number(result.latency.median)} ms, " +
                "p95 ${number(result.latency.p95)} ms.",
        )
        appendLine("Budget épuisé : ${outcomes.filter { it.exhausted }.size} traces.")
        appendLine(
            "Contrôle de l'élagage (${result.pruningSample} traces, avec contexte) : top-1 ${percent(result.narrowTop1)} %, " +
                "avec un élagage beaucoup plus large ${percent(result.wideTop1)} %.",
        )
    }

    private fun StringBuilder.row(label: String, part: List<GlideOutcome>, context: String, rank: (GlideOutcome) -> Int) {
        val top1 = GlideStatistics.proportion(part, config.replicates, config.seed) { rank(it) == 1 }
        val top3 = GlideStatistics.proportion(part, config.replicates, config.seed) { rank(it) in 1..3 }
        appendLine("| $label | ${part.size} | $context | ${interval(top1)} | ${interval(top3)} |")
    }

    /** Confusions les plus fréquentes, agrégées (au moins [MINIMUM_CONFUSION] occurrences, sans session). */
    fun confusions(name: String, outcomes: List<GlideOutcome>): String = buildString {
        appendLine()
        appendLine("### Confusions fréquentes, $name")
        appendLine()
        val pairs = GlideStatistics.confusions(outcomes, MINIMUM_CONFUSION).take(CONFUSIONS)
        if (pairs.isEmpty()) {
            appendLine("Aucune paire vue au moins $MINIMUM_CONFUSION fois.")
            return@buildString
        }
        appendLine("| Attendu → proposé | Fois |")
        appendLine("|---|---|")
        for ((pair, count) in pairs) appendLine("| ${pair.first} → ${pair.second} | $count |")
    }

    fun criterion(outcomes: List<GlideOutcome>): String {
        if (outcomes.isEmpty()) return "sans objet"
        val top1 = GlideStatistics.share(outcomes) { it.contextRank == 1 }
        val top3 = GlideStatistics.share(outcomes) { it.contextRank in 1..3 }
        return if (top1 >= TOP1_TARGET && top3 >= TOP3_TARGET) "atteint" else "non atteint"
    }

    private fun share(part: List<GlideOutcome>, hit: (GlideOutcome) -> Boolean): String =
        if (part.isEmpty()) "—" else percent(GlideStatistics.share(part, hit))

    private fun interval(p: Proportion): String = if (p.count == 0) "—" else "${percent(p.value)} [${percent(p.low)} ; ${percent(p.high)}]"

    private fun percent(value: Double): String = String.format(Locale.ROOT, "%.2f", value * PERCENT)

    private fun number(value: Double): String = String.format(Locale.ROOT, "%.2f", value)

    private companion object {
        const val PERCENT = 100.0
        const val TOP1_TARGET = 0.85
        const val TOP3_TARGET = 0.94
        const val MINIMUM_PER_SESSION = 10
        const val MINIMUM_CONFUSION = 3
        const val CONFUSIONS = 30
        val LENGTHS = listOf("2–3 lettres" to 0..3, "4–6 lettres" to 4..6, "7 lettres et plus" to 7..Int.MAX_VALUE)
    }
}
