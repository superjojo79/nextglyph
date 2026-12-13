package nextglyph.tools.analysis.noisy

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(AnalyzeNoisyCli.run(args, System.out, System.err))
}
