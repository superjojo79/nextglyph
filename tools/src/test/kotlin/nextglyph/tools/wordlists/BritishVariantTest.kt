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
            "grey,gray", "manoeuvre,maneuver", "cosy,cozy", "Anglicise,Anglicize", "colourful's,colorful's",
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
        fun `les graphies en -ize et les variantes courantes sont admises sans entrer dans les listes`() {
            fun z(form: String) = ScowlEntry(form, 10, ScowlCategory.WORD, ScowlDialect.BRITISH_Z)
            fun variant(form: String) = ScowlEntry(form, 10, ScowlCategory.WORD, ScowlDialect.BRITISH_VARIANT)
            val scowl = listOf(
                american("realize"), british("realise"), british("Organisation"), british("size"), z("realize"),
                z("Organization"), z("size"), british("capsize"), british("emphasise"), z("emphasize"),
                american("judgment"), british("judgement"), variant("judgment"), american("advisor"), variant("advisor"),
            )
            val variants = BritishVariant.variants(scowl)

            assertThat(BritishVariant.accepted(scowl, variants)).containsExactly(
                AcceptedSpelling("Organization", "Organisation"),
                AcceptedSpelling("advisor", null),
                AcceptedSpelling("emphasize", "emphasise"),
                AcceptedSpelling("judgment", "judgement"),
                AcceptedSpelling("realize", "realise"),
            )
            val built = EnglishWordList.buildBritish(scowl, TokenCounter())
            assertThat(frequencies(built.result)).containsKeys("realise", "judgement")
                .doesNotContainKeys("realize", "judgment", "advisor", "Organization")
            assertThat(EnglishWordList.build(scowl, TokenCounter()).entries.map { it.display })
                .containsExactlyInAnyOrder("realize", "judgment", "advisor")
        }

        @Test
        fun `un nom de même lettres ne garde pas la forme commune américaine hors de la table`() {
            val scowl = listOf(
                american("gray"), british("grey"), common("Gray"), american("honor"), british("honour"), british("Honor"),
            )

            val built = EnglishWordList.buildBritish(scowl, counter("the gray honor" to 30))

            assertThat(built.variants).containsExactly(SpellingVariant("gray", "grey"), SpellingVariant("honor", "honour"))
            assertThat(built.accepted).containsExactly(AcceptedSpelling("gray", "grey"), AcceptedSpelling("honor", "honour"))
            val prior = EnglishWordList.prior(10)
            assertThat(frequencies(built.result)).containsEntry("honour", 30 + prior).containsEntry("grey", 30 + prior)
                .doesNotContainKeys("gray", "honor")
        }

        @Test
        fun `les noms propres sans vrai équivalent restent dans le lexique britannique`() {
            val scowl = listOf(
                american("Manila"), british("Manilla"), american("Romania"), british("Roumania"),
                american("Greenville"), british("Grenville"),
            )

            val built = EnglishWordList.buildBritish(scowl, TokenCounter())

            assertThat(built.variants).isEmpty()
            assertThat(frequencies(built.result)).containsKeys("Manila", "Romania", "Greenville", "Grenville")
        }

        @Test
        fun `les faux couples des règles courtes sont écartés`() {
            val scowl = listOf(
                american("cere"), british("cree"), american("manila"), british("manilla"), american("penne"), british("pennae"),
                american("sher"), british("shoer"), american("anemia"), british("anaemia"), american("fetus"), british("foetus"),
            )

            assertThat(BritishVariant.variants(scowl).filter { it.british != null })
                .containsExactly(SpellingVariant("anemia", "anaemia"), SpellingVariant("fetus", "foetus"))
        }

        @Test
        fun `une forme propre au britannique dont l'équivalent est commun ne traduit que le contexte`() {
            val scowl = listOf(common("program"), british("programme"), british("learned"), american("learned"), british("learnt"), common("meters"), british("metres"))

            assertThat(BritishVariant.contextPairs(scowl))
                .containsExactly("learnt" to "learned", "metres" to "meters", "programme" to "program")
            assertThat(BritishVariant.variants(scowl)).isEmpty()
        }

        @Test
        fun `sans les règles tardives, un mot visé par elles reste sans couple`() {
            val scowl = listOf(american("color"), british("colour"), american("curb"), british("kerb"))

            val general = BritishVariant.variants(scowl, BritishVariant.GENERAL_RULES)

            assertThat(general).containsExactly(SpellingVariant("color", "colour"), SpellingVariant("curb", null))
        }

        @Test
        fun `la liste américaine ignore les listes britanniques`() {
            val corpus = counter("the favorite color" to 40, "the favourite programme" to 2)

            val withBritish = EnglishWordList.build(lists, corpus)

            assertThat(withBritish).isEqualTo(EnglishWordList.build(lists.filter { it.dialect != ScowlDialect.BRITISH }, corpus))
            assertThat(frequencies(withBritish)).containsKeys("favorite", "color").doesNotContainKeys("favourite", "colour", "programme")
        }

        @Test
        fun `les listes britanniques sont lues avec leur dialecte, sans les variantes rares`() {
            val files = ArchiveFixtures.scowlFiles(
                "final/british-words.10" to "colour\n",
                "final/british-words.95" to "rare\n",
                "final/american-words.10" to "color\n",
                "final/american-words.95" to "rare\n",
                "final/english-words.10" to "the\n",
                "final/british_variant_1-words.10" to "judgment\n",
                "final/british_variant_2-words.10" to "ignored\n",
                "final/british_z-words.10" to "realize\n",
                "final/british_z-words.95" to "rare\n",
            )

            val words = ScowlReader.read(files, 70)

            assertThat(words.entries.associate { it.form to it.dialect }).isEqualTo(
                mapOf("colour" to ScowlDialect.BRITISH, "color" to ScowlDialect.AMERICAN, "the" to ScowlDialect.COMMON, "realize" to ScowlDialect.BRITISH_Z,
                    "judgment" to ScowlDialect.BRITISH_VARIANT),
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
        private fun z(form: String) = ScowlEntry(form, 10, ScowlCategory.WORD, ScowlDialect.BRITISH_Z)

        private fun variant(form: String) = ScowlEntry(form, 10, ScowlCategory.WORD, ScowlDialect.BRITISH_VARIANT)

        @Test
        fun `le contexte écarte les noms propres et les formes déjà appariées`() {
            val scowl = listOf(
                british("Programme"), common("Program"), british("storeys"), american("storys"), common("storays"),
                british("programme"), common("program"),
            )

            assertThat(BritishVariant.contextPairs(scowl)).containsExactly("programme" to "program")
            assertThat(EnglishWordList.buildBritish(scowl, TokenCounter()).contextPairs).containsExactly("programme" to "program")
        }

        @ParameterizedTest
        @CsvSource(
            "BRITISH,learnt,COMMON,learned,1", "COMMON,learnt,COMMON,learned,1", "BRITISH,learnt,AMERICAN,learned,1",
            "BRITISH,learnt,BRITISH,learned,0", "AMERICAN,learnt,COMMON,learned,0", "BRITISH,other,COMMON,learned,0",
            "BRITISH,learnt,COMMON,other,0",
        )
        fun `le couple de contexte sans règle exige ses deux formes`(from: ScowlDialect, source: String, to: ScowlDialect, target: String, count: Int) {
            val scowl = listOf(ScowlEntry(source, 10, ScowlCategory.WORD, from), ScowlEntry(target, 10, ScowlCategory.WORD, to))

            assertThat(BritishVariant.contextPairs(scowl)).hasSize(count)
        }

        @Test
        fun `seuls les noms américains sans équivalent sont repris`() {
            val scowl = listOf(american("Manila"), american("Americanize"), american("color"), common("Paris"), british("London"))
            val variants = listOf(SpellingVariant("Americanize", "Americanise"), SpellingVariant("Manila", null))

            assertThat(BritishVariant.americanNames(scowl, variants).map { it.form }).containsExactly("Manila")
        }

        @Test
        fun `un nom connu commence par une majuscule suivie de minuscules`() {
            val scowl = listOf(common("Mat"), common("mAt"), common("MAT"), common("mat"), common("MAt"), common("Kerb"), common("Mat"))
            val variants = listOf(SpellingVariant("curb", null))

            assertThat(BritishVariant.knownNames(scowl, variants, listOf("kerb" to "curb", "mat" to "rug"))).containsExactly("Kerb", "MAt", "Mat")
        }

        @Test
        fun `la forme en -ise l'emporte sur la forme appariée`() {
            val scowl = listOf(american("catalyze"), british("catalyse", 20), british("catallyze", 10), z("catalyze"))
            val variants = BritishVariant.variants(scowl)

            assertThat(variants).contains(SpellingVariant("catalyze", "catallyze"))
            assertThat(BritishVariant.accepted(scowl, variants)).containsExactly(AcceptedSpelling("catalyze", "catalyse"))
        }

        @Test
        fun `une variante courante absente des listes américaines est admise`() {
            val scowl = listOf(variant("adviser"), z("colour"), british("colour"))

            assertThat(BritishVariant.accepted(scowl, emptyList())).containsExactly(AcceptedSpelling("adviser", null))
        }

        @ParameterizedTest
        @CsvSource("organisationalise,organizationalize", "flavourour,flavoror")
        fun `deux occurrences d'une séquence sont remplacées ensemble`(britishForm: String, americanForm: String) {
            assertThat(BritishVariant.variants(listOf(british(britishForm), american(americanForm))))
                .containsExactly(SpellingVariant(americanForm, britishForm))
        }

        @Test
        fun `les tables livrées et les lignes écrites sont complètes`() {
            val list = BritishWordList(
                WordListResult(emptyList(), emptyMap(), emptyMap()),
                listOf(SpellingVariant("color", "colour"), SpellingVariant("mom", null)),
                listOf(AcceptedSpelling("color", "colour")),
                listOf("programme" to "program"),
                listOf("Matt"),
            )

            assertThat(list.spellingLines()).containsExactly("color\tcolour", "mom\t", "<programme\tprogram", "=Matt\t")
            assertThat(list.contextPairs).containsExactly("programme" to "program")
            assertThat(list.names).containsExactly("Matt")
            assertThat(list.accepted.single().preferred).isEqualTo("colour")
            assertThat(BritishVariant.WORD_RULES).contains("mould" to "mold")
            assertThat(BritishVariant.CORPUS_RULES).contains("zz" to "z")
            assertThat(BritishVariant.EXCLUDED_BRITISH).contains("manilla")
        }

        @Test
        fun `une liste sans doublon ni plafond compte chaque forme une fois`() {
            val scowl = listOf(american("color"), british("colour"), common("the"), common("rare", 50), common("often", 50))
            val corpus = counter("the color" to 3, "often" to (EnglishWordList.MAX_OCCURRENCES_PER_PRIOR * EnglishWordList.prior(50) + 1).toInt())

            val built = EnglishWordList.buildBritish(scowl, corpus).result

            assertThat(built.exclusions).isEmpty()
            assertThat(built.counters).containsEntry("formes SCOWL", 4)
                .containsEntry("formes sans occurrence (plancher de niveau)", 1)
                .containsEntry("formes aux occurrences plafonnées (biais du corpus)", 1)
        }

        @Test
        fun `une occurrence égale au plafond n'est pas comptée comme plafonnée`() {
            val limit = EnglishWordList.MAX_OCCURRENCES_PER_PRIOR * EnglishWordList.prior(50)
            val scowl = listOf(common("often", 50), common("often", 60))

            val built = EnglishWordList.build(scowl, counter("often" to limit.toInt()))

            assertThat(built.counters).containsEntry("formes aux occurrences plafonnées (biais du corpus)", 0)
                .containsEntry("formes sans occurrence (plancher de niveau)", 0)
            assertThat(built.exclusions.values).containsExactly(1)
        }

        @Test
        fun `toute forme américaine appariée est admise, même sans nom homonyme`() {
            val scowl = listOf(american("armor"), british("armour"), american("airplane"), british("aeroplane"))

            assertThat(EnglishWordList.buildBritish(scowl, TokenCounter()).accepted)
                .containsExactly(AcceptedSpelling("airplane", "aeroplane"), AcceptedSpelling("armor", "armour"))
        }

        @Test
        fun `les noms homonymes d'une graphie de la table sont déclarés, pas les dérivés appariés`() {
            val scowl = listOf(
                ScowlEntry("Matt", 50, ScowlCategory.ABBREVIATION), american("mat"), british("matt"), common("Tyre"), american("tire"), british("tyre"),
                american("Americanize"), british("Americanise"), common("Paris"),
            )
            val variants = listOf(
                SpellingVariant("mat", "matt"), SpellingVariant("tire", "tyre"), SpellingVariant("Americanize", "Americanise"),
            )

            assertThat(BritishVariant.knownNames(scowl, variants, emptyList())).containsExactly("Matt", "Tyre")
        }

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
