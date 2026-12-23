package nextglyph.tools.analysis.glide

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(AnalyzeGlideCli.run(args, System.out, System.err))
}
