package nextglyph.tools.wordlists

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** Anglais britannique (issue #81) : listes SCOWL, appariement des graphies et fréquences. */
class BritishVariantTest {

    private fun common(form: String, level: Int = 10) = ScowlEntry(form, level, ScowlCategory.WORD)

    private fun american(form: String, level: Int = 10) = ScowlEntry(form, level, ScowlCategory.WORD, ScowlDialect.AMERICAN)

    private fun british(form: String, level: Int = 10) = ScowlEntry(form, level, ScowlCategory.WORD, ScowlDialect.BRITISH)

    private fun counter(vararg sentences: Pair<String, Int>) = TokenCounter().apply {
        for ((sentence, times) in sentences) repeat(times) { addSentence(sentence.split(' ')) }
    }

    private fun frequencies(result: WordListResult) = result.entries.associate { it.display to it.frequency }

    private val lists = listOf(
        common("the"), american("favorite"), british("favourite"), american("color"), british("colour"),
        common("program"), british("programme"),
    )

    @Nested
    inner class HappyPath {
        @ParameterizedTest
        @CsvSource(
            "colour,color", "favourite,favorite", "realise,realize", "centre,center", "travelling,traveling",
            "analyse,analyze", "defence,defense", "catalogue,catalog", "jewellery,jewelry", "maths,math",
            "grey,gray", "manoeuvre,maneuver", "cosy,cozy", "Harbour,Harbor", "colourful's,colorful's",
        )
        fun `une forme britannique est appariée à la forme américaine`(britishForm: String, americanForm: String) {
            val variants = BritishVariant.variants(listOf(british(britishForm), american(americanForm)))

            assertThat(variants).containsExactly(SpellingVariant(americanForm, britishForm))
        }

        @Test
        fun `la forme britannique reçoit les occurrences de l'américaine`() {
            val corpus = counter("the favorite color" to 40, "the favourite" to 2)

            val built = EnglishWordList.buildBritish(lists, corpus)

            val prior = EnglishWordList.prior(10)
            assertThat(frequencies(built.result)).containsEntry("favourite", 42 + prior).containsEntry("colour", 40 + prior)
                .containsEntry("the", 42 + prior).doesNotContainKeys("favorite", "color")
        }

        @Test
        fun `la liste américaine ignore les listes britanniques`() {
            val corpus = counter("the favorite color" to 40, "the favourite programme" to 2)

            val withBritish = EnglishWordList.build(lists, corpus)

            assertThat(withBritish).isEqualTo(EnglishWordList.build(lists.filter { it.dialect != ScowlDialect.BRITISH }, corpus))
            assertThat(frequencies(withBritish)).containsKeys("favorite", "color").doesNotContainKeys("favourite", "colour", "programme")
        }

        @Test
        fun `les listes britanniques sont lues avec leur dialecte, sans les variantes`() {
            val files = ArchiveFixtures.scowlFiles(
                "final/british-words.10" to "colour\n",
                "final/british-words.95" to "rare\n",
                "final/american-words.10" to "color\n",
                "final/american-words.95" to "rare\n",
                "final/english-words.10" to "the\n",
                "final/british_variant_1-words.10" to "ignored\n",
                "final/british_z-words.10" to "ignored\n",
            )

            val words = ScowlReader.read(files, 70)

            assertThat(words.entries.associate { it.form to it.dialect }).isEqualTo(
                mapOf("colour" to ScowlDialect.BRITISH, "color" to ScowlDialect.AMERICAN, "the" to ScowlDialect.COMMON),
            )
            assertThat(words.skippedAboveLevel).isEqualTo(1)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une forme américaine sans équivalent est marquée comme telle`() {
            val variants = BritishVariant.variants(listOf(american("sidewalk"), british("pavement")))

            assertThat(variants).containsExactly(SpellingVariant("sidewalk", null))
        }

        @Test
        fun `une forme commune n'est jamais appariée ni exclue`() {
            val variants = BritishVariant.variants(listOf(common("program"), british("programme"), american("The"), common("the")))

            assertThat(variants).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `de deux graphies britanniques la plus courante vient en premier`() {
            val variants = BritishVariant.variants(listOf(british("manoeuvre", 35), british("maneuvre", 10), american("maneuver")))

            assertThat(variants.first()).isEqualTo(SpellingVariant("maneuver", "maneuvre"))
        }

        @Test
        fun `sans liste, ni couple ni forme`() {
            assertThat(BritishVariant.variants(emptyList())).isEmpty()
            assertThat(EnglishWordList.buildBritish(emptyList(), TokenCounter()).result.entries).isEmpty()
        }
    }
}
