package nextglyph.tools.analysis.extreme

import kotlin.math.ln

/** Indice de difficulté de Fitts, formulation de Shannon : `log2(D / W + 1)`. */
object Fitts {
    private val LN2 = ln(2.0)

    /**
     * @param distance distance D entre le point de départ et la cible, dans la même unité que [width].
     * @param width largeur effective W de la cible.
     * @throws IllegalArgumentException si D est négative, ou W n'est pas strictement positive.
     */
    fun indexOfDifficulty(distance: Double, width: Double): Double {
        require(distance >= 0.0 && distance.isFinite()) { "La distance doit être positive ou nulle : $distance." }
        require(width > 0.0 && width.isFinite()) { "La largeur doit être strictement positive : $width." }
        return ln(distance / width + 1.0) / LN2
    }

    /** Terme de recherche visuelle de Hick-Hyman, `H = log2(n + 1)`, pour [choices] lettres parmi lesquelles chercher. */
    fun hick(choices: Int): Double {
        require(choices >= 0) { "Le nombre de choix doit être positif ou nul : $choices." }
        return ln(choices + 1.0) / LN2
    }
}

/**
 * Coefficients du modèle de vitesse `t = a + b · ID + c · H` (secondes par frappe). **Valeurs provisoires** : ordres
 * de grandeur de la littérature sur la frappe au pouce, cités de mémoire et non vérifiés ; à recaler sur les
 * sessions du prototype (X2).
 *
 * @property a temps fixe par frappe (s) : réaction, relâchement.
 * @property b pente de Fitts (s par bit) ; 0,10 s/bit donne environ 0,33 s par frappe pour ID ≈ 2 (≈ 36 mots/min).
 * @property novice pente de Hick (s par bit) d'un utilisateur qui cherche visuellement la lettre : 0,06 s/bit,
 *   soit 0,3 s de plus pour 26 lettres.
 * @property trained pente de Hick d'un utilisateur entraîné (la position est mémorisée) : 0.
 * @property escapePenalty coût fixe (s) d'une lettre bloquée, en plus de l'appui sur `✦` : remarquer la lettre
 *   manquante, chercher la touche, rompre le rythme.
 */
data class SpeedCoefficients(
    val a: Double = 0.12,
    val b: Double = 0.10,
    val novice: Double = 0.06,
    val trained: Double = 0.0,
    val escapePenalty: Double = 0.5,
) {
    init {
        require(listOf(a, b, novice, trained, escapePenalty).all { it >= 0.0 && it.isFinite() }) {
            "Les coefficients du modèle de vitesse doivent être positifs ou nuls : $this."
        }
    }
}

/**
 * Cumuls d'une disposition sur un ensemble de mots tapés. Le temps est linéaire en `a`, `b`, `c` : on cumule donc
 * les frappes, `Σ ID` et `Σ H`, et on calcule les secondes une fois les coefficients choisis.
 */
class TimeTotals {
    var words = 0L; private set
    var taps = 0L; private set
    var idSum = 0.0; private set
    var hickSum = 0.0; private set
    var escapes = 0L; private set

    /** Une frappe de difficulté [id] avec un terme de recherche [hick]. */
    fun tap(id: Double, hick: Double) {
        taps++
        idSum += id
        hickSum += hick
    }

    /** Une lettre bloquée : un appui sur `✦` (compté en plus par [tap]) et sa pénalité. */
    fun escape() {
        escapes++
    }

    /** Un mot terminé (l'espace est comptée par [tap]). */
    fun endWord() {
        words++
    }

    /** Temps total en secondes, avec la pente de Hick [hickSlope]. */
    fun seconds(coefficients: SpeedCoefficients, hickSlope: Double): Double =
        coefficients.a * taps + coefficients.b * idSum + hickSlope * hickSum + coefficients.escapePenalty * escapes

    /** Mots par minute, ou 0 sans temps. */
    fun wordsPerMinute(coefficients: SpeedCoefficients, hickSlope: Double): Double {
        val seconds = seconds(coefficients, hickSlope)
        return if (seconds > 0.0) 60.0 * words / seconds else 0.0
    }

    /** Frappes moyennes par mot (espace comprise). */
    val tapsPerWord: Double get() = if (words == 0L) 0.0 else taps.toDouble() / words
}

/**
 * Gain de vitesse de [candidate] sur [reference], en part du temps économisé : `1 − T_candidate / T_reference`
 * (positif : [candidate] est plus rapide). 0 si la référence n'a aucun temps.
 */
fun speedGain(candidate: TimeTotals, candidateHick: Double, reference: TimeTotals, referenceHick: Double, c: SpeedCoefficients): Double {
    val base = reference.seconds(c, referenceHick) / reference.words.coerceAtLeast(1)
    val other = candidate.seconds(c, candidateHick) / candidate.words.coerceAtLeast(1)
    return if (base > 0.0) 1.0 - other / base else 0.0
}
