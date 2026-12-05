package nextglyph.tools.analysis.extreme

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(AnalyzeExtremeCli.run(args, System.out, System.err))
}
