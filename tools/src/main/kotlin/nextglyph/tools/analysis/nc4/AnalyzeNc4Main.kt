package nextglyph.tools.analysis.nc4

import kotlin.system.exitProcess

/** Point d'entrée de `:tools:analyzeExtremeCorrection` (voir [AnalyzeNc4Cli]). */
fun main(arguments: Array<String>) {
    exitProcess(AnalyzeNc4Cli.run(arguments, System.out, System.err))
}
