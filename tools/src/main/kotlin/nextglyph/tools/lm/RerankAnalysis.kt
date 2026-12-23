package nextglyph.tools.lm

import nextglyph.engine.lm.*
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.Prediction
import nextglyph.engine.predict.PredictionConfig
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import nextglyph.engine.predict.SpaceCase
import nextglyph.tools.analysis.CorpusWords
import nextglyph.tools.analysis.KeyboardLayout
import nextglyph.tools.analysis.TypoModel
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Tokenizer
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random

/** Façon de classer les candidats : moteur seul, ou moteur reclassé par un modèle de contexte avec le poids [weight]. */
data class Ranker(val kind: Kind, val weight: Double, val minProb: Double? = null, val top: Int = Int.MAX_VALUE, val spaceTop: Int = Int.MAX_VALUE) {
    enum class Kind(val label: String) {
        ENGINE("moteur actuel"),
        NGRAM("reclassement n-gramme embarqué"),
        WIKI_NGRAM("reclassement n-gramme Wikipédia"),
        NEURAL("reclassement neuronal"),
    }
}

/** Compteurs d'un classement ; additifs. */
class RankerCounters {
    var words = 0L
    var characters = 0L
    var keystrokes = 0L
    var nextWordHits = 0L
    var typos = 0L
    var fixed = 0L
    var damaged = 0L
    var intact = 0L

    fun add(other: RankerCounters) {
        words += other.words
        characters += other.characters
        keystrokes += other.keystrokes
        nextWordHits += other.nextWordHits
        typos += other.typos
        fixed += other.fixed
        damaged += other.damaged
        intact += other.intact
    }

    /** Part des frappes économisées par rapport à la saisie complète suivie d'une espace. */
    val saved: Double get() = ratio(characters - keystrokes, characters)
    val topThree: Double get() = ratio(nextWordHits, words)

    /** Mots mal tapés rétablis par la validation. */
    val fixedRate: Double get() = ratio(fixed, typos)

    /** Mots bien tapés remplacés à tort, et mots mal tapés remplacés par un autre mot que le bon. */
    val damagedRate: Double get() = ratio(damaged, typos + intact)

    private fun ratio(part: Long, total: Long) = if (total == 0L) 0.0 else part.toDouble() / total
}

/** Mot du test : [text] en minuscules avec accents, [key] sa clé de lexique (`null` : non évalué). */
data class TestWord(val text: String, val key: String?)

/**
 * Compare, phrase par phrase, le classement du moteur à son reclassement par le modèle n-gramme
 * embarqué ou par le modèle neuronal : frappes économisées, mot suivant dans les trois premiers,
 * validation par espace avec des fautes. Les trois premiers candidats tiennent lieu de barre.
 */
