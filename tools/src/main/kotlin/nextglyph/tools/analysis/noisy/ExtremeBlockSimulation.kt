package nextglyph.tools.analysis.noisy

import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.TypedTap
import nextglyph.tools.analysis.GaussianTapModel
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.random.Random

/**
 * Variante du mode extrême mesurée par [ExtremeBlockSimulation] : ensemble actif de la spec (§5.15, `1 − ε` de la masse)
 * calculé sur `P(c) + κ · Σ_{p' proche du préfixe tapé} poids(p') · P(c | p')`, où `p'` parcourt les préfixes du lexique
 * obtenus en remplaçant **une** lettre tapée par une autre dont la vraisemblance de frappe est plausible. `κ = 0` est le
 * mode extrême de la spec.
 */
data class ExtremeVariant(val label: String, val kappa: Double) {
    init {
        require(kappa >= 0.0 && kappa.isFinite()) { "κ doit être positif ou nul ($kappa)." }
    }
}

/** Compteurs d'une variante : mots, mots bloqués (la lettre voulue est inactive), mots finis faux, taille de l'ensemble actif. */
class ExtremeBlockCounters {
    var words = 0L; private set
    var blocked = 0L; private set
    var wrongText = 0L; private set
    var letters = 0L; private set
    var wrongLetters = 0L; private set
    var activeSum = 0L; private set
    var activeSteps = 0L; private set
    var blockedAfterError = 0L; private set
    var wordsWithError = 0L; private set

    fun word(blocked: Boolean, wrongText: Boolean, hadError: Boolean) {
        words++
        if (blocked) this.blocked++
        if (wrongText) this.wrongText++
        if (hadError) wordsWithError++
        if (hadError && blocked) blockedAfterError++
    }

    fun letter(wrong: Boolean) {
        letters++
        if (wrong) wrongLetters++
    }

    fun active(size: Int) {
        activeSum += size
        activeSteps++
    }

    val meanActive: Double get() = if (activeSteps == 0L) 0.0 else activeSum.toDouble() / activeSteps
}

/**
 * Mesure NC1-C : un utilisateur qui tape des mots du lexique sur la disposition classique en mode extrême (lettres
 * fixes, lettres impossibles inactives, zones de frappe redistribuées aux lettres actives) fait des fautes de proximité ;
 * quand le préfixe tapé est faux mais connu, la lettre suivante voulue est souvent inactive : le mot est **bloqué**.
 * Élargir l'ensemble actif aux continuations des préfixes voisins (corrections plausibles d'une faute de frappe)
 * diminue ces blocages, au prix d'un ensemble plus grand donc de zones plus petites.
 *
 * Simplifications assumées : décodage des frappes sans modèle spatial appris, zones calculées sans la géométrie en pixels
 * (vraisemblance gaussienne en unités de touche, noyau central de 50 % comme `ExtremeDecoder`), l'utilisateur ne corrige
 * jamais (il est bloqué ou il continue), les mots à apostrophe ou trait d'union sont ignorés.
 */
class ExtremeBlockSimulation(
    private val lexicons: LexiconSet,
    layout: KeyboardLayout,
    private val sigma: Double,
    private val epsilon: Double = 0.002,
    private val decoderSigma: Double = 0.35,
    private val lambda: Double = 0.6,
    private val minPrior: Double = 0.05,
    private val minEditWeight: Double = 0.02,
) {
    private val noise = GaussianTapModel(layout, sigma)
    private val likelihood = TapLikelihood(layout, decoderSigma)

    init {
        require(epsilon >= 0.0 && epsilon < 1.0) { "ε doit être dans [0 ; 1[ ($epsilon)." }
    }

    /** Joue [word] (lettres `a`–`z`, au lexique) avec [variant] ; [seed] fixe les tirages des frappes. */
    fun play(word: String, variant: ExtremeVariant, seed: Long, counters: ExtremeBlockCounters) {
        require(word.isNotEmpty() && word.all { it in 'a'..'z' }) { "Le mot doit être fait de lettres a–z ($word)." }
        val random = Random(seed)
        val taps = ArrayList<TypedTap>()
        val typed = StringBuilder()
        var blocked = false
        var hadError = false
        for (i in word.indices) {
            val probabilities = probabilities(typed.toString(), taps, variant.kappa)
            val active = activeSet(probabilities, i == 0)
            if (i > 0) counters.active(active.count { it })
            val intended = word[i]
            val tap = noise.tap(intended, random) ?: return
            if (!active[intended - 'a']) {
                blocked = true
                break
            }
            val decoded = decode(tap, active, probabilities)
            counters.letter(decoded != intended)
            if (decoded != intended) hadError = true
            typed.append(decoded)
            taps += tap
        }
        counters.word(blocked, !blocked && typed.toString() != word, hadError)
    }

    /** Masse de chaque lettre `a`–`z` après [typed] (lexique seul, plus [kappa] fois celle des préfixes voisins pondérés). */
    internal fun probabilities(typed: String, taps: List<TypedTap>, kappa: Double): DoubleArray {
        val result = DoubleArray(LETTERS)
        val base = lexicons.distribution(typed)
        if (!base.isUnknownPrefix) for (c in 'a'..'z') result[c - 'a'] = base.probability(c) * base.totalMass
        if (kappa == 0.0 || typed.isEmpty()) return result
        for (j in typed.indices) {
            val tap = taps[j]
            val observed = likelihood.logLikelihood(tap, typed[j], typed[j])
            for (c in 'a'..'z') {
                if (c == typed[j]) continue
                val weight = exp(likelihood.logLikelihood(tap, typed[j], c) - observed)
                if (weight < minEditWeight) continue
                val neighbour = typed.substring(0, j) + c + typed.substring(j + 1)
                val d = lexicons.distribution(neighbour)
                if (d.isUnknownPrefix) continue
                for (next in 'a'..'z') result[next - 'a'] += kappa * minOf(1.0, weight) * d.probability(next) * d.totalMass
            }
        }
        return result
    }

    /** Plus petit ensemble de lettres de masse cumulée au moins `1 − ε` ; toutes les lettres au premier rang ou sans masse. */
    internal fun activeSet(probabilities: DoubleArray, first: Boolean): BooleanArray {
        val total = probabilities.sum()
        if (first || total <= 0.0) return BooleanArray(LETTERS) { true }
        val order = probabilities.indices.filter { probabilities[it] > 0.0 }.sortedByDescending { probabilities[it] }
        val active = BooleanArray(LETTERS)
        var cumulative = 0.0
        for (index in order) {
            if (cumulative >= (1.0 - epsilon) * total) break
            active[index] = true
            cumulative += probabilities[index]
        }
        return active
    }

    /** Noyau de la case touchée si elle est active, sinon la lettre active qui maximise `ln N + λ ln max(r, minPrior)`. */
    internal fun decode(tap: TypedTap, active: BooleanArray, probabilities: DoubleArray): Char {
        if (tap.letter in 'a'..'z' && active[tap.letter - 'a'] && abs(tap.dx) <= CORE && abs(tap.dy) <= CORE) return tap.letter
        val peak = probabilities.max()
        var best = '?'
        var bestScore = Double.NEGATIVE_INFINITY
        for (c in 'a'..'z') {
            if (!active[c - 'a']) continue
            val relative = if (peak > 0.0) probabilities[c - 'a'] / peak else 1.0
            val score = likelihood.logLikelihood(tap, tap.letter, c) + lambda * ln(max(relative, minPrior))
            if (score > bestScore) {
                bestScore = score
                best = c
            }
        }
        return best
    }

    private companion object {
        const val LETTERS = 26
        const val CORE = 0.25
    }
}
