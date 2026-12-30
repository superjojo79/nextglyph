package nextglyph.engine.predict.noisy

import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.lexicon.LexiconAlphabet
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramFormatException
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.TypedTap
import nextglyph.engine.text.TextNormalizer
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Un mot envisagé par le décodeur : clé normalisée, vraisemblance des frappes seule ([logLikelihood]), a priori
 * `ln P(mot)` ([logPrior]) et probabilité a posteriori [posterior], l'hypothèse « le texte tapé est voulu tel quel »
 * comprise.
 */
class NoisyWord(val word: String, val logLikelihood: Double, val logPrior: Double, val posterior: Double)

/**
 * Avis du décodeur à canal bruité : ses [ranked] meilleurs mots, du plus au moins probable (jamais vide). Le premier,
 * [word] avec sa probabilité [posterior], est le choix du décodeur. L'hypothèse « voulu tel quel » a pour vraisemblance
 * [typedLikelihood] et pour a priori [typedPrior] (logs) ; [logDropped] est la masse (log) des mots écartés de [ranked].
 */
class NoisyVerdict(
    val ranked: List<NoisyWord>,
    private val typedLikelihood: Double,
    private val typedPrior: Double,
    private val logDropped: Double = Double.NEGATIVE_INFINITY,
) {
    val word: String get() = ranked.first().word
    val posterior: Double get() = ranked.first().posterior

    /**
     * L'avis repris avec le juge neuronal (issue #105, rapport LM4) : l'a priori de chaque mot de [probabilities]
     * (`P(mot | phrase)`) est mêlé à celui du décodeur, `(1 − weight) · P(mot) + weight · P(mot | phrase)`. Les autres
     * mots gardent le leur : contrairement au reclassement, la confiance dans un mot peut monter ou descendre.
     *
     * [typedProbability] (`P(texte tapé | phrase)`) ne peut que renforcer « voulu tel quel » : son a priori devient
     * `(1 − weight) · p + weight · max(p, P(tapé | phrase))`. Sans cela, un mot absent du lexique que la phrase attend
     * (`favourite`, graphie britannique) céderait à son voisin du lexique (`favorite`).
     *
     * @throws IllegalArgumentException si [weight] n'est pas dans [0 ; 1].
     */
    fun withContext(probabilities: Map<String, Double>, weight: Double, typedProbability: Double = 0.0): NoisyVerdict {
        require(weight in 0.0..1.0) { "Le poids du juge doit être dans [0, 1] ($weight)." }
        val scores = ranked.map {
            val p = probabilities[it.word]
            it.logLikelihood + if (p == null) it.logPrior else ln((1.0 - weight) * exp(it.logPrior) + weight * p)
        }
        val prior = exp(typedPrior)
        val judgedPrior = if (typedProbability <= prior) typedPrior else ln((1.0 - weight) * prior + weight * typedProbability)
        val typed = typedLikelihood + judgedPrior
        val top = maxOf(scores.max(), typed, logDropped)
        // Tout nul (poids 1 et mots de probabilité nulle, sans autre masse) : l'avis du décodeur reste.
        if (top == Double.NEGATIVE_INFINITY) return this
        val sum = scores.sumOf { exp(it - top) } + exp(typed - top) + exp(logDropped - top)
        val judged = ranked.indices.map { NoisyWord(ranked[it].word, ranked[it].logLikelihood, scores[it] - ranked[it].logLikelihood, exp(scores[it] - top) / sum) }
        return NoisyVerdict(judged.sortedByDescending { it.posterior }, typedLikelihood, judgedPrior, logDropped)
    }
}

/**
 * Correction automatique sûre (issue #104, §10.4) : pour un texte tapé qui n'est pas un mot, le décodeur de chaque
 * langue active ([EditDecoder]) propose des mots ; leur a priori mélange les langues par leur poids et, quand le mot
 * précédent est connu, le bigramme (`λ · P(mot | précédent) + (1 − λ) · P(mot)`). L'hypothèse « mot hors lexique voulu »
 * concourt avec eux au score `ln oovPrior − (n + 1) · nats + vraisemblance des frappes telles quelles`, `nats` étant
 * l'information moyenne par lettre des mots fréquents (échelle de NC1). Le prédicteur ne corrige que si la probabilité
 * a posteriori du meilleur mot atteint le seuil de la prudence.
 *
 * Pas thread-safe : une instance par prédicteur.
 */
