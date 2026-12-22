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
 * Avis du décodeur à canal bruité : le mot du lexique le plus probable ([word], clé normalisée) et sa probabilité a
 * posteriori [posterior], l'hypothèse « le texte tapé est voulu tel quel » comprise.
 */
class NoisyVerdict(val word: String, val posterior: Double)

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

    private class Last(val key: String, val taps: List<TypedTap?>, val spatial: TapSpatialModel, val context: String?, val weights: List<Double>, val verdict: NoisyVerdict?)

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
     */
    fun judge(key: String, taps: List<TypedTap?>, spatial: TapSpatialModel, context: String?, weights: DoubleArray): NoisyVerdict? {
        if (!config.enabled || key.length < config.minLength || key.length > config.maxLength || taps.size != key.length) return null
        val w = weights.toList()
        last?.let { if (it.key == key && it.taps == taps && it.spatial === spatial && it.context == context && it.weights == w) return it.verdict }
        val verdict = compute(key, taps, spatial, context, weights)
        last = Last(key, ArrayList(taps), spatial, context, w, verdict)
        return verdict
    }

    private fun compute(key: String, taps: List<TypedTap?>, spatial: TapSpatialModel, context: String?, weights: DoubleArray): NoisyVerdict? {
        val total = weights.sum()
        if (total <= 0.0) return null
        val contextKey = context?.let(::keyOf)
        val likelihood = HashMap<String, Double>()
        val prior = HashMap<String, Double>()
        var scale = 0.0
        for (i in sets.indices) {
            val share = weights[i] / total
            if (share <= 0.0) continue
            val hypotheses = decoder(i).decode(key, taps, spatial, config.maxErrors) ?: return null
            scale += share * natsPerLetter(i)
            val followers = contextKey?.let { followers(i, it) }?.takeIf { it.isNotEmpty() }
            for (h in hypotheses) {
                likelihood[h.word] = max(likelihood[h.word] ?: Double.NEGATIVE_INFINITY, h.logLikelihood)
                val unigram = exp(h.logPrior)
                val p = if (followers == null) unigram else config.contextWeight * (followers[h.word] ?: 0.0) + (1.0 - config.contextWeight) * unigram
                prior.merge(h.word, share * p, Double::plus)
            }
        }
        if (likelihood.isEmpty()) return null
        var best: String? = null
        var bestScore = Double.NEGATIVE_INFINITY
        val scores = ArrayList<Double>(likelihood.size + 1)
        for ((word, ll) in likelihood) {
            val p = prior.getValue(word)
            if (p <= 0.0) continue
            val score = ll + ln(p)
            scores += score
            if (score > bestScore || (score == bestScore && best != null && word < best)) {
                bestScore = score
                best = word
            }
        }
        if (best == null) return null
        val asTyped = key.indices.sumOf { tapModel.logLikelihood(taps[it], key[it], key[it], spatial) }
        scores += ln(config.oovPrior) - (key.length + 1) * scale + asTyped
        val top = scores.max()
        val sum = scores.sumOf { exp(it - top) }
        return NoisyVerdict(best, exp(bestScore - top) / sum)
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

    private companion object {
        /** Échelle de repli : 26 lettres équiprobables. */
        val UNIFORM_NATS = ln(26.0)
    }
}
