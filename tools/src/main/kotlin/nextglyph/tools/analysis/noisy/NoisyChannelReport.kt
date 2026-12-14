package nextglyph.tools.analysis.noisy

import nextglyph.tools.analysis.CorpusAnalysis.Companion.f

/** Mise en forme Markdown des résultats de [NoisyChannelAnalysis]. */
internal class NoisyChannelReport(private val config: NoisyChannelConfig) {

    fun render(results: List<NoisyExperiment>): String {
        val out = StringBuilder()
        out.appendLine("# Résultats bruts de `:tools:analyzeNoisy` (NC1)").appendLine()
        out.appendLine("Configuration : $config").appendLine()
        for (r in results.sortedWith(compareBy({ it.language.code }, { it.sigma }))) {
            out.appendLine("## ${r.language.code}, σ = ${r.sigma}").appendLine()
            out.appendLine("Échelle des mots hors lexique : ${f(r.oovNatsPerLetter, 2)} nats par lettre.").appendLine()
            out.appendLine(r.counts.entries.joinToString(" ; ") { "${it.key} : ${it.value}" } + ".").appendLine()
            val groups = r.tallies.values.flatMap { it.keys }.distinct().sortedWith(compareBy({ it.startsWith("espace") }, { it.startsWith("hors") }, { it }))
            for (group in groups) table(out, r, group)
            extreme(out, r)
        }
        return out.toString()
    }

    private fun table(out: StringBuilder, r: NoisyExperiment, group: String) {
        out.appendLine("### $group").appendLine()
        out.append("| Méthode | n | 1er | 3 premiers |")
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

    private fun extreme(out: StringBuilder, r: NoisyExperiment) {
        if (r.extreme.isEmpty()) return
        out.appendLine("### Mode extrême, disposition classique : mots bloqués selon l'ensemble actif").appendLine()
        out.appendLine("| Variante | Mots | Bloqués | Bloqués après une lettre fausse | Mots finis faux | Lettres décodées fausses | Lettres actives (rang ≥ 2) |")
        out.appendLine("|---|---|---|---|---|---|---|")
        for ((label, c) in r.extreme) {
            out.appendLine(
                "| $label | ${c.words} | ${pct(c.blocked, c.words, 2)} | ${pct(c.blockedAfterError, c.wordsWithError, 1)} (de ${c.wordsWithError}) | " +
                    "${pct(c.wrongText, c.words, 2)} | ${pct(c.wrongLetters, c.letters, 2)} | ${f(c.meanActive, 2)} |",
            )
        }
        out.appendLine()
    }

    private fun pct(part: Long, total: Long, decimals: Int = 1): String = if (total == 0L) "-" else f(100.0 * part / total, decimals) + " %"
}
