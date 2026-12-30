package nextglyph.tools.training

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(BuildTrainingPhrasesCli.run(args, System.out, System.err))
}
