package nextglyph.tools.analysis.nc2

import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.predict.TypedTap
import nextglyph.tools.analysis.GaussianTapModel
import nextglyph.tools.analysis.noisy.KeyOffsets
import kotlin.random.Random

/** Probabilités par lettre voulue des fautes de structure d'un utilisateur simulé. */
class StructureRates(val omission: Double = 0.01, val insertion: Double = 0.01, val transposition: Double = 0.005) {
    init {
        require(omission in 0.0..MAX && insertion in 0.0..MAX && transposition in 0.0..MAX) {
            "Les taux doivent être dans [0 ; $MAX] ($omission, $insertion, $transposition)."
        }
    }

    companion object {
        const val MAX = 0.5
        val NONE = StructureRates(0.0, 0.0, 0.0)
    }
}

/** Mot tapé par [UserTypist] : texte, frappes, et nombre de fautes de chaque nature. */
class TypedWord(val typed: String, val taps: List<TypedTap?>, val omissions: Int, val insertions: Int, val transpositions: Int, val substitutions: Int) {
    val structural: Int get() = omissions + insertions + transpositions
    val errors: Int get() = structural + substitutions
}

/**
 * Utilisateur simulé plus réaliste que `GaussianTapModel` seul : chaque lettre est visée avec **son décalage habituel**
 * ([offsets], en largeurs de touche et rangées) puis bruitée par un écart-type [sigma] ; et il commet des fautes de
 * **structure** ([StructureRates]) : lettre sautée, frappe en trop sur la touche voisine, deux lettres inversées.
 */
class UserTypist(layout: KeyboardLayout, sigma: Double, private val offsets: KeyOffsets = KeyOffsets.NONE, private val rates: StructureRates = StructureRates()) {
    private val model = GaussianTapModel(layout, sigma)

    private fun tap(c: Char, random: Random): TypedTap? = model.tap(c, random, offsets.dx(c), offsets.dy(c))

    /** Tape [word] (lettres `a`–`z`). */
    fun type(word: String, random: Random): TypedWord {
        require(word.isNotEmpty() && word.all { it in 'a'..'z' }) { "Le mot doit être fait de lettres a–z ($word)." }
        val taps = ArrayList<TypedTap>()
        var omissions = 0
        var insertions = 0
        var transpositions = 0
        var substitutions = 0
        var i = 0
        while (i < word.length) {
            val c = word[i]
            when {
                random.nextDouble() < rates.omission -> {
                    omissions++
                    i++
                }
                i + 1 < word.length && word[i + 1] != c && random.nextDouble() < rates.transposition -> {
                    val a = tap(word[i + 1], random) ?: error("Lettre hors disposition : $word")
                    val b = tap(c, random) ?: error("Lettre hors disposition : $word")
                    taps += a
                    taps += b
                    transpositions++
                    i += 2
                }
                else -> {
                    val t = tap(c, random) ?: error("Lettre hors disposition : $word")
                    taps += t
                    if (t.letter != c) substitutions++
                    if (random.nextDouble() < rates.insertion) {
                        val extra = model.tap(c, random, offsets.dx(c) + if (random.nextBoolean()) 1.0 else -1.0, offsets.dy(c)) ?: error("Lettre hors disposition : $word")
                        taps += extra
                        insertions++
                    }
                    i++
                }
            }
        }
        return TypedWord(taps.joinToString("") { it.letter.toString() }, taps, omissions, insertions, transpositions, substitutions)
    }
}
