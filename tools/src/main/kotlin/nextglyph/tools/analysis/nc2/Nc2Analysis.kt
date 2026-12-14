package nextglyph.tools.analysis.nc2

import nextglyph.tools.analysis.SpaceInput
import nextglyph.tools.analysis.noisy.NoisyExperiment
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Expérience NC2 : volets 1 ([StructureExperiment]), 2 et 3 ([LearningExperiment]) par langue et par σ. */
class Nc2Analysis(private val config: Nc2Config = Nc2Config(), private val log: (String) -> Unit = {}) {

    fun run(inputs: List<SpaceInput>): String {
        require(inputs.isNotEmpty()) { "Au moins une langue est nécessaire." }
        val jobs = ArrayList<Callable<NoisyExperiment>>()
        for (input in inputs) for (sigma in config.sigmas) jobs += Callable { experiment(input, sigma) }
        val pool = Executors.newFixedThreadPool(minOf(config.threads, jobs.size))
        val results = try {
            pool.invokeAll(jobs).map { it.get() }
        } finally {
            pool.shutdown()
        }
        return Nc2Report(config).render(results)
    }

    internal fun experiment(input: SpaceInput, sigma: Double): NoisyExperiment {
        val started = System.nanoTime()
        val result = NoisyExperiment(input.input.language, sigma)
        StructureExperiment(config).run(input, sigma, result)
        log("NC2 volet 1 ${input.input.language.code} σ=$sigma en ${(System.nanoTime() - started) / NANOS_PER_SECOND} s")
        LearningExperiment(config).run(input, sigma, result)
        log("NC2 volets 2-3 ${input.input.language.code} σ=$sigma en ${(System.nanoTime() - started) / NANOS_PER_SECOND} s")
        return result
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000L
    }
}
