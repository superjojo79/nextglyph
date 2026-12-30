package nextglyph.engine.lexicon

import nextglyph.engine.lm.BackgroundRanker
import nextglyph.engine.lm.NeuralLm
import nextglyph.engine.lm.NeuralReranker
import nextglyph.engine.lm.RichModel
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.predict.Candidate
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class SpellingVariantsTest {

    private fun parse(vararg lines: String) = SpellingVariants.parse(lines.asSequence())

    private val spellings = parse(
        "color\tcolour", "favorite\tfavourite", "ax\taxe", "gray\tgrey", "gray\tgraye", "mom\t",
    )

    @Nested
    inner class HappyPath {
        @Test
        fun `un nom connu écrit avec sa majuscule n'est traduit dans aucun sens`() {
            val table = SpellingVariants.parse(sequenceOf("mat\tmatt", "color\tcolour", "gray\tgrey", "=Matt\t", "=Gray\t"))

            assertThat(table.toAmerican("Matt")).isEqualTo("Matt")
            assertThat(table.localize("Gray")).isEqualTo("Gray")
            assertThat(table.toAmerican("matt")).isEqualTo("mat")
            assertThat(table.localize("gray")).isEqualTo("grey")
            assertThat(table.toAmerican("Colour")).isEqualTo("color")
        }

        @Test
        fun `une ligne de contexte traduit le mot interrogé sans écarter la forme commune`() {
            val table = SpellingVariants.parse(sequenceOf("<programme\tprogram"))

            assertThat(table.toAmerican("Programme")).isEqualTo("program")
            assertThat(table.localize("program")).isEqualTo("program")
        }

        @Test
        fun `chaque sens de traduction`() {
            assertThat(spellings.toAmerican("colour")).isEqualTo("color")
            assertThat(spellings.toAmerican("Colour")).isEqualTo("color")
            assertThat(spellings.localize("color")).isEqualTo("colour")
            assertThat(spellings.localize("Favorite")).isEqualTo("Favourite")
        }

        @Test
        fun `un mot commun passe tel quel, un mot sans équivalent disparaît`() {
            assertThat(spellings.toAmerican("House")).isEqualTo("House")
            assertThat(spellings.localize("House")).isEqualTo("House")
            assertThat(spellings.localize("Mom")).isNull()
        }

        @Test
        fun `la première graphie d'une forme américaine est proposée, les deux mènent à elle`() {
            assertThat(spellings.localize("gray")).isEqualTo("grey")
            assertThat(spellings.toAmerican("graye")).isEqualTo("gray")
        }

        @Test
        fun `le modèle de mot suivant répond en graphie britannique`() {
            val model = NgramFixtures.model(listOf("my favorite color" to 3, "my mom" to 9, "my favourite" to 1), "en")
            val british = model.withSpelling(spellings)

            assertThat(british.next(listOf("my"), 3).map { it.text }).containsExactly("favourite")
            assertThat(british.next(listOf("favourite"), 3).map { it.text }).containsExactly("colour")
            assertThat(british.bigramProbability("favourite", "colour")).isEqualTo(model.bigramProbability("favorite", "color"))
            assertThat(british.contains("colour")).isTrue()
            assertThat(model.next(listOf("my"), 3).map { it.text }).containsExactly("mom", "favorite", "favourite")
        }

        @Test
        fun `le modèle neuronal note la graphie américaine correspondante`() {
            val lm = NeuralLm.load(RichModel().bytes(), "en")
            // Graphies fictives dans l'alphabet du modèle minuscule : « b » s'écrit « a » à l'américaine.
            val letters = parse("a\tb")

            val translated = NeuralReranker(lm, "b ", spelling = letters).contextProbabilities(listOf("b", "ab"))

            assertThat(translated).isEqualTo(NeuralReranker(lm, "a ").contextProbabilities(listOf("a", "ab")))
            assertThat(translated).isNotEqualTo(NeuralReranker(lm, "b ").contextProbabilities(listOf("b", "ab")))
        }

        @Test
        fun `l'avis en arrière-plan garde la graphie des candidats`() {
            val lm = NeuralLm.load(RichModel().bytes(), "en")
            val letters = parse("a\tb")
            val ranker = BackgroundRanker.neural(lm, { it.run() }, { it() }, letters)
            val candidates = listOf(Candidate("b", "b", 0.5), Candidate("ab", "ab", 0.5))

            ranker.forContext("b ").rank(candidates)
            val ranked = ranker.forContext("b ").rank(candidates)

            assertThat(ranked).isEqualTo(NeuralReranker(lm, "b ", spelling = letters).rerank(candidates))
            assertThat(ranked!!.map { it.text }).containsExactlyInAnyOrder("b", "ab")
        }
    }

    @Nested
    inner class ErrorCases {
        @ParameterizedTest
        @ValueSource(strings = ["color colour", "\tcolour"])
        fun `une ligne invalide est refusée avec son numéro`(line: String) {
            assertThatThrownBy { parse("gray\tgrey", line) }
                .isInstanceOf(SpellingVariantsException::class.java)
                .hasMessageContaining("ligne 2")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `table vide, lignes vides et mot vide`() {
            val empty = parse("")

            assertThat(empty.toAmerican("colour")).isEqualTo("colour")
            assertThat(empty.localize("")).isEqualTo("")
        }
    }
}
