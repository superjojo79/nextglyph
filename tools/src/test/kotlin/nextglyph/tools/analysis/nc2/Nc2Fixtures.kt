package nextglyph.tools.analysis.nc2

import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.ngram.NgramModelBuilder
import nextglyph.engine.ngram.NgramPruning
import nextglyph.tools.analysis.KeyboardLayout
import nextglyph.tools.analysis.LanguageInput
import nextglyph.tools.analysis.SpaceInput
import nextglyph.tools.analysis.WordListLoader
import nextglyph.tools.wordlists.Language
import java.nio.ByteBuffer
import kotlin.random.Random

/** Petits corpus synthétiques déterministes pour les tests de NC2. */
internal object Nc2Fixtures {
    val frWords = listOf(
        "le", "la", "de", "un", "une", "est", "et", "les", "des", "en", "que", "pour", "dans", "ce", "il", "qui", "ne", "sur", "se", "pas",
        "plus", "par", "je", "avec", "tout", "faire", "son", "mettre", "autre", "on", "mais", "nous", "comme", "ou", "si", "leur", "dire",
        "elle", "avant", "deux", "prendre", "aussi", "donner", "bien", "fois", "vous", "encore", "nouveau", "aller", "cela", "entre", "premier",
        "vouloir", "grand", "mon", "moins", "temps", "tres", "savoir", "voir", "demain", "bonjour", "monsieur", "ordinateur", "toujours",
        "pourquoi", "maison", "voiture", "jardin",
    )
    val enWords = listOf(
        "the", "of", "and", "to", "in", "is", "you", "that", "it", "he", "was", "for", "on", "are", "as", "with", "his", "they", "at", "be",
        "this", "have", "from", "or", "one", "had", "by", "word", "but", "not", "what", "all", "were", "we", "when", "your", "can", "said",
        "there", "use", "an", "each", "which", "she", "do", "how", "their", "if", "will", "up", "other", "about", "out", "many", "then",
        "them", "these", "so", "some", "her", "would", "make", "like", "him", "into", "time", "has", "look", "two", "more", "write", "tomorrow",
    )

    private fun synthetic(words: List<String>, unknown: List<String>, sentences: Int): List<String> {
        val random = Random(7)
        return List(sentences) {
            val count = 4 + random.nextInt(4)
            val picked = List(count) { if (random.nextInt(12) == 0) unknown.random(random) else words.random(random) }
            picked.joinToString(" ").replaceFirstChar { c -> c.uppercase() } + "."
        }
    }

    fun model(vararg sentences: String): NgramModel {
        val builder = NgramModelBuilder("fr", NgramPruning(minBigramCount = 1, minTrigramCount = 1, minTrigramGain = 0.0))
        for (sentence in sentences) builder.addSentence(sentence.split(' '), 3)
        return NgramModel.load(ByteBuffer.wrap(builder.build()))
    }

    private fun input(language: Language, words: List<String>, test: List<String>, layout: KeyboardLayout, model: NgramModel?) =
        SpaceInput(
            LanguageInput(language, WordListLoader.load(words.mapIndexed { i, w -> "$w\t${1_000_000L / (i + 1)}" }.asSequence(), language.code), layout, test),
            model,
        )

    fun inputs(sentences: Int = 150): List<SpaceInput> {
        val fr = synthetic(frWords, listOf("zorglub", "xyzzy", "kikoo"), sentences)
        val en = synthetic(enWords, listOf("zorglub", "xyzzy", "lolz"), sentences)
        return listOf(
            input(Language.FR, frWords, fr, KeyboardLayout.AZERTY, model(*fr.map { it.trimEnd('.').lowercase() }.toTypedArray())),
            input(Language.EN, enWords, en, KeyboardLayout.QWERTY, null),
        )
    }

    /** Configuration très petite mais qui exerce chaque branche : toutes sortes de fautes, mots inconnus, apprentissage. */
    fun config() = Nc2Config(
        sentences = 150, unknownSentences = 150, sigmas = listOf(0.45), decoderSigma = 0.3, rates = StructureRates(0.1, 0.1, 0.08),
        offsetSdX = 0.15, offsetSdY = 0.08, thresholds = listOf(0.5, 0.9), beam = 100, offsetScales = listOf(1.0, 2.0), users = 2,
        streamWords = 120, buckets = listOf(30, 80), trainingWords = listOf(10), threads = 2,
    )
}
