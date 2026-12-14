package nextglyph.tools.analysis.nc2

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(AnalyzeNc2Cli.run(args, System.out, System.err))
}
