package nextglyph.tools.analysis.extreme

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeStatsTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `l'histogramme donne la moyenne exacte et les quantiles par classe`() {
            val h = Histogram(1.0, 10)
            listOf(1.0, 2.0, 3.0, 4.0).forEach(h::add)

            assertThat(h.count).isEqualTo(4)
            assertThat(h.mean).isEqualTo(2.5)
            assertThat(h.quantile(0.5)).isEqualTo(2.0)
            assertThat(h.quantile(0.25)).isEqualTo(1.0)
            assertThat(h.quantile(1.0)).isEqualTo(4.0)
        }

        @Test
        fun `la classe se lit à sa borne basse`() {
            val h = Histogram(0.5, 10)
            h.add(1.3)

            assertThat(h.quantile(0.5)).isEqualTo(1.0)
            assertThat(h.mean).isEqualTo(1.3)
        }

        @Test
        fun `la moyenne courante est celle des valeurs ajoutées`() {
            val m = Mean()
            m.add(1.0)
            m.add(4.0)

            assertThat(m.value).isEqualTo(2.5)
            assertThat(m.count).isEqualTo(2)
        }

        @Test
        fun `la part est le rapport de deux effectifs`() {
            assertThat(share(1, 4)).isEqualTo(0.25)
        }

        @Test
        fun `les histogrammes par position alimentent la position, le total et la partie dès la deuxième`() {
            val p = PositionedHistogram(1.0, 30)
            p.add(0, 27.0)
            p.add(1, 10.0)
            p.add(2, 6.0)
            p.add(20, 2.0)

            assertThat(p[0].count).isEqualTo(1)
            assertThat(p[1].mean).isEqualTo(10.0)
            assertThat(p[PositionedHistogram.POSITIONS - 1].count).isEqualTo(1)
            assertThat(p[PositionedHistogram.ALL].count).isEqualTo(4)
            assertThat(p[PositionedHistogram.FROM_SECOND].count).isEqualTo(3)
            assertThat(p[PositionedHistogram.FROM_SECOND].mean).isCloseTo(6.0, Offset.offset(1e-12))
        }

        @Test
        fun `les moyennes par position suivent la même répartition`() {
            val p = PositionedMean()
            p.add(0, 1.0)
            p.add(3, 3.0)
            p.add(9, 5.0)

            assertThat(p[0].value).isEqualTo(1.0)
            assertThat(p[3].value).isEqualTo(3.0)
            assertThat(p[PositionedHistogram.POSITIONS - 1].value).isEqualTo(5.0)
            assertThat(p[PositionedHistogram.ALL].value).isEqualTo(3.0)
            assertThat(p[PositionedHistogram.FROM_SECOND].value).isEqualTo(4.0)
        }

        @Test
        fun `les mots sont ventilés en majuscule en milieu de phrase, chiffre ou symbole, autres`() {
            assertThat(WordClassifier.classify("Paris", midSentence = true)).isEqualTo(WordKind.CAPITALIZED)
            assertThat(WordClassifier.classify("Paris", midSentence = false)).isEqualTo(WordKind.OTHER)
            assertThat(WordClassifier.classify("paris", midSentence = true)).isEqualTo(WordKind.OTHER)
            assertThat(WordClassifier.classify("100%", midSentence = true)).isEqualTo(WordKind.DIGIT_OR_SYMBOL)
            assertThat(WordClassifier.classify("3D", midSentence = false)).isEqualTo(WordKind.DIGIT_OR_SYMBOL)
            assertThat(WordClassifier.classify("a+b", midSentence = false)).isEqualTo(WordKind.DIGIT_OR_SYMBOL)
            assertThat(WordClassifier.classify("5€", midSentence = false)).isEqualTo(WordKind.DIGIT_OR_SYMBOL)
            assertThat(WordClassifier.classify("straße", midSentence = true)).isEqualTo(WordKind.OTHER)
        }

        @Test
        fun `une majuscule prime sur un chiffre`() {
            assertThat(WordClassifier.classify("B2B", midSentence = true)).isEqualTo(WordKind.CAPITALIZED)
        }

        @Test
        fun `les segments à chiffre ou symbole sont repérés dans la phrase`() {
            val chunks = WordClassifier.digitOrSymbolChunks("Il a 2 chats et 100% de joie, soit 5€ ou 3D.")

            assertThat(chunks).containsExactly("2", "100%", "5€", "3D.")
        }

        @Test
        fun `un mot n'est pas en milieu de phrase s'il ne suit que des élisions`() {
            assertThat(WordClassifier.isMidSentence(listOf("L'", "École"), 1)).isFalse()
            assertThat(WordClassifier.isMidSentence(listOf("J'", "ai", "vu", "Paris"), 3)).isTrue()
            assertThat(WordClassifier.isMidSentence(listOf("Tom", "dort"), 1)).isTrue()
        }

        @Test
        fun `les compteurs de nature comptent occurrences et types distincts`() {
            val counters = KindCounters()
            counters.add(WordKind.OTHER, "xyz")
            counters.add(WordKind.OTHER, "xyz")
            counters.add(WordKind.CAPITALIZED, "tom")
            counters.add(WordKind.OTHER, "tom")

            assertThat(counters.occurrences(WordKind.OTHER)).isEqualTo(3)
            assertThat(counters.types(WordKind.OTHER)).isEqualTo(2)
            assertThat(counters.totalOccurrences).isEqualTo(4)
            assertThat(counters.totalTypes).isEqualTo(2)
        }

        @Test
        fun `les taps bruités comptent les lettres fausses de chaque disposition`() {
            val noise = NoiseCounters()
            noise.add(extremeWrong = true, compactWrong = false, calmWrong = false)
            noise.add(extremeWrong = false, compactWrong = true, calmWrong = false)
            noise.add(extremeWrong = false, compactWrong = true, calmWrong = true)

            assertThat(noise.taps).isEqualTo(3)
            assertThat(noise.wrongExtreme).isEqualTo(1)
            assertThat(noise.wrongCompact).isEqualTo(2)
            assertThat(noise.wrongCalm).isEqualTo(1)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un histogramme sans classe ou à largeur nulle est refusé`() {
            assertThatThrownBy { Histogram(0.0, 5) }.hasMessageContaining("largeur de classe")
            assertThatThrownBy { Histogram(1.0, 0) }.hasMessageContaining("classe")
            assertThatThrownBy { Histogram(Double.NaN, 5) }.hasMessageContaining("largeur de classe")
        }

        @Test
        fun `une valeur négative ou non finie est refusée`() {
            val h = Histogram(1.0, 5)

            assertThatThrownBy { h.add(-0.1) }.hasMessageContaining("positive")
            assertThatThrownBy { h.add(Double.NaN) }.hasMessageContaining("positive")
            assertThat(h.count).isZero()
        }

        @Test
        fun `un quantile hors de zéro à un est refusé`() {
            val h = Histogram(1.0, 5)

            assertThatThrownBy { h.quantile(-0.1) }.hasMessageContaining("quantile")
            assertThatThrownBy { h.quantile(1.1) }.hasMessageContaining("quantile")
        }

        @Test
        fun `un mot sans caractère n'est pas une majuscule`() {
            assertThat(WordClassifier.classify("", midSentence = true)).isEqualTo(WordKind.OTHER)
            assertThat(WordClassifier.digitOrSymbolChunks("")).isEmpty()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un histogramme vide a une moyenne et des quantiles nuls`() {
            val h = Histogram(1.0, 5)

            assertThat(h.mean).isEqualTo(0.0)
            assertThat(h.quantile(0.5)).isEqualTo(0.0)
            assertThat(Mean().value).isEqualTo(0.0)
        }

        @Test
        fun `une valeur au delà de la dernière classe y est regroupée`() {
            val h = Histogram(1.0, 3)
            h.add(100.0)

            assertThat(h.quantile(1.0)).isEqualTo(2.0)
            assertThat(h.mean).isEqualTo(100.0)
        }

        @Test
        fun `les quantiles 0 et 1 sont la première et la dernière classe occupées`() {
            val h = Histogram(1.0, 10)
            h.add(3.0)
            h.add(7.0)

            assertThat(h.quantile(0.0)).isEqualTo(3.0)
            assertThat(h.quantile(1.0)).isEqualTo(7.0)
        }

        @Test
        fun `la part d'un effectif nul est nulle`() {
            assertThat(share(5, 0)).isEqualTo(0.0)
            assertThat(share(0, 5)).isEqualTo(0.0)
        }

        @Test
        fun `les libellés des natures sont ceux du rapport`() {
            assertThat(WordKind.entries.map { it.label }).containsExactly(
                "initiale majuscule en milieu de phrase", "contient chiffre ou symbole", "autres",
            )
        }

        @Test
        fun `un mot sans élision précédente et un seul mot sont en début de phrase`() {
            assertThat(WordClassifier.isMidSentence(listOf("Tom"), 0)).isFalse()
            assertThat(WordClassifier.isMidSentence(listOf("l'", "j'", "École"), 2)).isFalse()
        }
    }
}
