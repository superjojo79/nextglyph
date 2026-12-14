package nextglyph.tools.analysis.noisy

import nextglyph.engine.lexicon.LexiconSet
import nextglyph.tools.analysis.WordListLoader
import nextglyph.tools.wordlists.SentencePartition
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NoisyChannelRulesTest {
    private val none = MethodTally.NONE
    private val fixed = MethodTally.FIXED
    private val wrong = MethodTally.WRONG

    @Nested
    inner class HappyPath {
        @Test
        fun `la configuration par défaut est celle du rapport`() {
            val config = NoisyChannelConfig()

            assertThat(config.sentences).isEqualTo(3_000)
            assertThat(config.unknownSentences).isEqualTo(40_000)
            assertThat(config.extremeWords).isEqualTo(6_000)
            assertThat(config.extremeVariants.map { it.kappa }).containsExactly(0.0, 0.1, 0.3, 1.0)
            assertThat(config.extremeVariants.map { it.label }).containsExactly("spec (κ = 0)", "élargi κ = 0,1", "élargi κ = 0,3", "élargi κ = 1")
            assertThat(config.sigmas).containsExactly(0.25, 0.35)
            assertThat(config.maxErrors).containsExactly(1, 2, 3)
            assertThat(config.thresholds).containsExactly(0.5, 0.7, 0.8, 0.9, 0.95, 0.98)
            assertThat(config.oovPrior).isEqualTo(0.03)
            assertThat(config.glue).isEqualTo(0.01)
            assertThat(config.seed).isEqualTo(20261213L)
            assertThat(config.threads).isEqualTo(Runtime.getRuntime().availableProcessors())
        }

        @Test
        fun `le meilleur mot juste dépasse les seuils bas et pas les seuils hauts`() {
            val out = NoisyChannelAnalysis.posteriors(listOf(0.5, 0.99), listOf(0.0, -2.0), -1000.0, listOf("a", "b"), "a")

            // posterior = 1 / (1 + e^-2) ≈ 0,881
            assertThat(out).containsExactly(fixed, none)
        }

        @Test
        fun `un meilleur mot faux à un seuil atteint est compté faux`() {
            val out = NoisyChannelAnalysis.posteriors(listOf(0.5, 0.99), listOf(0.0), -1000.0, listOf("a"), "b")

            assertThat(out).containsExactly(wrong, wrong)
        }

        @Test
        fun `une faute à une lettre et un mot de quatre lettres tombent dans leurs groupes`() {
            assertThat(NoisyChannelAnalysis.groupsOf("pain", 1, true))
                .containsExactly("faute : 1 lettre(s) fausse(s)", "faute : 1 lettre(s) fausse(s), mot de 4-5 lettres")
        }

        @Test
        fun `les clés de lettres a à z seules sont simulables`() {
            assertThat(NoisyChannelAnalysis.isPlain("bonjour")).isTrue()
            assertThat(NoisyChannelAnalysis.isPlain("az")).isTrue()
        }

        @Test
        fun `une partie des phrases est retenue quand le corpus dépasse le besoin`() {
            val kept = (0 until 1000).count { NoisyChannelAnalysis.keepFor(it, 1000, 100) }

            assertThat(kept).isBetween(50, 160)
            assertThat((0 until 1000).all { NoisyChannelAnalysis.keepFor(it, 1000, 1000) }).isTrue()
        }
    }

    private fun set(vararg lines: String) = LexiconSet(WordListLoader.load(lines.asSequence(), "fr"))

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans mot de calibration l'échelle est celle de lettres tirées au hasard`() {
            assertThat(NoisyChannelAnalysis.natsPerLetter(set("ab\t100"), emptyList())).isEqualTo(Math.log(27.0))
        }


        @Test
        fun `une clé vide ou avec accent, majuscule ou chiffre n'est pas simulable`() {
            assertThat(NoisyChannelAnalysis.isPlain("")).isFalse()
            assertThat(NoisyChannelAnalysis.isPlain("aé")).isFalse()
            assertThat(NoisyChannelAnalysis.isPlain("A")).isFalse()
            assertThat(NoisyChannelAnalysis.isPlain("a1")).isFalse()
            assertThat(NoisyChannelAnalysis.isPlain("a b")).isFalse()
        }

        @Test
        fun `sans hypothèse aucun seuil n'est atteint`() {
            assertThat(NoisyChannelAnalysis.posteriors(listOf(0.5, 0.9), emptyList(), -3.0, emptyList(), "a")).containsExactly(none, none)
        }

        @Test
        fun `une faute sur un mot inconnu du lexique est écartée`() {
            assertThat(NoisyChannelAnalysis.groupsOf("zorglub", 1, false)).isNull()
        }

        @Test
        fun `un mot connu tapé juste n'est pas une faute`() {
            assertThat(NoisyChannelAnalysis.groupsOf("pain", 0, true)).isNull()
        }

        @Test
        fun `un mot hors lexique tapé juste est à ne pas toucher`() {
            assertThat(NoisyChannelAnalysis.groupsOf("zorglub", 0, false)).containsExactly("hors lexique, tapé juste (ne pas toucher)")
        }

        @Test
        fun `les bornes des priors, seuils, distances, sigmas, fils et phrases sont exclues`() {
            assertThatThrownBy { NoisyChannelConfig(oovPrior = 1.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(glue = 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(thresholds = listOf(0.5, 1.0)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(thresholds = listOf(0.5, 0.0)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(maxErrors = listOf(1, 0)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(sigmas = listOf(0.3, 0.0)) }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { NoisyChannelConfig(sentences = -1) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un mot certain ne coûte rien et un choix à égalité coûte ln 2 réparti sur la longueur plus un`() {
            val lexicon = set("ab\t100", "ac\t100")

            assertThat(NoisyChannelAnalysis.natsPerLetter(set("ab\t100"), listOf("ab"))).isEqualTo(0.0)
            assertThat(NoisyChannelAnalysis.natsPerLetter(lexicon, listOf("ab"))).isEqualTo(Math.log(2.0) / 3, org.assertj.core.data.Offset.offset(1e-9))
        }

        @Test
        fun `l'échelle est la moyenne par mot, non par occurrence`() {
            val lexicon = set("ab\t100", "ac\t100")

            val mean = NoisyChannelAnalysis.natsPerLetter(lexicon, listOf("ab", "ac"))

            assertThat(mean).isEqualTo(Math.log(2.0) / 3, org.assertj.core.data.Offset.offset(1e-9))
        }

        @Test
        fun `les valeurs juste à l'intérieur des bornes sont acceptées`() {
            assertThatCode {
                NoisyChannelConfig(sentences = 1, sigmas = listOf(0.001), maxErrors = listOf(1), thresholds = listOf(0.001, 0.999), oovPrior = 0.999, glue = 0.001, threads = 1)
            }.doesNotThrowAnyException()
        }

        @Test
        fun `un a posteriori égal au seuil l'atteint`() {
            // deux hypothèses de même score, a posteriori de 1/2 contre l'hypothèse « mot hors lexique » écartée
            val out = NoisyChannelAnalysis.posteriors(listOf(0.5, 0.51), listOf(0.0, 0.0), -1000.0, listOf("a", "b"), "a")

            assertThat(out).containsExactly(fixed, none)
        }

        @Test
        fun `l'hypothèse mot hors lexique plus probable fait baisser l'a posteriori`() {
            // a posteriori = 1 / (1 + e^3) ≈ 0,047
            val out = NoisyChannelAnalysis.posteriors(listOf(0.04, 0.05), listOf(0.0), 3.0, listOf("a"), "a")

            assertThat(out).containsExactly(fixed, none)
        }

        @Test
        fun `les lettres a et z sont simulables, leurs voisines dans la table ne le sont pas`() {
            assertThat(NoisyChannelAnalysis.isPlain("a")).isTrue()
            assertThat(NoisyChannelAnalysis.isPlain("z")).isTrue()
            assertThat(NoisyChannelAnalysis.isPlain("`")).isFalse()
            assertThat(NoisyChannelAnalysis.isPlain("{")).isFalse()
        }

        @Test
        fun `les longueurs 3, 4, 5 et 6 changent de groupe`() {
            fun groupOf(length: Int) = NoisyChannelAnalysis.groupsOf("a".repeat(length), 1, true)!![1].substringAfter("mot de ")

            assertThat(groupOf(3)).isEqualTo("1-3 lettres")
            assertThat(groupOf(4)).isEqualTo("4-5 lettres")
            assertThat(groupOf(5)).isEqualTo("4-5 lettres")
            assertThat(groupOf(6)).isEqualTo("6 lettres et plus")
        }

        @Test
        fun `deux lettres fausses restent deux et trois ou plus se regroupent`() {
            assertThat(NoisyChannelAnalysis.groupsOf("pain", 2, true)!![0]).isEqualTo("faute : 2 lettre(s) fausse(s)")
            assertThat(NoisyChannelAnalysis.groupsOf("pain", 3, true)!![0]).isEqualTo("faute : 3+ lettre(s) fausse(s)")
            assertThat(NoisyChannelAnalysis.groupsOf("pain", 7, true)!![0]).isEqualTo("faute : 3+ lettre(s) fausse(s)")
        }

        @Test
        fun `un corpus de la taille voulue est gardé en entier, un de plus filtre par hachage`() {
            assertThat((0 until 5).all { NoisyChannelAnalysis.keepFor(it, 5, 5) }).isTrue()
            val expected = (0 until 6).map { Math.floorMod(SentencePartition.mix(it.toLong()), 6L) < 5 }
            assertThat((0 until 6).map { NoisyChannelAnalysis.keepFor(it, 6, 5) }).isEqualTo(expected)
            assertThat((0 until 2000).count { !NoisyChannelAnalysis.keepFor(it, 2000, 1999) }).isEqualTo(
                (0 until 2000).count { Math.floorMod(SentencePartition.mix(it.toLong()), 2000L) >= 1999 },
            )
        }
    }
}
