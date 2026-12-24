package nextglyph.engine.glide

import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.ngram.NgramModel
import kotlin.math.exp
import kotlin.math.ln

/** Lexiques, disposition et tracés faits main pour les tests du glissement. */
internal object GlideFixtures {

    fun resource(name: String): ByteArray = GlideFixtures::class.java.getResourceAsStream("/glide/$name")!!.use { it.readBytes() }

    /** Très petit modèle au hasard, exporté par `tools/glide/train.py`. */
    fun tinyModel(): ByteArray = resource("tiny.nggm")

    private val rows = listOf("qwertyuiop" to 0.5, "asdfghjkl" to 1.0, "zxcvbnm" to 2.0)

    private const val ROW_HEIGHT = 1.2

    /** Disposition QWERTY en unités de touche (rangées à 0,6 ; 1,8 ; 3,0). */
    val centres: Map<Char, Point> = rows.flatMapIndexed { r, (letters, left) ->
        letters.mapIndexed { i, c -> c to Point(left + i, ROW_HEIGHT * r + ROW_HEIGHT / 2) }
    }.toMap()

    val layout = GlideLayout(centres)

    /** Le tracé parfait de [word]. */
    fun ideal(word: String, points: Int = 32): List<Point> = GlideGeometry.resample(layout.path(word), points)

    /** Colonnes d'un modèle idéalisé : chaque point vise les touches d'après leur distance, avec un peu de blanc. */
    fun columns(trace: List<Point>, keyBonus: Double = 1.0, layout: GlideLayout = this.layout): GlideColumns = LearnedColumns(
        trace.map { p ->
            val weights = DoubleArray(GlideLayout.LETTERS + 1) {
                if (it == 0) 0.05 else exp(-4 * GlideGeometry.squaredToSegment(p, layout.centre(it - 1), layout.centre(it - 1)))
            }
            val total = weights.sum()
            DoubleArray(weights.size) { ln(weights[it] / total + 1e-30) }
        },
        keyBonus,
    )

    fun set(tag: String, vararg words: Pair<String, Long>): LexiconSet = LexiconSet(LexiconFixtures.lexicon(words.toList(), tag))

    fun model(vararg sentences: String): NgramModel = NgramFixtures.model(sentences.map { it to 2 })
}
