package nextglyph.ime.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.View
import nextglyph.engine.training.game.FallingGame
import nextglyph.engine.training.game.FallingWord
import nextglyph.engine.training.game.GameState
import kotlin.math.max

/**
 * La surface de « mots qui tombent » : dessine l'état de la partie, rien d'autre. Le mot visé se reconnaît à son cadre,
 * les lettres déjà tapées à leur trait ; la couleur ne porte aucune information. Aucune allocation par image.
 */
@SuppressLint("ViewConstructor") // jamais gonflée depuis un XML : la partie est obligatoire
class FallingView(context: Context, private val game: FallingGame, private val pausedLabel: String) : View(context) {

    private val density = resources.displayMetrics.density

    // La taille suit le texte agrandi des réglages du système.
    private val textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SP, resources.displayMetrics)

    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = this@FallingView.textSize
        color = themeColor(android.R.attr.textColorPrimary)
    }
    private val lines = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        color = themeColor(android.R.attr.textColorSecondary)
    }
    private val banner = Paint(words).apply {
        textSize = this@FallingView.textSize * BANNER_SCALE
        textAlign = Paint.Align.CENTER
    }

    private val ascent = -words.fontMetrics.ascent
    private val lineHeight = ascent + words.fontMetrics.descent
    private val padding = 4 * density
    private val countdown = Array(FallingGame.COUNTDOWN_MS / SECOND_MS + 1) { it.toString() }

    /** Le mot visé et le nombre de ses caractères déjà tapés. */
    private var target: FallingWord? = null
    private var typed = 0

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun aim(word: FallingWord?, typedCharacters: Int) {
        target = word
        typed = typedCharacters
        invalidate()
    }

    private fun themeColor(attribute: Int): Int {
        val value = context.obtainStyledAttributes(intArrayOf(attribute))
        return try {
            value.getColorStateList(0)?.defaultColor ?: 0
        } finally {
            value.recycle()
        }
    }

    /** Vrai si la zone montre assez de lignes quand [hidden] pixels en sortent de l'écran. */
    fun hasRoom(hidden: Int): Boolean = height - hidden >= lineHeight * CRAMPED_LINES

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wanted = (lineHeight * MIN_LINES).toInt()
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(wanted, heightMeasureSpec),
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Autant de mots que la hauteur peut en séparer sans les superposer.
        game.capacity = ((h - lineHeight) / (lineHeight * SPACING)).toInt()
    }

    override fun onDraw(canvas: Canvas) {
        val bottom = height - lines.strokeWidth
        canvas.drawLine(0f, bottom, width.toFloat(), bottom, lines)
        val travel = max(0f, height - lineHeight - 2 * padding)
        // En pause, les mots sont masqués : « En pause » ne les recouvre pas, et la pause ne sert pas à les lire.
        val falling = if (game.state == GameState.PAUSED) emptyList() else game.words
        for (i in falling.indices) {
            val word = falling[i]
            val text = word.word.shown
            val textWidth = words.measureText(text)
            val x = padding + (word.column * max(0f, width - textWidth - 2 * padding)).toFloat()
            val top = padding + (word.progress * travel).toFloat()
            canvas.drawText(text, x, top + ascent, words)
            if (word === target) {
                canvas.drawRect(x - padding, top - padding / 2, x + textWidth + padding, top + lineHeight + padding / 2, lines)
                val underline = words.measureText(text, 0, typed.coerceIn(0, text.length))
                canvas.drawRect(x, top + lineHeight - padding / 2, x + underline, top + lineHeight + padding / 2, words)
            }
        }
        if (game.state == GameState.COUNTDOWN) {
            val seconds = (game.countdownMs + SECOND_MS - 1) / SECOND_MS
            drawBanner(canvas, countdown[seconds.coerceIn(0, countdown.lastIndex)])
        } else if (game.state == GameState.PAUSED) {
            drawBanner(canvas, pausedLabel)
        }
    }

    private fun drawBanner(canvas: Canvas, text: String) {
        canvas.drawText(text, width / 2f, (height + textSize) / 2f, banner)
    }

    private companion object {
        const val TEXT_SP = 20f
        const val BANNER_SCALE = 1.6f
        const val MIN_LINES = 2.5f

        /** Un peu sous [MIN_LINES] : un arrondi ne suffit pas à arrêter la chute. */
        const val CRAMPED_LINES = 2.4f
        const val SPACING = 1.2f
        const val SECOND_MS = 1000
    }
}