class NoisyCorrector(private val sets: List<LexiconSet>, layout: KeyboardLayout, private val config: NoisyConfig) {

    private val tapModel = NoisyTapModel(layout, config.sigma)

    // Modèle des cases de la dernière disposition du mode extrême vue (§5.15) : construit au premier mot qui y est jugé.
    private var surfaceModel: Pair<KeyboardLayout, NoisyTapModel>? = null
    private val decoders = arrayOfNulls<EditDecoder>(sets.size)
    private val nats = DoubleArray(sets.size) { Double.NaN }

    /** Modèles de bigrammes par langue, dans l'ordre de [sets] (`null` : unigrammes). */
    var models: List<NgramModel?> = emptyList()
        set(value) {
            field = value.toMutableList()
            followersOf.clear()
            last = null
        }

    /** Suivants du mot précédent par langue : une seule entrée par langue (le mot précédent change à chaque mot). */
    private val followersOf = HashMap<Int, Pair<String, Map<String, Double>>>()

    private class Last(
        val key: String,
        val taps: List<TypedTap?>,
        val spatial: TapSpatialModel,
        val surface: KeyboardLayout?,
        val context: String?,
        val weights: List<Double>,
        val verdict: NoisyVerdict?,
    )

    private var last: Last? = null

    /**
     * Mesure l'échelle des mots hors lexique de chaque langue (une centaine de millisecondes par lexique) : à appeler
     * hors du fil de frappe. [from] : correcteur des mêmes lexiques principaux déjà préparé, dont l'échelle est reprise
     * (les mots appris et les noms ne la changent presque pas).
     */
    fun prepare(from: NoisyCorrector? = null) {
        if (!config.enabled) return
        for (i in sets.indices) if (from != null && from.sets.size == sets.size && !from.nats[i].isNaN()) nats[i] = from.nats[i] else natsPerLetter(i)
    }

    /** Oublie tout ce qui dérive du texte tapé : dernier avis, mot précédent et distributions lues. */
    fun forget() {
        last = null
        followersOf.clear()
        for (decoder in decoders) decoder?.forget()
    }

    /** Aucun texte tapé n'est retenu (pour les tests). */
    internal val isForgotten: Boolean get() = last == null && followersOf.isEmpty() && decoders.all { it == null || it.cacheSize == 0 }

    /**
     * Avis sur le texte tapé [key] (clé normalisée), ou `null` si le décodeur ne se prononce pas : texte trop court ou
     * trop long, aucun mot à portée, budget de travail dépassé.
     *
     * @param taps une entrée par caractère de [key] (`null` : position inconnue).
     * @param context mot précédent (forme écrite), `null` si inconnu.
     * @param weights poids des langues, dans l'ordre de [sets].
     * @param surface disposition du mode extrême sur laquelle les frappes ont été faites : leur vraisemblance part de ses
     *   cases, avec son modèle spatial [spatial] ; `null` : disposition du prédicteur.
     */
    fun judge(
        key: String,
        taps: List<TypedTap?>,
        spatial: TapSpatialModel,
        context: String?,
        weights: DoubleArray,
        surface: KeyboardLayout? = null,
    ): NoisyVerdict? {
        if (!config.enabled || key.length < config.minLength || key.length > config.maxLength || taps.size != key.length) return null
        val w = weights.toList()
        last?.let {
            if (it.key == key && it.taps == taps && it.spatial === spatial && it.surface === surface && it.context == context && it.weights == w) {
                return it.verdict
            }
        }
        val verdict = compute(key, taps, spatial, context, weights, modelOf(surface))
        last = Last(key, ArrayList(taps), spatial, surface, context, w, verdict)
        return verdict
    }

    private fun modelOf(surface: KeyboardLayout?): NoisyTapModel {
        if (surface == null) return tapModel
        surfaceModel?.let { if (it.first === surface) return it.second }
        return NoisyTapModel(surface, config.sigma).also { surfaceModel = surface to it }
    }