class RerankAnalysis(
    private val lexicon: LexiconSet,
    private val ngram: NgramModel,
    private val neural: NeuralLm,
    private val frequentWords: List<String>,
    private val wikiNgram: NgramModel = ngram,
    private val typoRate: Double = 0.05,
    private val seed: Long = 20261201L,
    /** Langue évaluée : découpage, lexique et disposition (AZERTY en français, QWERTY ailleurs). */
    private val language: Language = Language.FR,
) {
    private val settings = PredictionSettings()
    private val tokenizer = Tokenizer(language)
    private val layout = if (language == Language.FR) LayoutKind.AZERTY else LayoutKind.QWERTY
    private val typoLayout = if (language == Language.FR) KeyboardLayout.AZERTY else KeyboardLayout.QWERTY

    /** Un prédicteur par fil : son cache n'est pas partageable. */
    private val predictors = ThreadLocal.withInitial {
        Predictor(mapOf(language.code to lexicon), KeyboardLayouts.of(layout), PredictionConfig(formsPerPrefix = CANDIDATES), cacheSize = CACHE)
            .also { it.useNgrams(mapOf(language.code to ngram)) }
    }

    /** Évalue [sentences] avec chacun des [rankers] ; les phrases sont indépendantes. */
    fun evaluate(sentences: List<List<TestWord>>, rankers: List<Ranker>): List<RankerCounters> {
        val perSentence = sentences.indices.toList().parallelStream()
            .map { sentence(sentences[it], rankers, Random(seed + it)) }
            .toList()
        return rankers.indices.map { r -> RankerCounters().also { total -> perSentence.forEach { total.add(it[r]) } } }
    }

    /**
     * Temps de reclassement par frappe, sur un seul fil, en rejouant les phrases : une mesure au début du mot (les
     * mots proposés avant la première lettre) puis une par lettre tapée, les calculs d'un préfixe servant aux suivants.
     * Les candidats du moteur sont calculés hors mesure.
     */
    fun benchmark(sentences: List<List<TestWord>>, ranker: Ranker): Pair<List<Long>, List<Long>> {
        val starts = ArrayList<Long>()
        val times = ArrayList<Long>()
        repeat(2) { pass ->
            for (words in sentences) {
                val scorer = SentenceScorer(neural)
                for ((i, word) in words.withIndex()) {
                    if (word.key != null) {
                        val context = Context(words, i, scorer)
                        val start = System.nanoTime()
                        context.pool.sortedByDescending { context.score(it, Ranker.Kind.NEURAL) }.take(BAR)
                        if (pass == 1) starts += System.nanoTime() - start
                        for (length in 1..word.key.length) {
                            val list = candidates(predict(word.key.take(length), context))
                            val begin = System.nanoTime()
                            rank(list, context, ranker)
                            if (pass == 1) times += System.nanoTime() - begin
                        }
                    }
                    scorer.append(word.text)
                }
            }
        }
        return starts to times
    }

    /** Trace de saisie pour [LmBenchmark] : les candidats du moteur, mot par mot ([top] à la lettre, 20 à l'espace). */
    fun trace(sentences: List<List<TestWord>>, top: Int): List<String> {
        val lines = ArrayList<String>()
        for (words in sentences) {
            lines += "S"
            val scorer = SentenceScorer(neural)
            for ((i, word) in words.withIndex()) {
                if (word.key != null) {
                    val context = Context(words, i, scorer)
                    lines += "W\t${word.text}\t${context.pool.joinToString("|")}"
                    for (length in 1..word.key.length) {
                        val list = candidates(predict(word.key.take(length), context)).map { it.first }
                        lines += (if (length == word.key.length) "E\t" + list.joinToString("|") else "L\t" + list.take(top).joinToString("|"))
                    }
                }
                lines += "A\t${word.text}"
                scorer.append(word.text)
            }
        }
        return lines
    }

    private fun sentence(words: List<TestWord>, rankers: List<Ranker>, random: Random): List<RankerCounters> {
        val counters = rankers.map { RankerCounters() }
        val scorer = SentenceScorer(neural)
        val typoModel = TypoModel(typoLayout, typoRate)
        for ((i, word) in words.withIndex()) {
            if (word.key != null) {
                val context = Context(words, i, scorer)
                typing(word, word.key, context, rankers, counters)
                correction(word, typoModel.apply(word.key, random), word.key, context, rankers, counters)
            }
            scorer.append(word.text)
        }
        return counters
    }

    /** Contexte d'un mot : les deux précédents pour le n-gramme, la phrase entière pour le modèle neuronal. */
    private inner class Context(words: List<TestWord>, index: Int, private val scorer: SentenceScorer) {
        val previous: String? = words.getOrNull(index - 1)?.text
        private val ngramContext = when (index) {
            0 -> emptyList()
            1 -> listOf(NgramModel.START, words[0].text)
            else -> listOf(words[index - 2].text, words[index - 1].text)
        }
        private val followers = followersOf(ngram)
        private val wikiFollowers by lazy { followersOf(wikiNgram) }
        private val neuralScores = HashMap<String, Double>()

        val pool: Set<String> get() = LinkedHashSet(followers.keys.take(NEXT_FROM_NGRAM) + frequentWords)

        private fun followersOf(model: NgramModel): Map<String, Double> =
            model.next(ngramContext, FOLLOWERS).associate { it.text.lowercase(Locale.ROOT) to it.probability }

        fun nextByNgram(kind: Ranker.Kind): List<String> =
            (if (kind == Ranker.Kind.WIKI_NGRAM) wikiFollowers else followers).keys.take(BAR)

        fun score(text: String, kind: Ranker.Kind): Double = when (kind) {
            Ranker.Kind.ENGINE -> 0.0
            Ranker.Kind.NGRAM -> ln(followers[text] ?: UNSEEN)
            Ranker.Kind.WIKI_NGRAM -> ln(wikiFollowers[text] ?: UNSEEN)
            Ranker.Kind.NEURAL -> neuralScores.getOrPut(text) {
                val parts = tokenizer.tokens(text)
                if (parts.isEmpty()) ln(UNSEEN) else scorer.logProb(*parts.toTypedArray())
            }
        }
    }

    /** Candidats (texte en minuscules, probabilité du moteur) reclassés : mêmes probabilités cumulées. */
    private fun rank(candidates: List<Pair<String, Double>>, context: Context, ranker: Ranker): List<Pair<String, Double>> {
        if (ranker.kind == Ranker.Kind.ENGINE || candidates.isEmpty()) return candidates
        // Seuls les meilleurs candidats du moteur sont reclassés ; les autres suivent dans l'ordre du moteur.
        val rest = candidates.drop(ranker.top)
        val candidates = candidates.take(ranker.top)
        val scores = candidates.map { (text, p) -> ln(maxOf(p, UNSEEN)) + ranker.weight * context.score(text, ranker.kind) }
        val max = scores.max()
        val exps = scores.map { exp(it - max) }
        val scale = candidates.sumOf { it.second } / exps.sum()
        return candidates.indices.map { candidates[it].first to exps[it] * scale }.sortedByDescending { it.second } + rest
    }

    private fun predict(typed: String, context: Context): Prediction {
        val predictor = predictors.get()
        return predictor.decide(typed, typed, predictor.initialLanguageState(language.code), settings, context = context.previous)
    }

    private fun candidates(prediction: Prediction) = prediction.candidates.map { it.text.lowercase(Locale.ROOT) to it.probability }

    private fun typing(word: TestWord, key: String, context: Context, rankers: List<Ranker>, counters: List<RankerCounters>) {
        val cost = IntArray(rankers.size) { -1 }
        for ((r, ranker) in rankers.withIndex()) {
            val proposals = when (ranker.kind) {
                Ranker.Kind.NEURAL -> context.pool.sortedByDescending { context.score(it, Ranker.Kind.NEURAL) }.take(BAR)
                else -> context.nextByNgram(ranker.kind)
            }
            counters[r].words++
            if (word.text in proposals) {
                counters[r].nextWordHits++
                cost[r] = 1
            }
        }
        for (length in 1..key.length) {
            if (cost.none { it < 0 }) break
            val list = candidates(predict(key.take(length), context))
            for ((r, ranker) in rankers.withIndex()) {
                if (cost[r] < 0 && rank(list, context, ranker).take(BAR).any { it.first == word.text }) cost[r] = length + 1
            }
        }
        for (r in rankers.indices) {
            counters[r].characters += key.length + 1L
            counters[r].keystrokes += (if (cost[r] < 0) key.length + 1 else cost[r]).toLong()
        }
    }

    private fun correction(word: TestWord, typed: String, key: String, context: Context, rankers: List<Ranker>, counters: List<RankerCounters>) {
        val prediction = predict(typed, context)
        val case = prediction.case
        val list = candidates(prediction)
        for ((r, ranker) in rankers.withIndex()) {
            var inserted = prediction.inserted.lowercase(Locale.ROOT)
            // Un mot du dictionnaire n'est pas reclassé : seule la validation d'un texte inconnu change.
            if (ranker.kind != Ranker.Kind.ENGINE && case != SpaceCase.WORD) {
                val ranked = rank(list, context, ranker.copy(top = ranker.spaceTop))
                val first = ranked.getOrNull(0)
                val second = ranked.getOrNull(1)?.second ?: 0.0
                val dominant = first != null && first.second >= (ranker.minProb ?: settings.prudence.minProb) && first.second >= settings.prudence.minRatio * second
                inserted = if (dominant) first.first else typed
            }
            val counter = counters[r]
            if (typed == key) {
                counter.intact++
                // Restituer un accent attendu est un succès ; tout autre changement est un dégât.
                if (inserted != word.text && inserted != typed) counter.damaged++
            } else {
                counter.typos++
                if (inserted == word.text) counter.fixed++ else if (inserted != typed) counter.damaged++
            }
        }
    }

    companion object {
        private const val CANDIDATES = 20
        private const val CACHE = 100_000
        private const val BAR = 3
        private const val FOLLOWERS = 2000
        private const val NEXT_FROM_NGRAM = 30
        private const val UNSEEN = 1e-7

        /** Mot de test à partir d'un mot en minuscules. */
        fun word(text: String): TestWord = TestWord(text, if (text == BpeEncoder.NUMBER_TOKEN) null else CorpusWords.keyOf(text))
    }
}
