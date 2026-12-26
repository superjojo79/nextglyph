package zz

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lm.NeuralLm
import nextglyph.engine.lm.NeuralReranker
import nextglyph.engine.predict.Candidate
import nextglyph.engine.predict.CandidateRanker
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.PredictionConfig
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.predict.WordTaps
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

    val model = NeuralLm.load(File(dir, "fr.nglm").readBytes(), "fr")
    val stack = PredictionStack.build(base, KeyboardLayouts.AZERTY, config = PredictionConfig())
    stack.useNgrams(grams)
    val predictor = stack.base
    val state = predictor.initialLanguageState("fr")
    val settings = PredictionSettings()
    val sentences = listOf(
        "hier soir nous avons parlé avec le voisin de la maison et ",
        "je pense que la réunion de demain matin sera ",
        "",
        "il faut vraiment que tu regardes ",
    )

    // Trois passes : sans second avis, avec reclassement seul (avant #105), avec reclassement et juge (#105).
    fun run(mode: Int, rounds: Int) {
        val input = ArrayList<Double>(); val background = ArrayList<Double>(); val judged = ArrayList<Double>(); val judgeOnly = ArrayList<Double>(); val contexts = ArrayList<Double>(); var sink = 0
        for (round in 0 until rounds) {
            for ((i, w) in typed.withIndex().take(120)) {
                val sentence = sentences[i % sentences.size]
                var neural = 0.0; var judge = 0.0; var asked = false
                var start = System.nanoTime()
                val reranker = if (mode == 0) null else NeuralReranker(model, sentence)
                val context = (System.nanoTime() - start) / 1e6
                if (round > 0 && mode != 0) contexts.add(context)
                val ranker = reranker?.let { r ->
                    object : CandidateRanker {
                        override fun rank(candidates: List<Candidate>): List<Candidate> {
                            val s = System.nanoTime()
                            return r.rank(candidates).also { neural += (System.nanoTime() - s) / 1e6 }
                        }

                        override fun contextProbabilities(texts: List<String>): List<Double>? {
                            if (mode != 2) return null
                            val s = System.nanoTime()
                            return r.contextProbabilities(texts).also { val d = (System.nanoTime() - s) / 1e6; neural += d; judge += d; asked = true }
                        }
                    }
                }
                for (n in 1..w.length) {
                    neural = 0.0; judge = 0.0; asked = false
                    val t = WordTaps(taps[i].taps.take(n))
                    start = System.nanoTime()
                    val p = predictor.predict(sentence + w.substring(0, n), state, settings, t, ranker)
                    val total = (System.nanoTime() - start) / 1e6
                    sink += p.inserted.length
                    if (round > 0) {
                        input.add(total - neural)
                        if (mode != 0) background.add(neural)
                        if (asked) { judged.add(neural); judgeOnly.add(judge) }
                    }
                }
            }
        }
        fun q(l: List<Double>) = if (l.isEmpty()) "-" else "n=${l.size} p50=${"%.1f".format(l.sorted()[((l.size - 1) * .5).toInt()])} p95=${"%.1f".format(l.sorted()[((l.size - 1) * .95).toInt()])} max=${"%.1f".format(l.max())} ms"
        println(listOf("SANS AVIS", "RECLASSEMENT (avant #105)", "RECLASSEMENT + JUGE (#105)")[mode] + " ($sink)")
        println("  fil de saisie par frappe     ${q(input)}")
        println("  lecture du contexte (par mot) ${q(contexts)}")
        println("  arrière-plan par frappe      ${q(background)}")
        println("  arrière-plan, mot jugé       ${q(judged)}")
        println("  dont juge                    ${q(judgeOnly)}")
    }
    run(0, 2); run(1, 3); run(2, 3); run(1, 3); run(2, 3)
}
