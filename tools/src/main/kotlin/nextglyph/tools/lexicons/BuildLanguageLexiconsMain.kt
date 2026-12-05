package nextglyph.tools.lexicons

import kotlin.system.exitProcess

/** Point d'entrée de `:tools:buildLanguageLexicons` (la logique est dans [BuildLanguageLexiconsCli]). */
fun main(args: Array<String>) {
    exitProcess(BuildLanguageLexiconsCli().run(args, System.out, System.err))
}
