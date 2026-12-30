package nextglyph.engine.training.game

import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.training.TrainingDisposition
import java.util.TreeMap

/** Badges de « mots qui tombent », locaux. */
enum class FallingBadge(val storedName: String) {
    /** Une partie menée à son terme ou jusqu'à la dernière vie. */
    FIRST_GAME("first_game"),

    /** Tous les mots détruits. */
    FLAWLESS("flawless"),

    /** Une partie terminée en grille alphabétique (sans chute : sans passer de mot). */
    GRID("grid"),
}

/** @property bestBefore meilleur score d'avant la partie, `null` s'il n'y en avait pas. */
class FallingSubmission(val bestBefore: Int?, val newBest: Boolean, val newBadges: List<FallingBadge>)

/**
 * Meilleurs scores de « mots qui tombent » (§12) : un nombre par disposition, ordre AZERTY ou QWERTY (sauf en grille
 * alphabétique), langue et vitesse, et les badges. Ni temps, ni date, ni mot, ni historique.
 *
 * Non thread-safe : fil de l'interface.
 */
class FallingScores {

    private val scores = TreeMap<String, Int>()
    private val earned = LinkedHashSet<FallingBadge>()

    val badges: Set<FallingBadge> get() = earned

    val size: Int get() = scores.size

    fun best(disposition: TrainingDisposition, letters: LayoutKind, language: String, speed: FallingSpeed): Int? =
        scores[key(disposition, letters, language, speed)]

    /**
     * Prend en compte une partie **finie** (une partie quittée n'est pas présentée). Le score d'une partie sans chute
     * n'est pas gardé : sans limite de temps, il ne se compare à rien.
     */
    fun submit(disposition: TrainingDisposition, letters: LayoutKind, language: String, game: FallingGame): FallingSubmission {
        require(game.state == GameState.OVER) { "La partie n'est pas finie." }
        val key = key(disposition, letters, language, game.speed)
        val before = scores[key]
        val newBest = game.falling && game.score > 0 && (before == null || game.score > before)
        if (newBest) put(key, game.score.coerceAtMost(MAX_SCORE))
        val new = ArrayList<FallingBadge>()
        fun award(badge: FallingBadge, deserved: Boolean) {
            if (deserved && earned.add(badge)) new += badge
        }
        award(FallingBadge.FIRST_GAME, true)
        award(FallingBadge.FLAWLESS, game.completed && game.missed == 0)
        val grid = disposition == TrainingDisposition.EXTREME_ALPHABETIC
        award(FallingBadge.GRID, grid && game.completed && (game.falling || game.missed == 0))
        return FallingSubmission(before, newBest, new)
    }

    private fun put(key: String, score: Int) {
        if (key !in scores && scores.size >= MAX_SCORES) scores.pollFirstEntry()
        scores[key] = score
    }

    fun serialize(): String = buildString {
        append(VERSION).append(';').append(earned.sorted().joinToString(",") { it.storedName })
        for ((key, score) in scores) append('\n').append(key).append(';').append(score)
    }

    private fun key(disposition: TrainingDisposition, letters: LayoutKind, language: String, speed: FallingSpeed): String =
        "${disposition.storedName};${storedLetters(disposition, letters)};$language;${speed.storedName}"

    companion object {
        const val MAX_SCORE: Int = 100_000

        /** Quatre langues, trois vitesses, et cinq claviers. */
        const val MAX_SCORES: Int = 60

        /** Au-delà, le stockage est tenu pour abîmé. */
        const val MAX_CHARS: Int = 4000

        private const val VERSION = "f1"
        private val LANGUAGE = Regex("[a-z]{2,3}")

        /**
         * Lit une forme enregistrée. Tolérante : absente, d'une autre version ou démesurée, elle donne un état vide ;
         * une ligne abîmée est ignorée, les autres sont gardées.
         */
        fun parse(stored: String?): FallingScores {
            val state = FallingScores()
            if (stored == null || stored.length > MAX_CHARS) return state
            val lines = stored.split('\n')
            val header = lines.first().split(';')
            if (header.size != 2 || header[0] != VERSION) return state
            val names = header[1].split(',')
            FallingBadge.entries.filterTo(state.earned) { it.storedName in names }
            for (line in lines.drop(1)) state.read(line)
            return state
        }

        private fun FallingScores.read(line: String) {
            val parts = line.split(';')
            if (parts.size != 5) return
            val disposition = TrainingDisposition.of(parts[0]) ?: return
            val letters = LayoutKind.entries.firstOrNull { storedLetters(disposition, it) == parts[1] } ?: return
            val language = parts[2].takeIf { LANGUAGE.matches(it) } ?: return
            val speed = FallingSpeed.entries.firstOrNull { it.storedName == parts[3] } ?: return
            val score = parts[4].toIntOrNull()?.takeIf { it in 1..MAX_SCORE } ?: return
            put(key(disposition, letters, language, speed), score)
        }
    }
}
