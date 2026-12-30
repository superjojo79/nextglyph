package nextglyph.engine.training.game

import nextglyph.engine.training.FoldedText
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Vitesse choisie. [fallMs] est le temps de chute du haut au bas à l'allure 1 ; [maxWords], le plus grand nombre de
 * mots à l'écran.
 */
enum class FallingSpeed(val storedName: String, val fallMs: Int, val maxWords: Int) {
    SLOW("slow", 18_000, 2),
    NORMAL("normal", 13_000, 3),
    FAST("fast", 9_000, 4),
}

enum class GameState {
    PAUSED,

    /** Décompte avant de (re)partir : les mots se lisent, rien ne tombe. */
    COUNTDOWN,
    RUNNING,
    OVER,
}

/** Ce qu'une modification du champ a fait. Le champ doit ensuite contenir [FallingGame.input]. */
enum class TypedOutcome {
    /** Rien à comparer. */
    NOTHING,

    /** Le début d'un mot à l'écran. */
    PROGRESS,

    /** Un mot est détruit. */
    HIT,

    /** Aucun mot à l'écran ne commence ainsi. */
    UNKNOWN,

    /** Une espace ou Entrée : le mot en cours est abandonné. */
    CLEARED,

    /** Plusieurs lettres d'un coup : ce n'est pas de la frappe. */
    BULK,

    /** En pause ou partie finie. */
    IGNORED,

    /** Des lettres pendant le décompte : rien ne tombe encore, elles ne comptent pas. */
    TOO_EARLY,

    /** Des lettres juste après la disparition du mot visé : elles lui étaient destinées. */
    TOO_LATE,
}

/**
 * Un mot à l'écran.
 *
 * @property column place en largeur, de 0 (à gauche) à 1 (à droite).
 */
class FallingWord(val word: PoolWord, val column: Double) {
    /** De 0 (en haut) à 1 (le bas, mot manqué). */
    var progress: Double = 0.0
        internal set
}

/**
 * Une partie de « mots qui tombent » (#109) : [wordTotal] mots, trois vies. Sans horloge ni Android : le temps avance
 * par [advance], le tirage vient de [random].
 *
 * Tous les mots descendent à la même allure, qui monte doucement à chaque mot détruit et redescend à chaque mot
 * manqué : deux mots ne se rattrapent donc jamais.
 *
 * Avec [falling] faux (animations coupées ou lecteur d'écran), un seul mot à la fois, qui ne tombe pas : ni vie, ni
 * limite de temps ; [skip] passe au suivant. [stopFalling] y passe en cours de partie, faute de place.
 *
 * Non thread-safe : fil de l'interface. Commence en pause : [resume] la lance.
 */
