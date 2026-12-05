package nextglyph.tools.analysis.extreme

/**
 * Histogramme à largeur de classe fixe : la moyenne est exacte, les quantiles sont lus à la borne basse de la classe.
 * Une valeur au-delà de la dernière classe y est regroupée.
 */
class Histogram(private val binWidth: Double, bins: Int) {
    init {
        require(binWidth > 0.0 && binWidth.isFinite()) { "La largeur de classe doit être strictement positive : $binWidth." }
        require(bins >= 1) { "Il faut au moins une classe : $bins." }
    }

    private val counts = LongArray(bins)

    var count = 0L; private set
    private var sum = 0.0

    fun add(value: Double) {
        require(value >= 0.0 && value.isFinite()) { "La valeur doit être positive ou nulle : $value." }
        counts[minOf((value / binWidth).toInt(), counts.size - 1)]++
        count++
        sum += value
    }

    /** Moyenne exacte, 0 si vide. */
    val mean: Double get() = if (count == 0L) 0.0 else sum / count

    /**
     * Quantile [q] (dans `[0 ; 1]`) : borne basse de la première classe où l'effectif cumulé atteint `q · n`.
     * 0 si vide.
     */
    fun quantile(q: Double): Double {
        require(q in 0.0..1.0) { "Le quantile doit être dans [0 ; 1] : $q." }
        if (count == 0L) return 0.0
        val target = q * count
        var cumulative = 0L
        for (i in counts.indices) {
            cumulative += counts[i]
            if (cumulative > 0 && cumulative >= target) return i * binWidth
        }
        return (counts.size - 1) * binWidth
    }
}

/** Moyenne courante. */
class Mean {
    var count = 0L; private set
    private var sum = 0.0

    fun add(value: Double) {
        count++
        sum += value
    }

    val value: Double get() = if (count == 0L) 0.0 else sum / count
}

/** Part de [part] dans [whole] ; 0 si [whole] est nul. */
fun share(part: Long, whole: Long): Double = if (whole == 0L) 0.0 else part.toDouble() / whole

/** Nature d'un mot bloqué ou hors dictionnaire (cadrage §5.2). */
enum class WordKind(val label: String) {
    /** Initiale majuscule en milieu de phrase : nom propre, probablement. */
    CAPITALIZED("initiale majuscule en milieu de phrase"),

    /** Contient un chiffre ou un symbole. */
    DIGIT_OR_SYMBOL("contient chiffre ou symbole"),

    /** Tout le reste : mot étranger, abréviation, faute, forme rare. */
    OTHER("autres"),
}

/** Classement des mots du corpus pour la ventilation des mots bloqués et hors dictionnaire. */
object WordClassifier {

    /**
     * Nature de [token] : initiale majuscule (si [midSentence]), puis chiffre ou symbole, puis autres.
     *
     * @param midSentence vrai si le mot n'est pas le premier de sa phrase (une élision `l'` ne compte pas).
     */
    fun classify(token: String, midSentence: Boolean): WordKind = when {
        midSentence && token.firstOrNull()?.isUpperCase() == true -> WordKind.CAPITALIZED
        token.any(::isDigitOrSymbol) -> WordKind.DIGIT_OR_SYMBOL
        else -> WordKind.OTHER
    }

    private fun isDigitOrSymbol(c: Char): Boolean = c.isDigit() || when (Character.getType(c).toByte()) {
        Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL -> true
        else -> false
    }

    /**
     * Segments de [sentence] (séparés par des espaces) qui contiennent un chiffre ou un symbole. Le découpage en
     * mots des analyses ignore ces segments (`3D`, `2024`, `100%`) : ils sont comptés à part, comme des mots hors
     * dictionnaire (ils se tapent sur la couche `?123`).
     */
    fun digitOrSymbolChunks(sentence: String): List<String> =
        sentence.split(' ', '\t', ' ', ' ').filter { chunk -> chunk.any(::isDigitOrSymbol) }

    /** Vrai si [tokens] (mots d'une phrase) place le mot d'index [index] après un autre mot que des élisions. */
    fun isMidSentence(tokens: List<String>, index: Int): Boolean = (0 until index).any { !tokens[it].endsWith("'") }
}
