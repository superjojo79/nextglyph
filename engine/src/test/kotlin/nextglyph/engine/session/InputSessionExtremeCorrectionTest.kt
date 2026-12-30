package nextglyph.engine.session

import nextglyph.engine.extreme.ExtremeCells
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.extreme.ExtremeTapInfo
import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.learn.LearnedData
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.PredictionConfig
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.noisy.NoisyConfig
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfileResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** Correction automatique sûre des mots tapés en mode extrême (issue #104, §5.15, §10.4). */
class InputSessionExtremeCorrectionTest {

    private val french = listOf(
        "bonjour" to 40_000L, "bon" to 8_000L, "jour" to 8_000L, "c'est" to 90_000L, "le" to 200_000L, "chat" to 3_000L,
        "de" to 1_000_000L, "je" to 100_000L, "monsieur" to 10_000L,
    )
    private val editor = FakeEditor("")
    private val field = SessionField(InputProfileResolver.resolve(C.TYPE_CLASS_TEXT, 0, null), EnterBehavior.EnterKey)

    /** Une disposition du mode extrême et ses cases. */
    private class Board(kind: ExtremeLayoutKind) {
        private val geometry = KeyboardGeometry.compute(ExtremeLayouts.of(kind, LayoutKind.AZERTY), 360f, 38f, 0f)
        val cells = ExtremeCells(geometry)

        fun rect(letter: Char) = geometry.rows.flatten().first { it.key.kind == KeyKind.LETTER && it.key.label == letter.toString() }
    }

    private val alphabetic = Board(ExtremeLayoutKind.ALPHABETIC)
    private val classic = Board(ExtremeLayoutKind.CLASSIC)

    private fun session(noisy: NoisyConfig = NoisyConfig(), learning: SessionLearning? = null): InputSession {
        val session = InputSession(editor)
        session.learning = learning
        val set = LexiconSet(LexiconFixtures.lexicon(french, "fr"))
        session.setPredictors(PredictionStack.build(mapOf("fr" to set), KeyboardLayouts.AZERTY, config = PredictionConfig(noisy = noisy)), "fr")
        session.onStartInput(field, 0, 0)
        return session
    }

    /**
     * Tape [text] en mode extrême : chaque lettre obtenue vient d'un doigt posé au centre de la case de la lettre de
     * même rang de [aimed], décalé de [shift] case vers la gauche quand les deux diffèrent.
     */
    private fun InputSession.type(text: String, aimed: String = text, board: Board = alphabetic, shift: Float = 0f) {
        text.forEachIndexed { i, c ->
            val target = board.rect(aimed[i])
            val x = if (aimed[i] == c) target.centerX else target.centerX - shift * target.width
            onExtremeTap(ExtremeTapInfo(board.cells, x, target.centerY, c, true))
            onKey(board.rect(c).key)
            editor.deliver(this)
        }
    }

    /** Tape [text] au clavier normal, au centre des touches, sauf la frappe [at], décalée de [dx] touche. */
    private fun InputSession.typeNormal(text: String, at: Int = -1, dx: Double = 0.0) {
        text.forEachIndexed { i, c ->
            onLetter(c.toString(), false, TapOffset(if (i == at) dx else 0.0, 0.0))
            editor.deliver(this)
        }
    }

    /** Un texte écrit avant que la session ne commence, curseur à la fin. */
    private fun written(text: String) {
        editor.text.setLength(0)
        editor.text.append(text)
        editor.selStart = text.length
        editor.selEnd = text.length
    }

    private fun InputSession.space() {
        onSpace()
        editor.deliver(this)
    }

    private fun InputSession.backspace() {
        onBackspace()
        editor.deliver(this)
    }

    @Nested
    inner class HappyPath {
        @ParameterizedTest
        @EnumSource(ExtremeLayoutKind::class)
        fun `une lettre redistribuée est corrigée d'après le point touché sur les deux dispositions`(kind: ExtremeLayoutKind) {
            val session = session()

            session.type("bonjpur", "bonjour", Board(kind))
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }

        @ParameterizedTest
        @EnumSource(ExtremeLayoutKind::class)
        fun `une correction du moteur que le point touché dément n'est pas faite`(kind: ExtremeLayoutKind) {
            val session = session()

            session.type("bonjpur", board = Board(kind))
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjpur ")
        }

        @Test
        fun `un mot rouvert par effacement garde ses positions`() {
            val session = session()
            session.type("bpnj", "bonj")
            session.space()
            assertThat(editor.toString()).isEqualTo("bpnj ")

            session.backspace()
            session.type("our")
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }

        @Test
        fun `la saisie libre verrouillée garde la validation normale`() {
            val session = session()
            session.onFreeKeyLongPress()

            session.type("bonjpur")
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjpur ")
        }

        @Test
        fun `le modèle spatial appris de la disposition extrême est celui qui juge`() {
            val data = LearnedData()
            repeat(200) { data.extremeAlphabetic.stage('o', 0.3, 0.0, PredictionSettings()) }
            data.extremeAlphabetic.confirm()
            val learning = SessionLearning(data).also { it.extremeModel = data.extremeAlphabetic }

            // Un point entre les deux cases : « o » n'y est plus vraisemblable qu'avec des frappes de « o » apprises à droite.
            val decisive = (20..80).map { it / 100f }.filter { fromP ->
                listOf(null, learning).map { model ->
                    editor.text.setLength(0)
                    editor.selStart = 0
                    editor.selEnd = 0
                    val session = session(learning = model)
                    session.type("bonjpur", "bonjour", shift = fromP - 1f)
                    session.space()
                    editor.toString() == "bonjour "
                } == listOf(false, true)
            }

            assertThat(decisive).isNotEmpty()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une faute probable laissée telle quelle n'est apprise qu'à la cinquième validation`() {
            val data = LearnedData()
            val session = session(learning = SessionLearning(data))

            val known = (1..5).map {
                session.type("bpnjpur", "bonjour", shift = 1f)
                session.space()
                data.personal.contains("bpnjpur", "fr")
            }

            assertThat(editor.toString()).startsWith("bpnjpur ")
            assertThat(known).containsExactly(false, false, false, false, true)
        }

        @Test
        fun `un mot libre n'est jamais corrigé`() {
            val session = session()
            session.onFreeKey(0L)

            session.type("bonjpur", "bonjour")
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjpur ")
        }

        @Test
        fun `un mot libre rouvert n'est pas jugé d'après ses positions`() {
            val session = session()
            session.onFreeKey(0L)
            session.type("bonjpur")
            session.space()

            session.backspace()
            session.space()

            // Sans positions, le moteur décide comme avant ; avec elles, le point touché aurait démenti sa correction.
            assertThat(editor.toString()).isEqualTo("bonjour ")
        }

        @Test
        fun `un curseur déplacé par l'utilisateur fait oublier les positions`() {
            val session = session()
            session.type("bonjp")

            editor.moveCursor(session, 0)
            editor.moveCursor(session, 5)
            session.type("ur")
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }

        @Test
        fun `un détour par un autre mot fait oublier les positions extrêmes`() {
            written("le ")
            val session = session()
            session.onStartInput(field, 3, 3)
            session.type("bonjpur")

            editor.moveCursor(session, 2)
            editor.moveCursor(session, 10)
            session.space()

            assertThat(editor.toString()).isEqualTo("le bonjour ")
        }

        @Test
        fun `au clavier normal, un détour par un autre mot garde les positions comme avant`() {
            written("le ")
            val session = session()
            session.onStartInput(field, 3, 3)
            session.typeNormal("bonjpur", at = 4, dx = 0.6)

            editor.moveCursor(session, 2)
            editor.moveCursor(session, 10)
            session.space()

            assertThat(editor.toString()).isEqualTo("le bonjpur ")
        }

        @Test
        fun `un mot supprimé d'un geste ne prête pas ses positions au même mot déjà écrit`() {
            written("bonjpur ")
            val session = session()
            session.onStartInput(field, 8, 8)
            session.type("bonjpur")

            session.onDeleteWord()
            editor.deliver(session)
            session.backspace()
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }

        @Test
        fun `un changement de champ fait oublier les positions`() {
            val session = session()
            session.type("bonjp")

            session.onStartInput(field, 5, 5)
            session.type("ur")
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }

        @Test
        fun `revenir sur un mot après avoir déplacé le curseur ne retrouve pas ses positions`() {
            val session = session()
            session.type("bonjpur")

            editor.moveCursor(session, 0)
            editor.moveCursor(session, 7)
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }

        @Test
        fun `un champ redémarré sur un mot ne garde pas ses positions`() {
            val session = session()
            session.type("bonjpur")

            editor.finishComposingText()
            session.onStartInput(field, 7, 7)
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }

        @Test
        fun `sans la correction en mode extrême, le moteur décide comme avant`() {
            val session = session(NoisyConfig(extreme = false))

            session.type("bonjpur")
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une lettre sans position au milieu d'un mot garde la disposition des autres frappes`() {
            val session = session()
            session.type("bonj")

            session.onLetter("o")
            editor.deliver(session)

            assertThat(session.tapsSurface).isSameAs(alphabetic.cells.layout)
        }

        @Test
        fun `un champ dont le texte n'est pas lu ne garde aucune disposition`() {
            val session = session()
            val type = C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_PASSWORD
            session.onStartInput(SessionField(InputProfileResolver.resolve(type, 0, null), EnterBehavior.EnterKey), 0, 0)

            session.type("bon")

            assertThat(session.tapsSurface).isNull()
        }

        @Test
        fun `un mot sans position après un mot du mode extrême ne garde pas sa disposition`() {
            val session = session()
            session.type("bonjour")
            assertThat(session.tapsSurface).isSameAs(alphabetic.cells.layout)
            session.space()
            assertThat(session.tapsSurface).`as`("oubliée dès la fin du mot").isNull()

            session.onLetter("a")
            editor.deliver(session)

            assertThat(session.tapsSurface).isNull()
        }

        @Test
        fun `un changement de disposition au milieu d'un mot oublie les positions précédentes`() {
            val session = session()
            session.type("bonjp", "bonjo")

            session.type("ur", board = classic)
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjpur ")
        }

        @Test
        fun `un retour au clavier normal au milieu d'un mot oublie les positions extrêmes`() {
            val session = session()
            session.type("bonjp", "bonjo")

            for (letter in "ur") {
                session.onLetter(letter.toString(), false, TapOffset(0.0, 0.0))
                editor.deliver(session)
            }
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjpur ")
        }

        @Test
        fun `une lettre sans position dans un mot du mode extrême garde celles des autres`() {
            val session = session()
            session.type("bonjpu", "bonjou")

            session.onLetter("r", false, null)
            editor.deliver(session)
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }

        @Test
        fun `au clavier normal, le modèle spatial appris est celui qui juge`() {
            val data = LearnedData()
            repeat(200) { data.spatial.stage('o', 0.3, 0.0, PredictionSettings()) }
            data.spatial.confirm()

            val decisive = (-70..30).map { it / 100.0 }.filter { dx ->
                listOf(null, SessionLearning(data)).map { learning ->
                    written("")
                    val session = session(learning = learning)
                    session.typeNormal("bonjpur", at = 4, dx = dx)
                    session.space()
                    editor.toString() == "bonjour "
                } == listOf(false, true)
            }

            assertThat(decisive).isNotEmpty()
        }

        @Test
        fun `réglé pour corriger seul, le décodeur répare deux lettres redistribuées`() {
            val session = session(NoisyConfig(extremeSoloThreshold = 0.999999))

            session.type("bpnjpur", "bonjour")
            session.space()

            assertThat(editor.toString()).isEqualTo("bonjour ")
        }
    }
}
