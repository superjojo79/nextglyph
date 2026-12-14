package nextglyph.tools.analysis.nc2

import nextglyph.tools.analysis.CorpusAnalysis.Companion.f
import nextglyph.tools.analysis.noisy.NoisyExperiment

/** Mise en forme Markdown des résultats de [Nc2Analysis]. */
internal class Nc2Report(private val config: Nc2Config) {

    fun render(results: List<NoisyExperiment>): String {
        val out = StringBuilder()
        out.appendLine("# Résultats bruts de `:tools:analyzeNc2` (NC2)").appendLine()
        out.appendLine("Configuration : ${describe()}").appendLine()
        for (r in results.sortedWith(compareBy({ it.language.code }, { it.sigma }))) {
            out.appendLine("## ${r.language.code}, σ = ${r.sigma}").appendLine()
            out.appendLine("Échelle des mots hors lexique : ${f(r.oovNatsPerLetter, 2)} nats par lettre.").appendLine()
            out.appendLine(r.counts.entries.joinToString(" ; ") { "${it.key} : ${it.value}" } + ".").appendLine()
            val groups = r.tallies.values.flatMap { it.keys }.distinct().sortedWith(compareBy({ it == StructureExperiment.CLEAN_UNKNOWN }, { it != StructureExperiment.ALL_FAULTS }, { it }))
            for (group in groups) table(out, r, group)
            learning(out, r)
        }
        return out.toString()
    }

    private fun describe() = "phrases ${config.sentences}, hors lexique ${config.unknownSentences}, σ ${config.sigmas}, σ du décodeur ${config.decoderSigma}, " +
        "taux omission ${config.rates.omission} ajout ${config.rates.insertion} inversion ${config.rates.transposition}, " +
        "décalages σx ${config.offsetSdX} σy ${config.offsetSdY}, seuils ${config.thresholds}, décalages ×${config.offsetScales}, utilisateurs ${config.users}, mots par utilisateur ${config.streamWords}, " +
        "tranches ${config.buckets}, corrélation ${config.transferCorrelation}, entraînements ${config.trainingWords}, graine ${config.seed}"

    private fun table(out: StringBuilder, r: NoisyExperiment, group: String) {
        out.appendLine("### $group").appendLine()
        out.append("| Utilisateur et méthode | n | 1er | 3 premiers |")
        for (t in config.thresholds) out.append(" ≥ ${f(t, 2)} : juste / faux |")
        out.appendLine().append("|---|---|---|---|")
        for (t in config.thresholds) out.append("---|")
        out.appendLine()
        for ((method, byGroup) in r.tallies) {
            val tally = byGroup[group] ?: continue
            out.append("| $method | ${tally.n} | ${pct(tally.top1, tally.n)} | ${pct(tally.top3, tally.n)} |")
            for (i in config.thresholds.indices) {
                val completion = if (tally.completed[i] > 0) " (+ ${pct(tally.completed[i], tally.n, 2)} complétions)" else ""
                out.append(" ${pct(tally.fixed[i], tally.n)} / ${pct(tally.wrong[i], tally.n, 2)}$completion |")
            }
            out.appendLine()
        }
        out.appendLine()
    }

    private fun learning(out: StringBuilder, r: NoisyExperiment) {
        if (r.extreme.isEmpty()) return
        out.appendLine("### Mode extrême : modèle spatial propre au mode, par tranche de mots déjà tapés").appendLine()
        out.appendLine("| Décalages | Modèle spatial | Tranche | Mots | Lettres décodées fausses | Mots bloqués | Mots finis faux |")
        out.appendLine("|---|---|---|---|---|---|---|")
        for ((label, c) in r.extreme) {
            val parts = label.split(" | ", limit = 3)
            out.appendLine("| ${parts[0]} | ${parts.getOrElse(1) { "" }} | ${parts.getOrElse(2) { "" }} | ${c.words} | ${pct(c.wrongLetters, c.letters, 2)} | ${pct(c.blocked, c.words, 2)} | ${pct(c.wrongText, c.words, 2)} |")
        }
        out.appendLine()
    }

    private fun pct(part: Long, total: Long, decimals: Int = 1): String = if (total == 0L) "-" else f(100.0 * part / total, decimals) + " %"
}
