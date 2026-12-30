package nextglyph.engine.training.game

import nextglyph.engine.training.TrainingSentence
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.random.Random

class DictationWordsTest {

    private fun words(text: String, language: String = "fr") =
        DictationWords.candidates(TrainingSentence(1, text), language).map { it.word }

    private fun sentences(count: Int) = (0 until count).map {
        TrainingSentence(it + 1L, "Le petit mot${'a' + it % 26}${'a' + it / 26} arrive.")
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le mot garde sa place dans la phrase et se dit avant et apres elle`() {
            val item = DictationWords.candidates(TrainingSentence(7, "Le chat dort."), "fr").first()

            assertThat(item.sentenceId).isEqualTo(7)
            assertThat(item.start).isEqualTo(3)
            assertThat(item.word).isEqualTo("chat")
            assertThat(item.typed).isEqualTo("chat")
            assertThat(item.before).isEqualTo("Le ")
            assertThat(item.after).isEqualTo(" dort.")
            assertThat(item.spoken).containsExactly("chat", "Le chat dort.", "chat")
        }

        @Test
        fun `les accents et les ligatures sont gardes a l'ecran et replies pour la frappe`() {
            val items = DictationWords.candidates(TrainingSentence(1, "Une élève réjouit sa sœur."), "fr")

            assertThat(items.map { it.word }).containsExactly("élève", "réjouit", "sœur")
            assertThat(items.map { it.typed }).containsExactly("eleve", "rejouit", "soeur")
        }

        @Test
        fun `une seance prend dix mots differents de dix phrases`() {
            val drawn = DictationWords.draw(sentences(30), "fr", Random(3))

            assertThat(drawn).hasSize(DictationWords.SESSION_SIZE)
            assertThat(drawn.map { it.typed }).doesNotHaveDuplicates()
            assertThat(drawn.map { it.sentenceId }).doesNotHaveDuplicates()
        }

        @Test
        fun `la graine fixe le tirage`() {
            val first = DictationWords.draw(sentences(30), "fr", Random(9))

            assertThat(DictationWords.draw(sentences(30), "fr", Random(9))).isEqualTo(first)
            assertThat(DictationWords.draw(sentences(30), "fr", Random(10))).isNotEqualTo(first)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `les homophones de vers ne sont pas dictes`() {
            assertThat(words("Il marche vers le verre vert.")).containsExactly("marche")
        }

        @Test
        fun `un mot dont la graphie reste indecise n'est pas dicte`() {
            fun dictated(id: Long, text: String, language: String = "fr") =
                DictationWords.candidates(TrainingSentence(id, text), language).map { it.word }

            assertThat(dictated(3459, "Tu m'as trouvée où personne ne cherchait.")).contains("personne").doesNotContain("trouvée")
            assertThat(dictated(3177, "Quand je me suis réveillé j'étais triste.")).contains("triste").doesNotContain("réveillé")
            assertThat(dictated(829656, "Quelqu'un m'a cafté.")).doesNotContain("cafté")
            assertThat(dictated(3300, "J'ai appris à vivre sans elle.")).contains("vivre").doesNotContain("elle")
            assertThat(dictated(12752851, "Ses amis le blackboulent du groupe sans explication."))
                .contains("groupe").doesNotContain("explication")
            // Le mot reste dictable dans une autre phrase, et sous le même numéro dans une autre langue.
            assertThat(dictated(1, "Tu l'as trouvée hier.")).contains("trouvée")
            assertThat(dictated(3459, "Tu as trouvee hier.", "nl")).contains("trouvee")
        }

        @Test
        fun `les homophones sont propres a la langue`() {
            assertThat(words("Put it over there now.", "en")).containsExactly("over")
            assertThat(words("Put it over there now.", "fr")).containsExactly("over", "there")
            assertThat(words("Ana dice hola desde casa.", "es")).containsExactly("dice", "desde")
            assertThat(words("Dat is hard werken.", "nl")).containsExactly("werken")
        }

        @Test
        fun `le premier mot et les noms propres ne sont pas dictes`() {
            assertThat(words("Ahmed visite Francfort demain.")).containsExactly("visite", "demain")
        }

        @Test
        fun `les apostrophes, traits d'union et chiffres sont ecartes`() {
            assertThat(words("Puis l'arbre du grand-père a 1200 ans.")).isEmpty()
        }

        @Test
        fun `un mot present deux fois dans la phrase donnerait la reponse`() {
            assertThat(words("Le chat suit un autre chat.")).containsExactly("suit", "autre")
            assertThat(words("On voit l'arbre et cet arbre.")).isEmpty()
        }

        @Test
        fun `une lettre hors de l'alphabet latin de base ecarte le mot`() {
            assertThat(words("La rue straße est longue.", "fr")).containsExactly("longue")
        }

        @Test
        fun `sans phrase il n'y a pas de mot`() {
            assertThat(DictationWords.draw(emptyList(), "fr", Random(1))).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `de quatre a douze lettres`() {
            assertThat(words("On lit ${"a".repeat(3)} puis ${"b".repeat(4)}.", "xx"))
                .containsExactly("puis", "bbbb")
            assertThat(words("On a ${"c".repeat(12)} et ${"d".repeat(13)}.", "xx"))
                .containsExactly("c".repeat(12))
        }

        @Test
        fun `un mot decompose en marques combinees reste candidat`() {
            val item = DictationWords.candidates(TrainingSentence(1, "La fene\u0302tre claque."), "fr").first()

            assertThat(item.typed).isEqualTo("fenetre")
            assertThat(item.before + item.word + item.after).isEqualTo(item.sentence)
        }

        @Test
        fun `deux phrases avec le meme mot ne le donnent qu'une fois`() {
            val same = listOf(TrainingSentence(1, "Un grand arbre."), TrainingSentence(2, "Un grand arbre."))

            val drawn = DictationWords.draw(same, "fr", Random(1))

            assertThat(drawn.map { it.typed }).containsExactlyInAnyOrder("grand", "arbre")
        }

        @Test
        fun `le nombre demande borne le tirage`() {
            assertThat(DictationWords.draw(sentences(5), "fr", Random(1), count = 0)).isEmpty()
            assertThat(DictationWords.draw(sentences(5), "fr", Random(1), count = 2)).hasSize(2)
            assertThat(DictationWords.draw(sentences(5), "fr", Random(1), count = 50)).isNotEmpty.hasSizeLessThanOrEqualTo(5)
        }

        @Test
        fun `une langue inconnue n'a pas de liste d'homophones`() {
            assertThat(Homophones.of("de")).isEmpty()
            for (language in listOf("fr", "en", "es", "nl")) {
                assertThat(Homophones.of(language)).isNotEmpty
                    .allMatch { it.length >= DictationWords.MIN_LETTERS && it.all { c -> c in 'a'..'z' } }
            }
        }
    }
}
