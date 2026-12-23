package nextglyph.engine.session

import nextglyph.engine.edit.ShiftState
import nextglyph.engine.glide.GlideRequest
import nextglyph.engine.glide.GlideWord
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.predict.Predictor
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfileResolver
import nextglyph.engine.stats.TypingStats
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class InputSessionGlideTest {

    private val french = listOf(
        "bonjour" to 2000L, "merci" to 1500L, "mer" to 300L, "mari" to 200L, "l'" to 5000L, "ami" to 800L,
        "de" to 9000L, "école" to 500L, "le" to 8000L, "j'" to 3000L, "qu'" to 2000L, "salut" to 700L,
    )
    private val english = listOf("hello" to 1000L, "help" to 500L, "I" to 3000L)

    private fun predictor() = Predictor(
        linkedMapOf(
            "fr" to LexiconSet(LexiconFixtures.lexicon(french, "fr")),
            "en" to LexiconSet(LexiconFixtures.lexicon(english, "en")),
        ),
        KeyboardLayouts.AZERTY,
    )

    private fun field(inputType: Int = C.TYPE_CLASS_TEXT or C.TYPE_TEXT_FLAG_CAP_SENTENCES, imeOptions: Int = 0) =
        SessionField(InputProfileResolver.resolve(inputType, imeOptions, null))

    private val plainField = field(C.TYPE_CLASS_TEXT)

    private inner class Setup(initial: String = "", field: SessionField = plainField, selStart: Int = initial.length, ready: Boolean = true) {
        val editor = FakeEditor(initial).also { it.selStart = selStart }
        val session = InputSession(editor)

        init {
            if (ready) session.setPredictor(predictor(), "fr")
            session.setNextWordModels(mapOf("fr" to NgramFixtures.model(listOf("de l' ami" to 3))))
            session.onStartInput(field, selStart, initial.length)
        }

        val text get() = editor.text.toString()

        fun type(text: String) {
            for (c in text) {
                when {
                    c == ' ' -> session.onSpace()
                    c.isLetter() -> session.onLetter(c.lowercase(), upper = c.isUpperCase())
                    else -> session.onCharacter(c.toString())
                }
                editor.deliver(session)
            }
        }

        fun begin(upStroke: Boolean = false): GlideRequest? = session.beginGlide(upStroke).also { editor.deliver(session) }

        fun glide(vararg keys: String, capital: String? = null) {
            begin()
            give(*keys, capital = capital)
        }

        fun give(vararg keys: String, capital: String? = null) {
            session.onGlide(keys.map(::word), capital)
            editor.deliver(session)
        }

        fun back() {
            session.onBackspace()
            editor.deliver(session)
        }

        fun tap(index: Int) {
            session.onBarItem(index)
            editor.deliver(session)
        }

        val bar get() = session.state.bar.items.map { it?.text }
    }

    private fun word(key: String): GlideWord {
        val elision = if ('\'' in key && !key.endsWith('\'')) key.substringBefore('\'') + "'" else ""
        return GlideWord(key, elision, "fr", 0.0, -5.0, 3)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `insère le premier mot avec une espace automatique et propose les autres`() {
            val s = Setup()

            s.glide("merci", "mer", "mari", "salut")

            assertThat(s.text).isEqualTo("merci ")
            assertThat(s.session.state.bar.mode).isEqualTo(BarMode.WORDS)
            assertThat(s.bar).containsExactly("mer", "merci", "mari")
            assertThat(s.session.state.bar.items.map { it?.highlighted }).containsExactly(false, true, false)
        }

        @Test
        fun `la demande donne le mot précédent et les poids de langue`() {
            val s = Setup("Bonjour ")

            val request = s.begin()!!

            assertThat(request.previous).isEqualTo("bonjour")
            assertThat(request.weights.keys).containsExactly("fr", "en")
            assertThat(request.weights.values.sum()).isEqualTo(1.0)
        }

        @Test
        fun `le mot en cours est validé comme par l'espace`() {
            val s = Setup()
            s.type("ecole")

            val request = s.begin()!!
            s.give("merci")

            assertThat(s.text).isEqualTo("école merci ")
            assertThat(request.previous).isEqualTo("école")
        }

        @Test
        fun `une élision tapée reste collée au mot glissé`() {
            val s = Setup()
            s.type("l'")

            val request = s.begin()!!
            s.give("ami")

            assertThat(request.previous).isEqualTo("l'")
            assertThat(s.text).isEqualTo("l'ami ")
        }

        @Test
        fun `un mot validé en élision par l'espace ne prend pas d'espace`() {
            val s = Setup()
            s.type("qu")

            val request = s.begin()!!
            s.give("ami")

            assertThat(s.text).isEqualTo("qu'ami ")
            assertThat(request.previous).isNull()
        }

        @Test
        fun `une élision tracée avec le mot garde son apostrophe`() {
            val s = Setup()

            s.glide("l'ami")

            assertThat(s.text).isEqualTo("l'ami ")
        }

        @Test
        fun `la majuscule automatique du début de phrase s'applique`() {
            val s = Setup(field = field())

            s.glide("merci", "mer")

            assertThat(s.text).isEqualTo("Merci ")
            assertThat(s.bar).containsExactly("Mer", "Merci", null)
            s.glide("merci")
            assertThat(s.text).isEqualTo("Merci merci ")
        }

        @Test
        fun `la majuscule manuelle sert une fois, le verrouillage dure`() {
            val s = Setup()
            s.session.toggleShift()

            s.glide("merci")
            s.glide("mer")
            s.session.toggleCapsLock()
            s.glide("l'ami")

            assertThat(s.text).isEqualTo("Merci mer L'AMI ")
        }

        @Test
        fun `la forme affichée est restituée comme les suggestions`() {
            val s = Setup()

            s.glide("ecole")

            assertThat(s.text).isEqualTo("école ")
        }

        @Test
        fun `un tap sur le centre accepte et la barre reprend son cours`() {
            val s = Setup()
            s.glide("merci", "mer")

            s.tap(1)

            assertThat(s.text).isEqualTo("merci ")
            assertThat(s.session.state.bar.mode).isEqualTo(BarMode.PUNCTUATION)
        }

        @Test
        fun `glisser vers le haut sur l'espace accepte le mot`() {
            val s = Setup()
            s.glide("merci")

            s.session.onSpaceSwipeUp()

            assertThat(s.text).isEqualTo("merci ")
            assertThat(s.session.state.bar.mode).isEqualTo(BarMode.PUNCTUATION)
        }

        @Test
        fun `un tap sur un autre mot le remplace et observe sa langue depuis l'état d'avant`() {
            val s = Setup()
            val reference = Setup()
            reference.glide("hello")
            s.glide("merci", "hello", "mer")

            s.tap(0)

            assertThat(s.text).isEqualTo("hello ")
            assertThat(s.session.language!!.weights).containsExactly(*reference.session.language!!.weights)
            assertThat(s.session.state.bar.mode).isEqualTo(BarMode.PUNCTUATION)
        }

        @Test
        fun `un tap sur le troisième mot le remplace`() {
            val s = Setup("de ")
            s.glide("merci", "mer", "mari")

            s.tap(2)

            assertThat(s.text).isEqualTo("de mari ")
        }

        @Test
        fun `la lettre d'un trait vers le haut est à droite et remplace le mot`() {
            val s = Setup("salut.")
            s.glide("de", "le", "mer", capital = "a")
            assertThat(s.text).isEqualTo("salut. de ")
            assertThat(s.bar).containsExactly("le", "de", "A")

            s.tap(2)

            assertThat(s.text).isEqualTo("salut.A")
        }

        @Test
        fun `retour arrière juste après efface tout ce qui a été inséré et rétablit la langue`() {
            val s = Setup("salut.")
            val before = s.session.language!!.weights
            s.glide("hello")

            s.back()

            assertThat(s.text).isEqualTo("salut.")
            assertThat(s.session.language!!.weights).containsExactly(*before)
            assertThat(s.session.state.bar.items.map { it?.text }).doesNotContain("hello")
        }

        @Test
        fun `après l'effacement d'un glissement l'espace automatique d'avant est encore absorbée par un signe`() {
            val s = Setup()
            s.type("bonjour ")
            s.glide("merci")

            s.back()
            s.type(",")

            assertThat(s.text).startsWith("bonjour,")
        }

        @Test
        fun `la ponctuation absorbe l'espace automatique et l'espace suit la règle habituelle`() {
            val s = Setup()
            s.glide("merci")
            s.type("!")
            assertThat(s.text.filterNot { it.isWhitespace() }).isEqualTo("merci!")
            assertThat(s.text).doesNotStartWith("merci ")

            val spaced = Setup()
            spaced.glide("merci")
            spaced.type(" ")
            assertThat(spaced.text).isEqualTo("merci. ")
        }

        @Test
        fun `deux glissements se suivent d'une seule espace`() {
            val s = Setup()

            s.glide("merci")
            val request = s.begin()!!
            s.give("salut")

            assertThat(request.previous).isEqualTo("merci")
            assertThat(s.text).isEqualTo("merci salut ")
        }

        @Test
        fun `rien n'est appris ni compté`() {
            val stats = TypingStats({ 0L })
            val s = Setup()
            s.session.stats = stats
            val empty = stats.counters

            s.glide("merci", "mer")
            s.tap(0)
            s.glide("salut")
            s.back()

            assertThat(stats.counters).isEqualTo(empty)
        }

        @Test
        fun `en incognito le glissement marche`() {
            val s = Setup(field = field(C.TYPE_CLASS_TEXT, C.IME_FLAG_NO_PERSONALIZED_LEARNING))

            s.glide("merci")

            assertThat(s.text).isEqualTo("merci ")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `pas de glissement sans prédicteur ni mot en composition`() {
            val without = Setup(ready = false)
            assertThat(without.begin()).isNull()
            without.give("merci")
            assertThat(without.text).isEmpty()

            val others = listOf(
                C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_PASSWORD,
                C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_URI,
                C.TYPE_CLASS_NUMBER,
            )
            for (type in others) {
                val s = Setup(field = field(type))
                assertThat(s.begin()).isNull()
                s.give("merci")
                assertThat(s.text).isEmpty()
            }
        }

        @Test
        fun `un trait vers le haut ne coupe pas un mot en cours`() {
            val s = Setup()
            s.type("mer")

            assertThat(s.begin(upStroke = true)).isNull()

            assertThat(s.text).isEqualTo("mer")
            assertThat(Setup("salut ").begin(upStroke = true)).isNotNull()
        }

        @Test
        fun `un texte changé par l'application avant le retour arrière s'efface normalement`() {
            val s = Setup()
            s.glide("merci")
            s.editor.text.replace(0, 6, "autre ")

            s.back()

            assertThat(s.text).isEqualTo("autre")
        }

        @Test
        fun `un texte changé avant le tap sur un autre mot n'est pas touché`() {
            val s = Setup()
            s.glide("merci", "mer")
            s.editor.text.replace(0, 6, "autre ")

            s.tap(0)

            assertThat(s.text).isEqualTo("autre ")
            assertThat(s.bar).doesNotContain("mer")
        }

        @Test
        fun `le mot n'est pas écrit si le curseur, la sélection ou le champ a changé pendant la lecture`() {
            val changes = listOf<Setup.() -> Unit>(
                { editor.moveCursor(session, 3) },
                { session.onSelectionUpdate(3, 8, -1, -1) },
                { session.onStartInput(plainField, text.length, text.length) },
                { session.onFinishInput() },
            )
            for (change in changes) {
                val s = Setup("un texte ")
                s.begin()
                assertThat(s.session.awaitsGlide).isTrue()

                s.change()

                assertThat(s.session.awaitsGlide).isFalse()
                s.give("merci")
                assertThat(s.text).isEqualTo("un texte ")
            }
        }

        @Test
        fun `un mot n'est écrit qu'une fois, et jamais sans demande`() {
            val s = Setup()
            assertThat(s.session.awaitsGlide).isFalse()
            s.give("merci")
            assertThat(s.text).isEmpty()

            s.glide("merci")
            s.give("salut")

            assertThat(s.text).isEqualTo("merci ")
        }

        @Test
        fun `toute autre action oublie le glissement`() {
            val actions = listOf<Setup.() -> Unit>(
                { type("a") },
                { type(",") },
                { session.onDeleteWord() },
                { session.onEnter() },
                { session.onEmoji("🙂") },
                { editor.moveCursor(session, 0) },
                { session.onStartInput(plainField, text.length, text.length) },
                { session.onFinishInput() },
            )
            for (action in actions) {
                val s = Setup()
                s.glide("merci", "mer")

                s.action()
                s.editor.deliver(s.session)
                // Force un nouvel affichage (la fin de saisie n'en fait pas).
                s.session.toggleShift()

                assertThat(s.bar).doesNotContain("mer")
            }
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `aucun mot ne change rien, et le retour arrière reste celui de la validation`() {
            val s = Setup()
            s.type("ecole")
            s.begin()

            s.give()
            s.back()

            assertThat(s.text).isEqualTo("ecole")
        }

        @Test
        fun `une sélection est remplacée`() {
            val s = Setup("un mot", selStart = 3)

            val request = s.begin()!!
            s.give("merci")

            assertThat(request.previous).isEqualTo("un")
            assertThat(s.text).isEqualTo("un merci ")
        }

        @Test
        fun `une espace précède le mot après une lettre, un chiffre ou un signe fermant`() {
            for (before in listOf("5", "a)", "«x»", "ok…", "non:")) {
                val s = Setup(before, selStart = before.length)
                s.glide("merci")

                assertThat(s.text).isEqualTo("$before merci ")
            }
            for (before in listOf("(", "« ", "l'")) {
                val s = Setup(before)
                s.glide("merci")

                assertThat(s.text).isEqualTo("${before}merci ")
            }
        }

        @Test
        fun `un mot qui finit par une apostrophe n'a pas d'espace`() {
            val s = Setup()

            s.glide("qu'")

            assertThat(s.text).isEqualTo("qu'")
            s.back()
            assertThat(s.text).isEmpty()
        }

        @Test
        fun `au milieu du texte la suite n'est pas touchée`() {
            val s = Setup("de  fin", selStart = 3)
            s.editor.selEnd = 3

            s.session.onStartInput(plainField, 3, 3)
            s.glide("merci", "mer")
            s.tap(0)

            assertThat(s.text).isEqualTo("de mer  fin")
        }

        @Test
        fun `les doublons affichés sont retirés`() {
            val s = Setup()

            s.glide("ecole", "école", "mer")

            assertThat(s.bar).containsExactly("mer", "école", null)
        }

        @Test
        fun `le mot précédent est inconnu en début de champ, après un signe et pour une élision inconnue`() {
            assertThat(Setup().begin()!!.previous).isNull()
            assertThat(Setup("bonjour, ").begin()!!.previous).isNull()
            assertThat(Setup("bonjour.").begin()!!.previous).isNull()
            assertThat(Setup("d'").begin()!!.previous).isNull()
            assertThat(Setup("x'").begin()!!.previous).isNull()
            assertThat(Setup("De l’").begin()!!.previous).isEqualTo("l'")
        }

        @Test
        fun `le verrouillage reste après le glissement, pas la majuscule unique`() {
            val s = Setup()
            s.session.toggleCapsLock()

            s.glide("mer")

            assertThat(s.session.state.shift).isEqualTo(ShiftState.LOCKED)
        }
    }
}
