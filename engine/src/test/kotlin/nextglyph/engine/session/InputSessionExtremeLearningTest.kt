package nextglyph.engine.session

import nextglyph.engine.extreme.ExtremeCells
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.extreme.ExtremeTapInfo
import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.layout.Key
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.learn.LearnedData
import nextglyph.engine.predict.PredictFixtures
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfileResolver
import nextglyph.engine.stats.KeyHeatmap
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Frappes du mode extrême transmises à la session avant la touche (issue #106, §5.15). */
class InputSessionExtremeLearningTest {

    private val editor = FakeEditor("")
    private val data = LearnedData()
    private val sign = Key.contextSign(1f)
    private val cells = ExtremeCells(KeyboardGeometry.compute(ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY), 360f, 38f, 0f))

    private fun session(): InputSession {
        val session = InputSession(editor)
        session.learning = SessionLearning(data).also { it.extremeModel = data.extremeAlphabetic }
        session.setPredictors(PredictionStack.build(mapOf("fr" to PredictFixtures.french()), KeyboardLayouts.AZERTY, data.personal, emptyList()), "fr")
        session.onStartInput(SessionField(InputProfileResolver.resolve(C.TYPE_CLASS_TEXT, 0, null), EnterBehavior.EnterKey), 0, 0)
        return session
    }

    /** Frappe décalée de 0,2 case vers la droite sur la case de [letter] de la grille alphabétique. */
    private fun tapOf(letter: Char, decoded: Char = letter, informative: Boolean = true): ExtremeTapInfo {
        val index = "abcdefghijklmnopqrstuvwxyz'".indexOf(letter)
        return ExtremeTapInfo(cells, ((index % 9) + 0.7f) * 40f, ((index / 9) + 0.5f) * 38f, decoded, informative)
    }

    private fun InputSession.letter(letter: Char, tap: ExtremeTapInfo? = tapOf(letter)) {
        if (tap != null) onExtremeTap(tap)
        onKey(Key(nextglyph.engine.layout.KeyKind.LETTER, letter.toString(), 1f))
        editor.deliver(this)
    }

    private fun InputSession.space() {
        onSpace()
        editor.deliver(this)
    }

    private fun KeyHeatmap.tapsOf(letter: Char): Int = keys().first { it.letter == letter }.taps

    private fun KeyHeatmap.errorsOf(letter: Char): Int = keys().first { it.letter == letter }.errors

    @Nested
    inner class HappyPath {
        @Test
        fun `les lettres du mode extrême sont comptées dans la carte de la disposition, pas dans la carte normale`() {
            val normal = KeyHeatmap()
            val extreme = KeyHeatmap()
            val session = session()
            session.heatmap = normal
            session.extremeHeatmap = extreme

            session.letter('b')

            assertThat(extreme.tapsOf('b')).isEqualTo(1)
            assertThat(normal.isEmpty).isTrue()
        }

        @Test
        fun `le décalage compté est mesuré par rapport à la case de la lettre décodée`() {
            val extreme = KeyHeatmap()
            val session = session()
            session.extremeHeatmap = extreme

            session.letter('b')

            // Frappe à +0,2 case en x, au milieu en y : colonne 5 sur 8 (dx + 0,5 = 0,7), rangée 3 sur 6.
            val cells = extreme.keys().first { it.letter == 'b' }.cells
            assertThat(cells[3 * KeyHeatmap.COLS + 5]).isEqualTo(1)
            assertThat(cells.sum()).isEqualTo(1)
        }

        @Test
        fun `un ⌫ qui efface une lettre du mode extrême est une erreur de la carte extrême`() {
            val normal = KeyHeatmap()
            val extreme = KeyHeatmap()
            val session = session()
            session.heatmap = normal
            session.extremeHeatmap = extreme
            session.letter('b')

            session.onBackspace()
            editor.deliver(session)

            assertThat(extreme.errorsOf('b')).isEqualTo(1)
            assertThat(normal.isEmpty).isTrue()
        }

        @Test
        fun `une lettre tapée sans description reste dans la carte normale`() {
            val normal = KeyHeatmap()
            val extreme = KeyHeatmap()
            val session = session()
            session.heatmap = normal
            session.extremeHeatmap = extreme

            session.onLetter("b", false, TapOffset(0.1, 0.0))

            assertThat(normal.tapsOf('b')).isEqualTo(1)
            assertThat(extreme.isEmpty).isTrue()
        }
        @Test
        fun `les lettres d'un mot validé sont apprises quand le mot suivant commence`() {
            val session = session()
            "bon".forEach { session.letter(it) }
            session.space()

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
            session.letter('a')

            assertThat(data.extremeAlphabetic.sampleCount('b')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.sampleCount('o')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.sampleCount('n')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.offsetX('b')).isPositive()
            assertThat(data.spatial.isEmpty).isTrue()
        }

        @Test
        fun `l'apostrophe de la touche dynamique fait repartir le mot, seules les lettres d'après sont apprises`() {
            val session = session()
            session.letter('j')
            session.onExtremeTap(tapOf('\'', informative = false))
            session.onKey(sign)
            editor.deliver(session)
            session.letter('a')
            session.letter('i')
            session.space()
            session.letter('b')

            assertThat(editor.toString()).startsWith("j'ai ")
            assertThat(data.extremeAlphabetic.sampleCount('j')).isZero()
            assertThat(data.extremeAlphabetic.sampleCount('a')).isEqualTo(1)
            assertThat(data.extremeAlphabetic.sampleCount('i')).isEqualTo(1)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `rien n'est compté dans un champ où la carte est interdite`() {
            val extreme = KeyHeatmap()
            val session = session()
            session.extremeHeatmap = extreme
            session.onStartInput(SessionField(InputProfileResolver.resolve(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_PASSWORD, 0, null), EnterBehavior.EnterKey), 0, 0)

            session.letter('b')

            assertThat(extreme.isEmpty).isTrue()
        }

        @Test
        fun `sans carte extrême installée, la lettre extrême n'est comptée nulle part`() {
            val normal = KeyHeatmap()
            val session = session()
            session.heatmap = normal

            session.letter('b')

            assertThat(normal.isEmpty).isTrue()
        }

        @Test
        fun `une lettre sans description de frappe n'apprend rien`() {
            val session = session()
            "bon".forEach { session.letter(it, tap = null) }
            session.space()
            session.letter('a', tap = null)

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }

        @Test
        fun `la description d'une frappe n'est utilisée qu'une fois`() {
            val session = session()
            session.onExtremeTap(tapOf('b'))
            session.onKey(Key(nextglyph.engine.layout.KeyKind.LETTER, "b", 1f))
            editor.deliver(session)
            // Le deuxième `o` n'a pas de description : le mot compte 2 lettres pour 1 frappe, il n'est pas appris.
            session.onKey(Key(nextglyph.engine.layout.KeyKind.LETTER, "o", 1f))
            editor.deliver(session)
            session.space()
            session.letter('a')

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }

        @Test
        fun `une description restée en attente n'est jamais attribuée à une autre lettre`() {
            val session = session()
            // Touche consommée par l'IME sans passer par onKey (raccourci Ctrl) : sa description reste en attente.
            session.onExtremeTap(tapOf('z'))
            session.onLetter("b")
            editor.deliver(session)
            "on".forEach { session.letter(it) }
            session.space()
            session.letter('a')

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }

        @Test
        fun `un changement de champ oublie la description en attente`() {
            val session = session()
            session.onExtremeTap(tapOf('b'))
            session.onStartInput(SessionField(InputProfileResolver.resolve(C.TYPE_CLASS_TEXT, 0, null), EnterBehavior.EnterKey), 0, 0)
            session.onLetter("b")
            editor.deliver(session)
            "on".forEach { session.letter(it) }
            session.space()
            session.letter('a')

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }

        @Test
        fun `un signe qui termine le mot ne laisse pas de frappe en attente`() {
            val session = session()
            "bon".forEach { session.letter(it) }
            session.onExtremeTap(tapOf('\'', informative = false))
            session.onKey(sign)
            editor.deliver(session)
            session.letter('a')

            assertThat(session.state.contextSign).isNotNull()
            assertThat(data.extremeAlphabetic.sampleCount('b')).isEqualTo(1)
        }

        @Test
        fun `un mot effacé par ⌫ juste après sa validation n'apprend rien`() {
            val session = session()
            "bon".forEach { session.letter(it) }
            session.space()
            session.onBackspace()
            editor.deliver(session)
            session.letter('a')

            assertThat(data.extremeAlphabetic.isEmpty).isTrue()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sans apprentissage installé la session reste inchangée`() {
            val session = InputSession(editor)
            session.setPredictors(PredictionStack.build(mapOf("fr" to PredictFixtures.french()), KeyboardLayouts.AZERTY), "fr")
            session.onStartInput(SessionField(InputProfileResolver.resolve(C.TYPE_CLASS_TEXT, 0, null), EnterBehavior.EnterKey), 0, 0)

            session.letter('b')
            session.onExtremeTap(tapOf('\'', informative = false))
            session.onKey(sign)
            editor.deliver(session)

            assertThat(editor.toString()).isNotEmpty()
            assertThat(data.isEmpty).isTrue()
        }

        @Test
        fun `un mot d'une lettre est appris`() {
            val session = session()
            session.letter('a')
            session.space()
            session.letter('b')

            assertThat(data.extremeAlphabetic.sampleCount('a')).isEqualTo(1)
        }
    }
}
