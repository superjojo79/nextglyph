package nextglyph.tools.training

import java.text.Normalizer
import java.util.Locale

/**
 * Lettres `a`-`z` d'une phrase, telles qu'elles seraient tapées : diacritiques retirés, casse
 * ignorée, ligatures développées (`œ` → `oe`, `æ` → `ae`), comme les clés de `TextNormalizer`.
 *
 * Une « suite » est un bloc maximal de lettres `a`-`z` consécutives : les paires de lettres voisines
 * ne se comptent qu'au sein d'une suite (l'apostrophe de `l'école` sépare les lettres `l` et `e`,
 * qui ne sont donc pas tapées l'une après l'autre).
 */
object SentenceLetters {

    /** Suites de lettres `a`-`z` de [text], dans l'ordre. */
    fun runs(text: String): List<String> {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val cleaned = StringBuilder()
        for (ch in decomposed) {
            when {
                Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> {}
                ch == 'œ' -> cleaned.append("oe")
                ch == 'æ' -> cleaned.append("ae")
                else -> cleaned.append(ch.lowercase(Locale.ROOT))
            }
        }
        val runs = ArrayList<String>()
        val current = StringBuilder()
        for (ch in cleaned) {
            if (ch in 'a'..'z') {
                current.append(ch)
            } else if (current.isNotEmpty()) {
                runs += current.toString()
                current.clear()
            }
        }
        if (current.isNotEmpty()) runs += current.toString()
        return runs
    }

    /** Masque des lettres présentes : bit `i` = lettre `'a' + i`. */
    fun letters(text: String): Int {
        var mask = 0
        for (run in runs(text)) {
            for (ch in run) mask = mask or (1 shl (ch - 'a'))
        }
        return mask
    }
}

/**
 * Index des paires d'une grille : chaque paire non ordonnée reçoit un bit d'un masque de mots
 * 64 bits (les grilles réelles en comptent moins de 64, mais la taille n'est pas bornée ici).
 */
class PairIndex(pairs: List<Pair<Char, Char>>) {

    /** Paires normalisées : lettres en ordre alphabétique, triées, sans doublon. */
    val pairs: List<Pair<Char, Char>> = pairs
        .map { Pair(minOf(it.first, it.second), maxOf(it.first, it.second)) }
        .sortedWith(compareBy({ it.first }, { it.second }))
        .distinct()

    private val bitOf = HashMap<Pair<Char, Char>, Int>()

    init {
        for ((index, pair) in this.pairs.withIndex()) bitOf[pair] = index
    }

    val size: Int get() = pairs.size

    /** Nombre de mots 64 bits nécessaires à un masque de cette grille. */
    val words: Int get() = (pairs.size + 63) / 64

    /** Masque vide (tous les bits à zéro). */
    fun emptyMask(): LongArray = LongArray(words)

    /** Masque des paires de la phrase, d'après ses suites de lettres. */
    fun mask(runs: List<String>): LongArray {
        val mask = LongArray(words)
        for (run in runs) {
            for (i in 0 until run.length - 1) {
                val pair = Pair(minOf(run[i], run[i + 1]), maxOf(run[i], run[i + 1]))
                val bit = bitOf[pair] ?: continue
                mask[bit / 64] = mask[bit / 64] or (1L shl (bit % 64))
            }
        }
        return mask
    }

    companion object {
        fun of(grid: NamedGrid): PairIndex = PairIndex(grid.pairs)
    }
}

/** Opérations sur les masques de paires. */
object PairMasks {

    /** Nombre de bits à 1. */
    fun countBits(mask: LongArray): Int {
        var count = 0
        for (word in mask) count += java.lang.Long.bitCount(word)
        return count
    }

    /** Ajoute les bits de [source] à [target] (en place). */
    fun orInto(target: LongArray, source: LongArray) {
        for (i in target.indices) target[i] = target[i] or source[i]
    }

    /** Nombre de bits de [candidate] absents de [covered]. */
    fun countNewBits(candidate: LongArray, covered: LongArray): Int {
        var count = 0
        for (i in candidate.indices) count += java.lang.Long.bitCount(candidate[i] and covered[i].inv())
        return count
    }
}
