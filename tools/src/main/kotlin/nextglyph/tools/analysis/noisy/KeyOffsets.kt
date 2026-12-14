package nextglyph.tools.analysis.noisy

/**
 * Décalage moyen de la frappe de chaque lettre `a`–`z` par rapport au centre de la touche : [dx] en largeurs de touche,
 * [dy] en rangées. C'est l'habitude de l'utilisateur (modèle spatial appris, §5.3) ; [NONE] ne décale rien.
 */
class KeyOffsets(private val x: DoubleArray, private val y: DoubleArray) {
    init {
        require(x.size == LETTERS && y.size == LETTERS) { "Un décalage par lettre de a à z est attendu (${x.size}, ${y.size})." }
        require(x.all { it.isFinite() } && y.all { it.isFinite() }) { "Les décalages doivent être finis." }
    }

    fun dx(letter: Char): Double = if (letter in 'a'..'z') x[letter - 'a'] else 0.0

    fun dy(letter: Char): Double = if (letter in 'a'..'z') y[letter - 'a'] else 0.0

    /** Décalages multipliés par [factor] (par exemple un utilisateur plus appliqué quand il recopie). */
    fun scaled(factor: Double): KeyOffsets = KeyOffsets(DoubleArray(LETTERS) { x[it] * factor }, DoubleArray(LETTERS) { y[it] * factor })

    /** Somme terme à terme avec [other]. */
    operator fun plus(other: KeyOffsets): KeyOffsets =
        KeyOffsets(DoubleArray(LETTERS) { x[it] + other.x[it] }, DoubleArray(LETTERS) { y[it] + other.y[it] })

    companion object {
        private const val LETTERS = 26

        val NONE = KeyOffsets(DoubleArray(LETTERS), DoubleArray(LETTERS))

        /** Décalages tirés selon `N(0, sdX)` et `N(0, sdY)` indépendamment pour chaque lettre. */
        fun random(random: kotlin.random.Random, sdX: Double, sdY: Double): KeyOffsets {
            require(sdX >= 0.0 && sdY >= 0.0) { "Les écarts-types ne peuvent pas être négatifs ($sdX, $sdY)." }
            return KeyOffsets(DoubleArray(LETTERS) { gaussian(random) * sdX }, DoubleArray(LETTERS) { gaussian(random) * sdY })
        }

        private fun gaussian(random: kotlin.random.Random): Double {
            val u = 1.0 - random.nextDouble()
            return kotlin.math.sqrt(-2.0 * kotlin.math.ln(u)) * kotlin.math.cos(2.0 * Math.PI * random.nextDouble())
        }
    }
}