class FallingGame(
    pool: List<PoolWord>,
    val speed: FallingSpeed,
    falling: Boolean,
    private val random: Random,
    val wordTotal: Int = WORDS,
) {
    private val draw: WordDraw
    private val onScreen = ArrayList<FallingWord>(speed.maxWords)

    /** Les mots à l'écran, du plus ancien (le plus bas) au plus récent. */
    val words: List<FallingWord> get() = onScreen

    /** Faux : un mot à la fois, qui ne tombe pas. */
    var falling: Boolean = falling
        private set

    /** Vrai si la chute a été arrêtée faute de place ([stopFalling]). */
    var cramped: Boolean = false
        private set

    var state: GameState = GameState.PAUSED
        private set
    var lives: Int = LIVES
        private set
    var score: Int = 0
        private set

    /** Mots détruits. */
    var hits: Int = 0
        private set

    /** Mots manqués, ou passés sans chute. */
    var missed: Int = 0
        private set

    /** Mots sortis depuis le début. */
    var spawned: Int = 0
        private set

    var lastMissed: String? = null
        private set

    var countdownMs: Int = 0
        private set

    /** Allure de la chute : 1 donne [FallingSpeed.fallMs]. */
    var pace: Double = START_PACE
        private set

    /** Le texte du champ, tel que la partie l'a pris ; vide après un mot détruit, manqué ou abandonné. */
    var input: String = ""
        private set

    /** Ce qui reste de la saisie ignorée après la disparition du mot visé. */
    private var graceMs = 0

    /** Le texte qui vient de détruire un mot, le temps de la modification suivante. */
    private var destroyed = ""

    /** Nombre de lettres tapées de [input], comparable à [PoolWord.typed]. */
    val typedLetters: Int get() = lettersOf(input).length

    /** Nombre de mots que la surface de jeu peut montrer sans les superposer. */
    var capacity: Int = speed.maxWords
        set(value) {
            field = value.coerceAtLeast(1)
        }

    /** Vrai si la partie s'est finie avec tous ses mots sortis, sans perdre toutes les vies. */
    val completed: Boolean get() = state == GameState.OVER && lives > 0

    init {
        require(pool.isNotEmpty()) { "Aucun mot à faire tomber." }
        require(wordTotal > 0) { "Une partie compte au moins un mot ($wordTotal)." }
        draw = WordDraw(pool, random)
        spawnIfDue()
    }

    /** Le mot visé par [input], ou `null`. */
    fun target(): FallingWord? {
        val typed = lettersOf(input)
        if (typed.isEmpty()) return null
        return find(typed)
    }

    fun pause() {
        if (state == GameState.RUNNING || state == GameState.COUNTDOWN) state = GameState.PAUSED
    }

    fun resume() {
        if (state != GameState.PAUSED) return
        graceMs = 0
        if (falling) {
            countdownMs = COUNTDOWN_MS
            state = GameState.COUNTDOWN
        } else {
            state = GameState.RUNNING
        }
    }

    /**
     * Fait passer [elapsedMs] millisecondes, comptées pour [MAX_STEP_MS] au plus : un saut de temps (application
     * figée, écran éteint) ne fait pas tomber les mots d'un coup.
     *
     * @return vrai si un mot vient d'être manqué.
     */
    fun advance(elapsedMs: Long): Boolean {
        val step = elapsedMs.coerceIn(0L, MAX_STEP_MS.toLong()).toInt()
        if (state == GameState.COUNTDOWN) {
            countdownMs = (countdownMs - step).coerceAtLeast(0)
            if (countdownMs == 0) state = GameState.RUNNING
            return false
        }
        if (state != GameState.RUNNING || !falling) return false
        graceMs = (graceMs - step).coerceAtLeast(0)
        val delta = step * pace / speed.fallMs
        for (i in onScreen.indices) onScreen[i].progress += delta
        var lost = false
        while (onScreen.isNotEmpty() && onScreen[0].progress >= 1.0) {
            miss(onScreen.removeAt(0))
            lost = true
            lives--
            if (lives == 0) break
        }
        spawnIfDue()
        endIfOver()
        return lost
    }

    /** Sans chute : passe le mot à l'écran. */
    fun skip() {
        if (falling || state != GameState.RUNNING || onScreen.isEmpty()) return
        miss(onScreen.removeAt(0))
        input = ""
        spawnIfDue()
        endIfOver()
    }

    /**
     * La saisie ne peut pas être prise (autre clavier, autre disposition, mode extrême indisponible) : la partie avec
     * chute attend ; sans chute, rien ne presse et « Reprendre » n'existe pas.
     */
    fun refuseInput() {
        if (falling) pause()
        input = ""
        destroyed = ""
    }

    /**
     * Arrête la chute faute de place : la partie continue sans chute, sur le mot le plus ancien ; les mots sortis
     * après lui ne comptent pas. Une telle partie n'enregistre pas de score.
     */
    fun stopFalling() {
        if (!falling || state == GameState.OVER) return
        falling = false
        cramped = true
        while (onScreen.size > 1) {
            onScreen.removeAt(onScreen.lastIndex)
            spawned--
        }
        onScreen.firstOrNull()?.progress = 0.0
        if (state == GameState.COUNTDOWN) state = GameState.RUNNING
        countdownMs = 0
        graceMs = 0
        input = ""
        destroyed = ""
    }

    /** Le contenu du champ vient de changer. */
    fun type(raw: String): TypedOutcome {
        // Le clavier peut encore composer le mot qu'on vient de détruire, tant qu'il ne sait pas le champ vidé : sa
        // frappe suivante le ramène, avec une lettre de plus ou de moins.
        val done = destroyed
        destroyed = ""
        if (state == GameState.PAUSED || state == GameState.OVER) return clear(TypedOutcome.IGNORED)
        if (done.length > 2 && raw == done.dropLast(1)) return clear(TypedOutcome.NOTHING)
        val text = if (raw.length > done.length && raw.startsWith(done)) raw.substring(done.length) else raw
        if (text.isEmpty()) return clear(TypedOutcome.NOTHING)
        if (text.last().isWhitespace()) return clear(TypedOutcome.CLEARED)
        if (state == GameState.COUNTDOWN) return clear(TypedOutcome.TOO_EARLY)
        if (graceMs > 0) return clear(TypedOutcome.TOO_LATE)
        if (text.count(Char::isLetterOrDigit) - input.count(Char::isLetterOrDigit) > 1) return clear(TypedOutcome.BULK)
        input = text
        val typed = lettersOf(text)
        if (typed.isEmpty()) return TypedOutcome.NOTHING
        val target = find(typed) ?: return TypedOutcome.UNKNOWN
        if (target.word.typed != typed) return TypedOutcome.PROGRESS
        onScreen.remove(target)
        hits++
        score += (typed.length * POINTS_PER_LETTER * pace).roundToInt()
        pace = (pace + PACE_UP).coerceAtMost(MAX_PACE)
        input = ""
        destroyed = text
        spawnIfDue()
        endIfOver()
        return TypedOutcome.HIT
    }

    private fun clear(outcome: TypedOutcome): TypedOutcome {
        input = ""
        return outcome
    }

    private fun lettersOf(raw: String): String = FoldedText.of(raw).text.filter { it != ' ' }

    private fun find(typed: String): FallingWord? {
        for (i in onScreen.indices) if (onScreen[i].word.typed.startsWith(typed)) return onScreen[i]
        return null
    }

    private fun miss(word: FallingWord) {
        // La saisie entamée pour ce mot n'a plus de cible.
        val typed = lettersOf(input)
        if (typed.isNotEmpty() && word.word.typed.startsWith(typed)) {
            input = ""
            // Sans chute, c'est le joueur qui passe le mot : rien n'est en route.
            if (falling) graceMs = MISS_GRACE_MS
        }
        lastMissed = word.word.shown
        missed++
        pace = (pace - PACE_DOWN).coerceAtLeast(MIN_PACE)
    }

    /** Un mot d'abord ; puis un de plus tous les trois mots détruits, à distance égale les uns des autres. */
    private fun spawnIfDue() {
        if (lives == 0 || spawned >= wordTotal) return
        val allowed = if (falling) minOf(speed.maxWords, capacity, 1 + hits / HITS_PER_WORD) else 1
        if (onScreen.size >= allowed) return
        if (onScreen.isNotEmpty() && onScreen[onScreen.lastIndex].progress < 1.0 / allowed) return
        val word = draw.next(onScreen) ?: return
        onScreen.add(FallingWord(word, random.nextDouble()))
        spawned++
    }

    private fun endIfOver() {
        if (lives == 0 || (spawned >= wordTotal && onScreen.isEmpty())) {
            state = GameState.OVER
            onScreen.clear()
            input = ""
        }
    }

    companion object {
        const val WORDS: Int = 20
        const val LIVES: Int = 3
        const val COUNTDOWN_MS: Int = 3000

        /** Après la disparition du mot visé : les lettres déjà en route ne visent pas un autre mot. */
        const val MISS_GRACE_MS: Int = 400

        /** Plus grand pas de temps compté d'un coup. */
        const val MAX_STEP_MS: Int = 100

        const val START_PACE: Double = 0.85
        const val MIN_PACE: Double = 0.7
        const val MAX_PACE: Double = 1.5
        const val PACE_UP: Double = 0.04
        const val PACE_DOWN: Double = 0.15

        const val POINTS_PER_LETTER: Int = 10
        private const val HITS_PER_WORD = 3
    }
}
