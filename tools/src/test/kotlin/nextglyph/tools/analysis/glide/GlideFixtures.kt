package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideGeometry
import nextglyph.engine.glide.GlideLayout
import nextglyph.engine.glide.Point
import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.ngram.NgramPruning
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** Lexiques, disposition et tracés faits main pour les tests du glissement. */
internal object GlideFixtures {

    fun resource(name: String): ByteArray = GlideFixtures::class.java.getResourceAsStream("/glide/$name")!!.use { it.readBytes() }

    /** Très petit modèle au hasard, exporté par `tools/glide/train.py`. */
    fun tinyModel(): ByteArray = resource("tiny.nggm")


    private val rows = listOf("qwertyuiop" to 0.5, "asdfghjkl" to 1.0, "zxcvbnm" to 2.0)

    /** Disposition QWERTY en unités de touche (rangées à 0,6 ; 1,8 ; 3,0). */
    val centres: Map<Char, Point> = rows.flatMapIndexed { r, (letters, left) ->
        letters.mapIndexed { i, c -> c to Point(left + i, ROW_HEIGHT * r + ROW_HEIGHT / 2) }
    }.toMap()

    private const val ROW_HEIGHT = 1.2

    val layout = GlideLayout(centres)

    /** Le tracé parfait de [word]. */
    fun ideal(word: String, points: Int = 32): List<Point> = GlideGeometry.resample(layout.path(word), points)

    fun lexicon(tag: String, vararg words: Pair<String, Long>): Lexicon {
        val builder = LexiconBuilder(tag)
        for ((word, frequency) in words) builder.add(word, frequency)
        return builder.build()
    }

    fun set(tag: String, vararg words: Pair<String, Long>): LexiconSet = LexiconSet(lexicon(tag, *words))

    fun modelBytes(vararg sentences: String): ByteArray {
        val builder = NgramModelBuilder("fr", NgramPruning(minBigramCount = 1, minTrigramCount = 1, minTrigramGain = 0.0))
        for (sentence in sentences) builder.addSentence(sentence.split(' '), 3)
        return builder.build()
    }

    fun model(vararg sentences: String): NgramModel = NgramModel.load(ByteBuffer.wrap(modelBytes(*sentences)))

    fun sample(target: String, session: String = "s", previous: String? = null, plausible: Boolean = true) =
        GlideSample(session, target, previous, ideal(target), plausible)

    /** Ligne JSONL d'une saisie dont le tracé suit les touches de [traced] (coordonnées normalisées). */
    fun line(
        word: String,
        traced: String = word,
        session: String = "s1",
        sentence: String = word,
        index: Int = 0,
        language: String? = "en",
        layoutName: String = "qwerty",
        dual: Int = 0,
    ): String {
        val path = layout.path(traced).ifEmpty { listOf(centres.getValue('q')) }
        val data = path.joinToString(",") { """{"x":${number(it.x / 10)},"y":${number(it.y / 3.6)},"t":1}""" }
        val extra = if (language == null) "" else ""","language":"$language","layout":"$layoutName","dual_finger":$dual"""
        return """{"word":"$word","session":"$session","sentence":"$sentence","word_idx":$index,"data":[$data]$extra}"""
    }

    fun layoutJson(): String = centres.entries.joinToString(",", """{"keys":[""", "]}") { (c, p) ->
        """{"letter":"$c","cx":${number(p.x / 10)},"cy":${number(p.y / 3.6)}}"""
    }

    private fun number(value: Double) = String.format(Locale.ROOT, "%.9f", value)

    /** Dossiers d'une mesure complète : jeu et dispositions dans `data`, lexiques et bigrammes dans `lexicons`. */
    fun corpus(root: Path): Pair<Path, Path> {
        val data = Files.createDirectories(root.resolve("data"))
        val lexicons = Files.createDirectories(root.resolve("lexicons"))
        for (name in listOf("qwerty", "azerty")) Files.writeString(data.resolve("$name.json"), layoutJson())
        Files.write(
            data.resolve("swipe5.jsonl"),
            listOf(
                line("hello", session = "a"),
                line("help", session = "b", sentence = "please help", index = 1),
                line("merci", language = "fr", layoutName = "azerty", session = "c"),
                line("salut", traced = "pm", language = "fr", layoutName = "azerty", session = "d"),
                line("merci", language = "fr", layoutName = "qwerty", session = "e"),
                line("hallo", language = "de", session = "f"),
            ),
        )
        Files.write(data.resolve("test.jsonl"), listOf(line("hello", language = null)))
        lexicon("en", "hello" to 10L, "help" to 5L, "please" to 8L).let { Files.write(lexicons.resolve("en.nglx"), it.toByteArray()) }
        lexicon("fr", "merci" to 10L, "salut" to 5L).let { Files.write(lexicons.resolve("fr-lexique.nglx"), it.toByteArray()) }
        lexicon("fr", "bonjour" to 1L).let { Files.write(lexicons.resolve("fr-dicollecte.nglx"), it.toByteArray()) }
        Files.write(lexicons.resolve("en.ngrm"), modelBytes("please help", "please hello"))
        return data to lexicons
    }

    fun config() = GlideConfig(replicates = 100, threads = 2)
}
