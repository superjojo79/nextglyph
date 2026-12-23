package zz

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.PredictionConfig
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.predict.WordTaps
import nextglyph.engine.predict.noisy.NoisyConfig
import nextglyph.engine.session.PredictionStack
import java.io.File
import java.nio.ByteBuffer
import java.util.Random

/** Banc jetable : latence de predict() par frappe, avec et sans la correction sûre. */
fun main(args: Array<String>) {
    val dir = File(args[0])
    fun buf(n: String) = ByteBuffer.wrap(File(dir, n).readBytes())
    val lex = Lexicon.load(buf("fr-lexique.nglx"))
    val base = mapOf("fr" to LexiconSet(listOf(lex, Lexicon.load(buf("fr-dicollecte.nglx"))), listOf(lex)), "en" to LexiconSet(Lexicon.load(buf("en.nglx"))))
    val grams = mapOf("fr" to NgramModel.load(buf("fr.ngrm")), "en" to NgramModel.load(buf("en.ngrm")))
    val random = Random(7)
    val words = base.getValue("fr").completions("", 3000).map { it.key }.distinct().filter { w -> w.length in 4..12 && w.all { it in 'a'..'z' } }
    // 300 mots, un sur deux avec une faute (deux lettres voisines échangées ou une lettre remplacée).
    val typed = List(300) { i ->
        val w = words[random.nextInt(words.size)].toCharArray()
        if (i % 2 == 0) {
            val j = 1 + random.nextInt(w.size - 2)
            if (i % 4 == 0) { val c = w[j]; w[j] = w[j + 1]; w[j + 1] = c } else w[j] = 'a' + random.nextInt(26)
        }
        String(w)
    }
    val taps = typed.map { w -> WordTaps(w.map { TypedTap(it, (random.nextGaussian() * 0.25).coerceIn(-0.5, 0.5), (random.nextGaussian() * 0.25).coerceIn(-0.5, 0.5)) }) }

    fun run(on: Boolean) {
        val start = System.nanoTime()
        val stack = PredictionStack.build(base, KeyboardLayouts.AZERTY, config = PredictionConfig(noisy = NoisyConfig(enabled = on)))
        stack.useNgrams(grams)
        val built = (System.nanoTime() - start) / 1e6
        val predictor = stack.base
        val state = predictor.initialLanguageState("fr")
        val settings = PredictionSettings()
        val letters = ArrayList<Double>(); val ends = ArrayList<Double>(); var sink = 0
        // 4 tours, le premier sert à chauffer la compilation à la volée.
        for (round in 0 until 4) {
            for ((i, w) in typed.withIndex()) {
                for (n in 1..w.length) {
                    val text = "je " + w.substring(0, n)
                    val t = WordTaps(taps[i].taps.take(n))
                    val s = System.nanoTime()
                    val p = predictor.predict(text, state, settings, t)
                    val ms = (System.nanoTime() - s) / 1e6
                    sink += p.inserted.length
                    if (round > 0) { letters.add(ms); if (n == w.length && i % 2 == 0) ends.add(ms) }
                }
            }
        }
        fun q(l: List<Double>, p: Double) = "%.2f".format(l.sorted()[((l.size - 1) * p).toInt()])
        println("${if (on) "AVEC" else "SANS"} construction=${"%.0f".format(built)}ms")
        println("  frappe      n=${letters.size} p50=${q(letters, .5)} p95=${q(letters, .95)} p99=${q(letters, .99)} max=${q(letters, 1.0)} ms")
        println("  fin fautive n=${ends.size} p50=${q(ends, .5)} p95=${q(ends, .95)} p99=${q(ends, .99)} max=${q(ends, 1.0)} ms ($sink)")
    }
    run(false); run(true); run(false); run(true)
}
