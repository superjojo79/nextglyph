package nextglyph.engine.training.game

import nextglyph.engine.lexicon.SpellingVariants
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class DictationSessionTest {

    private var now = 1000L

    private fun item(word: String, typed: String = word) = DictationItem(1, "Le $word.", 3, word, typed)

    private fun session(vararg items: DictationItem) =
        DictationSession(if (items.isEmpty()) listOf(item("chat"), item("fête", "fete")) else items.toList()) { now }

    /** Tape [text] lettre par lettre, sans valider. */
    private fun DictationSession.enter(text: String) = text.indices.forEach { type(text.substring(0, it + 1)) }

    private fun DictationSession.answer(text: String): DictationAnswer {
        enter(text)
        check(submit())
        return answers.last()
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `un mot juste et immediat vaut deux cents points`() {
            val session = session()
            session.heard(0)

            val answer = session.answer("chat")

            assertThat(answer.verdict).isEqualTo(DictationVerdict.EXACT)
            assertThat(answer.points).isEqualTo(200)
            assertThat(answer.typed).isEqualTo("chat")
            assertThat(answer.correct).isTrue()
            assertThat(session.score).isEqualTo(200)
            assertThat(session.index).isEqualTo(1)
            assertThat(session.input).isEmpty()
            assertThat(session.heard).isFalse()
        }

        @Test
        fun `la seance expose ses mots, son etat et ses mots justes`() {
            val items = listOf(item("chat"), item("fête", "fete"), item("chat"), item("chat"))
            val session = DictationSession(items) { now }
            assertThat(session.items).isEqualTo(items)
            assertThat(session.paused).isFalse()
            session.pause()
            session.resume()
            assertThat(session.paused).isFalse()
            session.heard(0)
            assertThat(session.heard).isTrue()

            session.answer("chat")
            session.heard(1)
            val accents = session.answer("fete")
            session.answer("chien")
            session.skip()

            assertThat(accents.verdict).isEqualTo(DictationVerdict.ACCENTS)
            assertThat(accents.points).isEqualTo(200)
            assertThat(accents.correct).isTrue()
            assertThat(session.correct).isEqualTo(2)
            assertThat(session.score).isEqualTo(400)
        }

        @Test
        fun `reprendre sans pause ne relance pas le chronometre`() {
            val session = session()
            session.heard(0)
            now += 3100
            session.resume()

            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `en anglais les graphies americaine et britannique valent`() {
            val table = SpellingVariants.parse(
                sequenceOf(
                    "apologized\tapologised",
                    "neighbors\tneighbours",
                    "math\tmaths",
                    "favorite\tfavourite",
                    "gray\tgrey",
                ),
            )
            // Le corpus mêle les deux : la phrase peut porter l'une ou l'autre.
            val pairs = listOf(
                "apologized" to "apologised",
                "neighbors" to "neighbours",
                "math" to "maths",
                "favorite" to "favourite",
                "grey" to "gray",
            )
            val session = DictationSession(pairs.flatMap { (word, _) -> listOf(item(word), item(word)) }, table) { now }

            val answers = pairs.flatMap { (word, other) -> listOf(session.answer(other), session.answer(word)) }

            assertThat(answers).allMatch { it.verdict == DictationVerdict.EXACT }
        }

        @Test
        fun `une espace valide le mot`() {
            val session = session()
            session.enter("chat")

            assertThat(session.type("chat ")).isEqualTo(DictationTyped.ANSWERED)
            assertThat(session.index).isEqualTo(1)
            assertThat(session.correct).isEqualTo(1)
        }

        @Test
        fun `sans accent le mot est accepte et signale`() {
            val session = session(item("fête", "fete"), item("fête", "fete"), item("cœur", "coeur"))

            assertThat(session.answer("fete").verdict).isEqualTo(DictationVerdict.ACCENTS)
            assertThat(session.answer("Fête").verdict).isEqualTo(DictationVerdict.EXACT)
            assertThat(session.answer("coeur").verdict).isEqualTo(DictationVerdict.ACCENTS)
            assertThat(session.correct).isEqualTo(3)
            assertThat(session.over).isTrue()
            assertThat(session.current).isNull()
        }

        @Test
        fun `la rapidite se compte a partir du debut du mot`() {
            val session = session()
            now += 60_000
            session.wordStarted(0)
            now += 3100

            // Quatre lettres : 6200 ms pour le bonus, la moitié est écoulée.
            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `reecouter ne remet pas le chronometre a zero`() {
            val session = session()
            session.heard(0)
            now += 3100
            session.heard(0)

            assertThat(session.answer("chat").points).isEqualTo(150)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une faute ne rapporte rien et garde ce qui a ete ecrit`() {
            val session = session()

            val answer = session.answer("chta")

            assertThat(answer.verdict).isEqualTo(DictationVerdict.WRONG)
            assertThat(answer.points).isZero()
            assertThat(answer.typed).isEqualTo("chta")
            assertThat(answer.correct).isFalse()
        }

        @Test
        fun `sans table ou hors de la table, seule la graphie de la phrase vaut`() {
            val table = SpellingVariants.parse(sequenceOf("color\tcolour"))
            val without = session(item("color"))
            val with = DictationSession(listOf(item("color"), item("color"))) { now }
            val other = DictationSession(listOf(item("color")), table) { now }

            assertThat(without.answer("colour").verdict).isEqualTo(DictationVerdict.WRONG)
            assertThat(with.answer("colour").verdict).isEqualTo(DictationVerdict.WRONG)
            assertThat(other.answer("colors").verdict).isEqualTo(DictationVerdict.WRONG)
        }

        @Test
        fun `passer ne rapporte rien`() {
            val session = session()
            session.enter("ch")

            assertThat(session.skip()).isTrue()
            assertThat(session.answers.last().verdict).isEqualTo(DictationVerdict.SKIPPED)
            assertThat(session.answers.last().typed).isEmpty()
            assertThat(session.answers.last().correct).isFalse()
            assertThat(session.score).isZero()
        }

        @Test
        fun `deux lettres d'un coup sont refusees`() {
            val session = session()

            assertThat(session.type("ch")).isEqualTo(DictationTyped.BULK)
            assertThat(session.input).isEmpty()
            session.enter("ch")
            assertThat(session.type("chat")).isEqualTo(DictationTyped.BULK)
        }

        @Test
        fun `une saisie vide ne valide rien`() {
            val session = session()

            assertThat(session.submit()).isFalse()
            assertThat(session.type(" ")).isEqualTo(DictationTyped.NOTHING)
            assertThat(session.submit()).isFalse()
            assertThat(session.index).isZero()
        }

        @Test
        fun `en pause rien ne compte`() {
            val session = session()
            session.enter("chat")
            session.pause()

            assertThat(session.submit()).isFalse()
            assertThat(session.skip()).isFalse()
            assertThat(session.type("chats")).isEqualTo(DictationTyped.IGNORED)
            assertThat(session.paused).isTrue()
        }

        @Test
        fun `apres le dernier mot rien ne compte`() {
            val session = session(item("chat"))
            session.answer("chat")

            session.heard(1)

            assertThat(session.submit()).isFalse()
            assertThat(session.skip()).isFalse()
            assertThat(session.type("a")).isEqualTo(DictationTyped.IGNORED)
            assertThat(session.heard).isFalse()
        }

        @Test
        fun `une seance sans mot est refusee`() {
            assertThatThrownBy { DictationSession(emptyList()) { 0 } }.hasMessageContaining("Aucun mot")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `le temps de pause ne compte pas`() {
            val session = session()
            session.heard(0)
            now += 1000
            session.pause()
            session.pause()
            now += 100_000
            session.resume()
            session.resume()
            now += 2100

            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `un mot fini d'etre dit pendant la pause part a la reprise`() {
            val session = session()
            session.pause()
            session.heard(0)
            now += 100_000
            session.resume()
            now += 3100

            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `un mot jamais dit n'a pas de bonus de rapidite`() {
            val session = session()
            now += 100_000
            session.pause()
            session.resume()

            assertThat(session.answer("chat").points).isEqualTo(100)
        }

        @Test
        fun `une reponse avant tout son reste a cent points meme apres une coupure`() {
            val session = session()
            session.interrupted(0)

            assertThat(session.answer("chat").points).isEqualTo(100)
        }

        @Test
        fun `du debut du mot a la fin de la voix, le bonus baisse sans saut`() {
            val points = listOf(0L, 699L, 700L, 701L).map { delay ->
                val session = session()
                session.wordStarted(0)
                val start = now
                now = start + minOf(delay, 700L)
                if (delay >= 700L) session.heard(0)
                now = start + delay
                session.answer("chat").points
            }

            assertThat(points).containsExactly(200, 188, 188, 188)
        }

        @Test
        fun `sans signal de debut, la fin de la voix fait partir le chronometre`() {
            val session = session()
            now += 10_000
            session.heard(0)
            now += 3100

            assertThat(session.heard).isTrue()
            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `repondre pendant la phrase se chronometre depuis le debut du mot`() {
            val session = session()
            session.wordStarted(0)
            now += 3100

            assertThat(session.heard).isFalse()
            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `il n'y a jamais deux departs, et reecouter ne rend pas de temps`() {
            val session = session(item("chat"), item("chat"))
            // Début du mot, sa fin, écoute coupée, nouvelle écoute et fin de la phrase.
            session.wordStarted(0)
            now += 600
            session.wordStarted(0)
            now += 1000
            session.interrupted(0)
            session.wordStarted(0)
            now += 1500
            session.heard(0)

            assertThat(session.answer("chat").points).isEqualTo(150)
            now += 100_000
            session.wordStarted(1)
            assertThat(session.answer("chat").points).isEqualTo(200)
        }

        @Test
        fun `une ecoute coupee avant le son compte le temps jusqu'au mot`() {
            val session = session()
            session.interrupted(0)
            now += 1600
            session.wordStarted(0)
            now += 1500

            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `au retour le chronometre attend que la voix reprenne le mot`() {
            val session = session()
            session.wordStarted(0)
            now += 1000
            session.pause()
            now += 50_000
            // Appelée à la reprise et au retour du focus.
            session.resume(awaitVoice = true)
            session.resume(awaitVoice = true)
            now += 20_000
            session.wordStarted(0)
            now += 2100

            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `des sorties repetees gardent le temps deja compte`() {
            val session = session()
            session.wordStarted(0)
            now += 1000
            repeat(2) {
                session.pause()
                now += 50_000
                session.resume(awaitVoice = true)
                now += 5000
                // Sortie avant que la voix ne reprenne : rien n'est ajouté, rien n'est perdu.
                session.pause()
                session.resume(awaitVoice = true)
                session.wordStarted(0)
                now += 1000
            }
            now += 100

            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `un mot deja entendu en entier ne fait pas attendre la voix`() {
            val session = session()
            session.heard(0)
            session.pause()
            session.resume(awaitVoice = true)
            now += 3100

            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `une voix qui ne reprendra pas ou un volume nul relance le chronometre`() {
            val failed = session()
            val muted = session()
            listOf(failed, muted).forEach {
                it.wordStarted(0)
                it.pause()
                // En pause, l'échec de la voix ne relance rien.
                it.stopWaiting()
            }
            now += 50_000
            failed.resume(awaitVoice = true)
            muted.resume(awaitVoice = true)
            failed.stopWaiting()
            muted.wordStarted(0, audible = false)
            now += 3100

            assertThat(failed.answer("chat").points).isEqualTo(150)
            assertThat(muted.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `ecrire sans attendre la voix relance le chronometre`() {
            val session = session()
            session.wordStarted(0)
            session.pause()
            session.resume(awaitVoice = true)
            now += 5000
            session.type("c")
            now += 3100

            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `a volume nul le mot n'est pas entendu et le chronometre ne part pas`() {
            val session = session()
            session.wordStarted(0, audible = false)
            session.interrupted(0, audible = false)
            session.heard(0, audible = false)
            assertThat(session.heard).isFalse()
            now += 60_000
            session.stopWaiting()
            session.pause()
            session.resume()
            now += 60_000
            session.heard(0)
            now += 3100

            assertThat(session.answer("chat").points).isEqualTo(150)
        }

        @Test
        fun `le chronometre d'un mot passe ne sert pas au suivant`() {
            val session = session(item("chat"), item("chat"))
            session.wordStarted(0)
            session.skip()
            session.wordStarted(0)
            session.interrupted(0)
            session.stopWaiting()
            session.pause()
            session.resume()
            now += 100_000

            assertThat(session.answer("chat").points).isEqualTo(100)
            session.wordStarted(2)
            session.interrupted(2)
            session.stopWaiting()
            assertThat(session.over).isTrue()
        }

        @Test
        fun `le bonus s'annule au bout du delai et ne devient pas negatif`() {
            val session = session(item("chat"), item("chat"), item("chat"))
            session.heard(0)
            now += 6200
            assertThat(session.answer("chat").points).isEqualTo(100)
            session.heard(1)
            now += 90_000
            assertThat(session.answer("chat").points).isEqualTo(100)
            session.heard(2)
            now += 62
            assertThat(session.answer("chat").points).isEqualTo(199)
        }

        @Test
        fun `la fin d'un autre mot est ignoree`() {
            val session = session()

            session.heard(1)

            assertThat(session.heard).isFalse()
        }

        @Test
        fun `effacer puis retaper ne compte pas comme un bloc`() {
            val session = session()
            session.enter("cha")

            assertThat(session.type("ch")).isEqualTo(DictationTyped.NOTHING)
            assertThat(session.type("")).isEqualTo(DictationTyped.NOTHING)
            assertThat(session.type("c")).isEqualTo(DictationTyped.NOTHING)
            assertThat(session.input).isEqualTo("c")
        }

        @Test
        fun `une forme decomposee est la meme orthographe`() {
            val session = session(item("fête", "fete"))

            assertThat(session.answer("fe\u0302te").verdict).isEqualTo(DictationVerdict.EXACT)
        }
    }
}
