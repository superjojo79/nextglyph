package nextglyph.engine.session

import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.lm.BackgroundRanker
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.predict.Candidate
import nextglyph.engine.predict.Predictor
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfileResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Second avis neuronal dans la session : calcul différé, barre rafraîchie, espace conforme à la barre. */
class InputSessionNeuralTest {

    private val words = listOf("bonjour" to 1000L, "bonsoir" to 10L, "je" to 500L)
    private val work = ArrayDeque<Runnable>()
    private val posted = ArrayDeque<() -> Unit>()
    private val contexts = mutableListOf<String>()
    private var failing = false

    private val ranker = BackgroundRanker({ work += it }, { posted += it }) { context, candidates ->
        contexts += context
        if (failing) error("modèle en échec")
        favourite(candidates)
    }

    /** Met « bonsoir » en tête avec une probabilité suffisante pour être inséré. */
    private fun favourite(candidates: List<Candidate>) =
        candidates.sortedByDescending { it.key == "bonsoir" }.map { it.copy(probability = if (it.key == "bonsoir") 0.99 else 0.001) }

    private val editor = FakeEditor("")
    private val session = InputSession(editor).also {
        it.setPredictor(Predictor(mapOf("fr" to LexiconSet(LexiconFixtures.lexicon(words, "fr"))), KeyboardLayouts.AZERTY), "fr")
        it.setNeuralRanker(ranker)
        it.onStartInput(SessionField(InputProfileResolver.resolve(C.TYPE_CLASS_TEXT, 0, null), EnterBehavior.EnterKey), 0, 0)
    }

    private fun type(text: String) {
        for (c in text) {
            when {
                c == ' ' -> session.onSpace()
                c.isLetter() -> session.onLetter(c.toString())
                else -> session.onCharacter(c.toString())
            }
            editor.deliver(session)
        }
    }

    private fun compute() {
        while (work.isNotEmpty()) work.removeFirst().run()
    }

    private fun deliver() {
        while (posted.isNotEmpty()) posted.removeFirst()()
    }

    private fun first() = session.prediction!!.candidates.first().text.lowercase()

    @Nested
    inner class HappyPath {
        @Test
        fun `la langue de la phrase est signalée et seul son avis est consulté`() {
            val wanted = mutableListOf<String>()
            session.setNeuralRanker(null)
            session.setNeuralRanker(ranker, "en")
            session.onNeuralLanguage = { wanted += it }
            type("bon")
            compute()
            deliver()

            assertThat(wanted).contains("fr").containsOnly("fr")
            assertThat(contexts).isEmpty()

            session.setNeuralRanker(ranker, "fr")
            compute()
            deliver()

            assertThat(first()).isEqualTo("bonsoir")
        }

        @Test
        fun `avant la première lettre le modèle choisit le mot suivant`() {
            session.setNextWordModels(mapOf("fr" to NgramFixtures.model(listOf("bonjour je" to 5), "fr")))
            type("bonjour ")
            compute()
            deliver()

            assertThat(session.state.bar.items.mapNotNull { it?.text?.lowercase() }).contains("bonsoir")
        }

        @Test
        fun `la barre est d'abord celle du moteur puis celle de l'avis`() {
            type("bon")
            assertThat(first()).isEqualTo("bonjour")

            compute()
            deliver()

            assertThat(first()).isEqualTo("bonsoir")
            type(" ")
            assertThat(editor.text.toString().lowercase()).isEqualTo("bonsoir ")
        }

        @Test
        fun `le contexte est la phrase en cours`() {
            type("je. je bon")
            compute()

            assertThat(contexts.last().trim().lowercase()).isEqualTo("je")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un modèle en échec laisse le moteur décider`() {
            failing = true
            type("bon")
            compute()
            deliver()

            assertThat(first()).isEqualTo("bonjour")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un avis calculé mais pas encore affiché ne change pas ce que l'espace insère`() {
            type("bon")
            compute()

            type(" ")

            assertThat(editor.text.toString().lowercase()).isEqualTo("bonjour ")
        }

        @Test
        fun `seul le dernier mot demandé est calculé`() {
            type("bon")
            compute()

            assertThat(contexts).hasSize(1)
        }

        @Test
        fun `un avis arrivé après un changement de champ est abandonné`() {
            type("bon")
            compute()
            session.onFinishInput()
            var ready = false
            ranker.onReady = { ready = true }

            deliver()

            assertThat(ready).isFalse()
        }

        @Test
        fun `la phrase entière est lue au-delà de la fenêtre de la prédiction`() {
            editor.text.append("debut " + "mot ".repeat(30))
            editor.selStart = editor.text.length
            editor.selEnd = editor.selStart
            session.onStartInput(session.field, editor.selStart, editor.selEnd)
            type("bon")
            compute()

            assertThat(contexts.last()).startsWith("debut mot")
        }

        @Test
        fun `après la fin de la saisie plus rien n'est confié au modèle`() {
            type("bon")
            compute()
            contexts.clear()
            session.onFinishInput()

            session.setNeuralRanker(ranker)
            compute()

            assertThat(contexts).isEmpty()
        }

        @Test
        fun `sans avis neuronal rien n'est calculé`() {
            session.setNeuralRanker(null)
            type("bon")

            compute()

            assertThat(contexts).isEmpty()
        }
    }
}
