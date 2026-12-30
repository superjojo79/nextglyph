package nextglyph.engine.training

import nextglyph.engine.extreme.ExtremeCells
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.extreme.ExtremeTapInfo
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class SentenceAttemptTest {

    private var now = 1_000L
    private val cells = KeyCells(KeyboardGeometry.compute(KeyboardLayouts.AZERTY, 360f, 52f))

    private fun attempt(expected: String = "Salut, toi !") = SentenceAttempt(expected) { now }

    private fun tap(letter: Char) = TrainingTap.normal(cells, 0f, 0f, letter)

    /** Ajoute les caractères de [added] un à un, 100 ms chacun. */
    private fun SentenceAttempt.type(added: String) {
        for (c in added) {
            onText(text + c)
            now += 100
        }
    }

    private fun SentenceAttempt.erase(count: Int = 1) {
        repeat(count) {
            onText(text.dropLast(1))
            now += 100
        }
    }

    /** Tape [added] avec une frappe par lettre, et rend ces frappes. */
    private fun SentenceAttempt.tapAndType(added: String): List<TrainingTap?> = added.map { c ->
        val tap = if (c in 'a'..'z') tap(c) else null
        tap?.let { onTap(it) }
        type(c.toString())
        tap
    }

    private fun AttemptOutcome.attemptsOf(letter: Char) = letterAttempts[letter - 'a']

    private fun AttemptOutcome.missesOf(letter: Char) = letterMisses[letter - 'a']

    @Nested
    inner class HappyPath {
        @Test
        fun `une phrase recopiée sans faute est mesurée de la première frappe à la dernière`() {
            val attempt = attempt()
            attempt.type("salut toi")

            val outcome = attempt.finish()!!

            assertThat(outcome.typedChars).isEqualTo(9)
            assertThat(outcome.durationMs).isEqualTo(800)
            assertThat(outcome.errors).isZero()
            assertThat(outcome.comparedChars).isEqualTo(9)
            assertThat(outcome.attemptsOf('t')).isEqualTo(2)
            assertThat(outcome.attemptsOf('s')).isEqualTo(1)
            assertThat(outcome.letterMisses.sum()).isZero()
            assertThat(outcome.words.map { it.expected }).containsExactly("salut", "toi")
        }

        @Test
        fun `chaque lettre garde la frappe qui l'a produite`() {
            val attempt = attempt("sol")
            val taps = "sol".map { tap(it) }
            for ((i, c) in "sol".withIndex()) {
                attempt.onTap(taps[i])
                attempt.type(c.toString())
            }

            assertThat(attempt.finish()!!.words.single().taps).containsExactlyElementsOf(taps)
        }

        @Test
        fun `chaque mot retrouve ses propres frappes`() {
            val attempt = attempt("un ami sage")
            val taps = attempt.tapAndType("un ami sage")

            val words = attempt.finish()!!.words

            assertThat(words.map { it.expected }).containsExactly("un", "ami", "sage")
            assertThat(words[1].taps).containsExactlyElementsOf(taps.subList(3, 6))
            assertThat(words[2].taps).containsExactlyElementsOf(taps.subList(7, 11))
        }

        @Test
        fun `une majuscule ou un accent ne sont pas des erreurs`() {
            val attempt = attempt("été")
            attempt.type("Ete")

            assertThat(attempt.finish()!!.errors).isZero()
        }

        @Test
        fun `une frappe du mode extrême garde ses cases et son caractère informatif`() {
            val geometry = KeyboardGeometry.compute(ExtremeLayouts.of(ExtremeLayoutKind.CLASSIC, LayoutKind.AZERTY), 360f, 38f, 0f)
            val extreme = ExtremeCells(geometry)

            val tap = TrainingTap.extreme(ExtremeTapInfo(extreme, 3f, 4f, 'e', informative = false))

            assertThat(tap.cells).isSameAs(extreme)
            assertThat(tap.x).isEqualTo(3f)
            assertThat(tap.y).isEqualTo(4f)
            assertThat(tap.decoded).isEqualTo('e')
            assertThat(tap.informative).isFalse()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un texte inséré en bloc invalide la phrase, sans vitesse ni calibration`() {
            val pasted = attempt()
            pasted.onText("salut toi")
            val completed = attempt()
            completed.type("sa")
            completed.onText("salut")
            completed.type(" toi")
            val replaced = attempt()
            replaced.type("salut toi")
            replaced.onText("sel toi")
            replaced.onText("salut toi")

            for (attempt in listOf(pasted, completed, replaced)) {
                assertThat(attempt.bulkInserted).isTrue()
                assertThat(attempt.finish()).isNull()
            }
        }

        @Test
        fun `de la ponctuation ou des espaces répétées n'ajoutent pas de caractères tapés`() {
            val padded = attempt("Bonjour tout le monde.")
            padded.type("Bonjour" + ",".repeat(60) + " tout le monde")
            val spaced = attempt("Bonjour tout le monde.")
            spaced.type("Bonjour      tout le monde.....")
            val faithful = attempt("Bonjour tout le monde.")
            faithful.type("Bonjour, tout le monde.")

            assertThat(padded.finish()!!.errors).isZero()
            assertThat(padded.finish()!!.typedChars).isEqualTo(22)
            assertThat(spaced.finish()!!.typedChars).isEqualTo(22)
            // Une virgule de plus que la phrase : elle n'est pas comptée non plus.
            assertThat(faithful.finish()!!.typedChars).isEqualTo(22)
        }

        @Test
        fun `une faute laissée dans le texte est comptée contre la lettre attendue`() {
            val attempt = attempt()
            attempt.type("salit toi")

            val outcome = attempt.finish()!!

            assertThat(outcome.errors).isEqualTo(1)
            assertThat(outcome.missesOf('u')).isEqualTo(1)
            assertThat(outcome.attemptsOf('u')).isEqualTo(1)
            assertThat(outcome.attemptsOf('i')).isEqualTo(1)
        }

        @Test
        fun `une faute corrigée compte aussi`() {
            val attempt = attempt()
            attempt.type("sam")
            attempt.erase()
            attempt.type("lut toi")

            val outcome = attempt.finish()!!

            assertThat(outcome.errors).isEqualTo(1)
            assertThat(outcome.comparedChars).isEqualTo(10)
            assertThat(outcome.attemptsOf('l')).isEqualTo(2)
            assertThat(outcome.missesOf('l')).isEqualTo(1)
        }

        @Test
        fun `des omissions réparées au curseur ne comptent chacune qu'une fois`() {
            val attempt = attempt("bonjour tout le monde entier")
            attempt.type("bonour tut le mnde entir")
            assertThat(attempt.finish()!!.errors).isEqualTo(4)

            val repairs = listOf(
                "bonjour tut le mnde entir",
                "bonjour tout le mnde entir",
                "bonjour tout le monde entir",
                "bonjour tout le monde entier",
            )
            for (text in repairs) {
                attempt.onText(text)
                assertThat(attempt.finish()!!.errors).isEqualTo(4)
            }
            assertThat(attempt.finish()!!.missesOf('j')).isEqualTo(1)
            assertThat(attempt.finish()!!.missesOf('o')).isEqualTo(2)
        }

        @Test
        fun `une lettre oubliée puis rattrapée est comptée`() {
            val attempt = attempt()
            attempt.type("sl")
            attempt.erase()
            attempt.type("alut toi")

            val outcome = attempt.finish()!!

            assertThat(outcome.errors).isEqualTo(1)
            assertThat(outcome.missesOf('a')).isEqualTo(1)
        }

        @Test
        fun `un mot fautif de la bonne longueur sert à la calibration sous le mot attendu`() {
            val attempt = attempt("salut")
            val taps = attempt.tapAndType("salit")

            val word = attempt.finish()!!.words.single()

            assertThat(word.expected).isEqualTo("salut")
            assertThat(word.taps).containsExactlyElementsOf(taps)
        }

        @Test
        fun `un mot seul ou entouré de mots en trop est rapproché du bon mot attendu`() {
            val alone = attempt("le chat dort")
            alone.type("chat")
            val surrounded = attempt("chat")
            surrounded.type("oui non chat")
            val trailing = attempt("chat")
            trailing.type("chat oui non")

            for (attempt in listOf(alone, surrounded, trailing)) {
                assertThat(attempt.finish()!!.words.map { it.expected }).containsExactly("chat")
            }
        }

        @Test
        fun `une lettre en trop à la fin, effacée, est une erreur sans lettre manquée`() {
            val attempt = attempt("sol")
            attempt.type("solx")
            attempt.erase()

            val outcome = attempt.finish()!!

            assertThat(outcome.errors).isEqualTo(1)
            assertThat(outcome.comparedChars).isEqualTo(4)
            assertThat(outcome.letterMisses.sum()).isZero()
        }

        @Test
        fun `les premières et dernières lettres de l'alphabet sont comptées, corrigées ou non`() {
            val corrected = attempt("az 9 a")
            // « q » pour « a », « b » pour « z », « x » pour l'espace, « 8 » pour « 9 » : chacun effacé.
            for ((wrong, right) in listOf("q" to "a", "b" to "z", "x" to " ", "8" to "9")) {
                corrected.type(wrong)
                corrected.erase()
                corrected.type(right)
            }
            corrected.type(" a")
            val left = attempt("az 9")
            left.type("qb 8")

            val fixed = corrected.finish()!!
            assertThat(fixed.errors).isEqualTo(4)
            assertThat(fixed.missesOf('a')).isEqualTo(1)
            assertThat(fixed.missesOf('z')).isEqualTo(1)
            assertThat(fixed.letterMisses.sum()).isEqualTo(2)
            assertThat(fixed.attemptsOf('a')).isEqualTo(3)
            assertThat(fixed.attemptsOf('z')).isEqualTo(2)
            assertThat(fixed.letterAttempts.sum()).isEqualTo(5)
            val remaining = left.finish()!!
            assertThat(remaining.missesOf('a')).isEqualTo(1)
            assertThat(remaining.missesOf('z')).isEqualTo(1)
            assertThat(remaining.letterAttempts.sum()).isEqualTo(2)
        }

        @Test
        fun `un mot de longueur différente ne sert pas à la calibration`() {
            val attempt = attempt()
            attempt.type("salu toi")

            assertThat(attempt.finish()!!.words.map { it.expected }).containsExactly("toi")
        }

        @Test
        fun `un mot sauté ou ajouté ne décale pas les autres`() {
            val skipped = attempt("un deux trois")
            skipped.type("un trois")
            val added = attempt("un trois")
            added.type("un deux trois")

            assertThat(skipped.finish()!!.words.map { it.expected }).containsExactly("un", "trois")
            assertThat(added.finish()!!.words.map { it.expected }).containsExactly("un", "trois")
        }

        @Test
        fun `rien de tapé ne donne aucune mesure`() {
            val untouched = attempt()
            val punctuation = attempt()
            punctuation.type("?!")
            val tapOnly = attempt()
            tapOnly.onTap(tap('s'))

            assertThat(untouched.finish()).isNull()
            assertThat(punctuation.finish()).isNull()
            assertThat(tapOnly.finish()).isNull()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une lettre, une ligature ou une ponctuation à la fois ne sont pas un bloc`() {
            val attempt = attempt("le coeur, oui")
            attempt.type("le c")
            attempt.onText("le cœ")
            attempt.type("ur ")
            // Double espace : « . » remplace l'espace ; une lettre glissée au milieu reste une seule lettre.
            attempt.onText("le cœur. ")
            attempt.onText("le cœur, ")
            attempt.type("ou")
            attempt.onText("le cœur,  ou")
            attempt.onText("le cœur,  oui")

            assertThat(attempt.bulkInserted).isFalse()
            assertThat(attempt.finish()).isNotNull()
        }

        @Test
        fun `effacer un mot entier d'un coup n'est pas un bloc`() {
            val attempt = attempt()
            attempt.type("salut toi")
            attempt.onText("salut ")
            attempt.type("toi")

            assertThat(attempt.bulkInserted).isFalse()
        }

        @Test
        fun `effacer une lettre juste n'est pas une erreur`() {
            val attempt = attempt()
            attempt.type("sal")
            attempt.erase(2)
            attempt.type("alut toi")

            assertThat(attempt.finish()!!.errors).isZero()
        }

        @Test
        fun `effacer une lettre juste au milieu puis la retaper n'est pas une erreur`() {
            val attempt = attempt()
            attempt.type("salut toi")
            attempt.onText("slut toi")
            attempt.onText("salut toi")

            assertThat(attempt.finish()!!.errors).isZero()
            assertThat(attempt.finish()!!.letterMisses.sum()).isZero()
        }

        @Test
        fun `remonter effacer une faute en emportant une lettre juste compte une seule erreur`() {
            val attempt = attempt("bonjour")
            attempt.type("bonjxour")
            // Curseur après le « x » : le « x » et le « j » sont effacés, le « j » retapé.
            attempt.onText("bonxour")
            attempt.onText("bonour")
            attempt.onText("bonjour")

            assertThat(attempt.finish()!!.errors).isEqualTo(1)
        }

        @Test
        fun `une retouche au milieu garde les frappes des lettres qui suivent`() {
            val attempt = attempt("sol")
            val s = tap('s')
            val l = tap('l')
            val o = tap('o')
            attempt.onTap(s)
            attempt.type("s")
            attempt.onTap(l)
            attempt.type("l")
            attempt.onTap(o)
            attempt.onText("sol")

            assertThat(attempt.finish()!!.words.single().taps).containsExactly(s, o, l)
        }

        @Test
        fun `une lettre remplacée, effacée ou ajoutée au milieu garde les frappes des autres`() {
            val replaced = attempt("sol")
            val first = replaced.tapAndType("sal")
            val o = tap('o')
            replaced.onTap(o)
            replaced.onText("sol")
            val erased = attempt("sol")
            val kept = erased.tapAndType("sool")
            erased.onText("sol")
            val inserted = attempt("sol")
            val around = inserted.tapAndType("sl")
            val middle = tap('o')
            inserted.onTap(middle)
            inserted.onText("sol")

            assertThat(replaced.finish()!!.words.single().taps).containsExactly(first[0], o, first[2])
            assertThat(erased.finish()!!.words.single().taps).containsExactly(kept[0], kept[1], kept[3])
            assertThat(inserted.finish()!!.words.single().taps).containsExactly(around[0], middle, around[1])
        }

        @Test
        fun `un texte recomposé à l'identique n'est pas une correction`() {
            val attempt = attempt()
            attempt.type("sam")
            attempt.onText("Sam")

            assertThat(attempt.finish()!!.comparedChars).isEqualTo(9)
        }

        @Test
        fun `le chronomètre part à la première frappe, pas avant`() {
            val attempt = attempt()
            now += 5_000
            attempt.onText("")
            assertThat(attempt.started).isFalse()

            attempt.onTap(tap('s'))
            assertThat(attempt.started).isTrue()
            now += 70
            attempt.onText("s")

            assertThat(attempt.finish()!!.durationMs).isEqualTo(70)
        }

        @Test
        fun `une frappe sans effet est oubliée et une lettre sans frappe n'en a pas`() {
            val attempt = attempt("sa")
            val s = tap('s')
            attempt.onTap(tap('a'))
            attempt.onTap(s)
            attempt.type("sa")

            assertThat(attempt.finish()!!.words.single().taps).containsExactly(s, null)
        }

        @Test
        fun `une pause ne compte que pour cinq secondes`() {
            val attempt = attempt()
            attempt.type("salut ")
            now += 600_000
            attempt.type("toi")

            assertThat(attempt.finish()!!.durationMs).isEqualTo(5 * 100 + 5_000 + 2 * 100)
        }

        @Test
        fun `les frappes restées sans texte sont bornées`() {
            val attempt = attempt("s")
            val taps = List(33) { tap('s') }
            taps.forEach { attempt.onTap(it) }
            attempt.type("s")

            assertThat(attempt.finish()!!.words.single().taps.single()).isSameAs(taps[1])
        }

        @Test
        fun `les cases du clavier normal ne concernent que les lettres présentes`() {
            val rect = cells.geometry.rows.flatten().first { it.key.label == "a" }

            val offset = cells.offsetOf('a', rect.centerX, rect.centerY + rect.height / 2)!!

            assertThat(offset.dx).isZero()
            assertThat(offset.dy).isEqualTo(0.5)
            assertThat(cells.offsetOf('é', 0f, 0f)).isNull()
            // Une touche qui n'est pas une lettre n'a pas de case, et chaque lettre a la sienne.
            assertThat(cells.offsetOf(',', 0f, 0f)).isNull()
            val p = cells.geometry.rows.flatten().first { it.key.label == "p" }
            assertThat(cells.offsetOf('p', p.centerX, p.centerY)!!.dx).isZero()
        }
    }
}
