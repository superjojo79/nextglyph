package nextglyph.tools.analysis.cost

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import kotlin.system.exitProcess

/** Point d'entrée de `:tools:analyzeCost` (voir [AnalyzeCostCli]) ; les allocations sont celles du fil de mesure. */
fun main(arguments: Array<String>) {
    val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
    exitProcess(AnalyzeCostCli.run(arguments, System.out, System.err, allocatedBytes = { threads.currentThreadAllocatedBytes }))
}