    private fun compute(
        key: String,
        taps: List<TypedTap?>,
        spatial: TapSpatialModel,
        context: String?,
        weights: DoubleArray,
        model: NoisyTapModel,
    ): NoisyVerdict? {
        val total = weights.sum()
        if (total <= 0.0) return null
        val contextKey = context?.let(::keyOf)
        val likelihood = HashMap<String, Double>()
        val prior = HashMap<String, Double>()
        var scale = 0.0
        for (i in sets.indices) {
            val share = weights[i] / total
            if (share <= 0.0) continue
            val hypotheses = decoder(i).decode(key, taps, spatial, config.maxErrors, model) ?: return null
            scale += share * natsPerLetter(i)
            val followers = contextKey?.let { followers(i, it) }?.takeIf { it.isNotEmpty() }
            for (h in hypotheses) {
                likelihood[h.word] = max(likelihood[h.word] ?: Double.NEGATIVE_INFINITY, h.logLikelihood)
                val unigram = exp(h.logPrior)
                val p = if (followers == null) unigram else config.contextWeight * (followers[h.word] ?: 0.0) + (1.0 - config.contextWeight) * unigram
                prior.merge(h.word, share * p, Double::plus)
            }
        }
        val words = ArrayList<String>(likelihood.size)
        val scores = ArrayList<Double>(likelihood.size + 1)
        for ((word, ll) in likelihood) {
            val p = prior.getValue(word)
            if (p <= 0.0) continue
            words += word
            scores += ll + ln(p)
        }
        if (words.isEmpty()) return null
        val order = words.indices.sortedWith(compareByDescending<Int> { scores[it] }.thenBy { words[it] })
        val asTyped = key.indices.sumOf { model.logLikelihood(taps[it], key[it], key[it], spatial) }
        val typedPrior = ln(config.oovPrior) - (key.length + 1) * scale
        scores += typedPrior + asTyped
        val top = scores.max()
        val sum = scores.sumOf { exp(it - top) }
        val kept = order.take(JUDGED)
        val dropped = order.drop(JUDGED).sumOf { exp(scores[it] - top) }
        val ranked = kept.map { NoisyWord(words[it], likelihood.getValue(words[it]), scores[it] - likelihood.getValue(words[it]), exp(scores[it] - top) / sum) }
        return NoisyVerdict(ranked, asTyped, typedPrior, top + ln(dropped))
    }

    private fun decoder(i: Int): EditDecoder = decoders[i] ?: EditDecoder(sets[i], tapModel, config).also { decoders[i] = it }

    /** Information moyenne par lettre (fin de mot comprise) des [NoisyConfig.calibrationWords] mots les plus fréquents. */
    internal fun natsPerLetter(i: Int): Double {
        if (!nats[i].isNaN()) return nats[i]
        val set = sets[i]
        val words = set.completions("", config.calibrationWords).map { it.key }.distinct()
        var sum = 0.0
        var count = 0
        for (word in words) {
            var logP = 0.0
            for (j in word.indices) logP += ln(set.distribution(word.substring(0, j)).probability(word[j]))
            logP += ln(set.distribution(word).endProbability)
            if (logP.isFinite()) {
                sum += -logP / (word.length + 1)
                count++
            }
        }
        nats[i] = if (count == 0) UNIFORM_NATS else sum / count
        return nats[i]
    }

    private fun followers(i: Int, previous: String): Map<String, Double>? {
        val model = models.getOrNull(i) ?: return null
        followersOf[i]?.let { if (it.first == previous) return it.second }
        val map = HashMap<String, Double>()
        val following = try {
            model.next(listOf(previous), config.followers)
        } catch (_: NgramFormatException) {
            // Fichier corrompu à l'endroit lu : les unigrammes suffisent, jamais d'exception sur le fil de frappe.
            return null
        }
        for (next in following) {
            val key = keyOf(next.text) ?: continue
            map.merge(key, next.probability, Double::plus)
        }
        followersOf[i] = previous to map
        return map
    }

    private fun keyOf(word: String): String? = try {
        TextNormalizer.normalize(word).takeIf(LexiconAlphabet::isValidKey)
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        /** Mots au plus soumis au juge neuronal (issue #105) : les vingt candidats mesurés par le rapport LM1. */
        const val JUDGED = 20

        /** Échelle de repli : 26 lettres équiprobables. */
        private val UNIFORM_NATS = ln(26.0)
    }
}
