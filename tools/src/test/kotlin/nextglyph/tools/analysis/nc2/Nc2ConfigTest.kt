package nextglyph.tools.analysis.nc2

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class Nc2ConfigTest {
    private fun refused(block: () -> Unit) = assertThatThrownBy(block).isInstanceOf(IllegalArgumentException::class.java)

    @Nested
    inner class HappyPath {
        @Test
        fun `la configuration par défaut est celle du rapport`() {
            val c = Nc2Config()

            assertThat(c.sentences).isEqualTo(3_000)
            assertThat(c.unknownSentences).isEqualTo(20_000)
            assertThat(c.sigmas).containsExactly(0.25, 0.35)
            assertThat(c.decoderSigma).isEqualTo(0.30)
            assertThat(c.offsetSdX).isEqualTo(0.10)
            assertThat(c.offsetSdY).isEqualTo(0.06)
            assertThat(c.thresholds).containsExactly(0.9, 0.95, 0.98)
            assertThat(c.oovPrior).isEqualTo(0.03)
            assertThat(c.beam).isEqualTo(200)
            assertThat(c.offsetScales).containsExactly(1.0, 2.0)
            assertThat(c.users).isEqualTo(30)
            assertThat(c.streamWords).isEqualTo(2_000)
            assertThat(c.buckets).containsExactly(100, 300, 1_000)
            assertThat(c.transferCorrelation).isEqualTo(0.5)
            assertThat(c.priorWeight).isEqualTo(10.0)
            assertThat(c.trainingWords).containsExactly(20, 50, 100)
            assertThat(c.trainingCalm).isEqualTo(0.8)
            assertThat(c.trainingWeight).isEqualTo(0.5)
            assertThat(c.seed).isEqualTo(20261214L)
            assertThat(c.threads).isEqualTo(Runtime.getRuntime().availableProcessors())
        }

        @Test
        fun `les tranches par défaut sont nommées et attribuées par nombre de mots déjà tapés`() {
            val c = Nc2Config()

            assertThat(c.bucketLabels()).containsExactly("0–100 mots", "100–300 mots", "300–1000 mots", "≥ 1000 mots")
            assertThat(listOf(0, 99, 100, 299, 300, 999, 1000, 5000).map { c.bucketOf(it) }).containsExactly(0, 0, 1, 1, 2, 2, 3, 3)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `les nombres non positifs sont refusés`() {
            refused { Nc2Config(sentences = 0) }
            refused { Nc2Config(unknownSentences = -1) }
            refused { Nc2Config(beam = 0) }
            refused { Nc2Config(users = 0) }
            refused { Nc2Config(streamWords = 0) }
            refused { Nc2Config(threads = 0) }
        }

        @Test
        fun `les σ, décalages et facteurs invalides sont refusés`() {
            refused { Nc2Config(sigmas = emptyList()) }
            refused { Nc2Config(sigmas = listOf(0.2, 0.0)) }
            refused { Nc2Config(decoderSigma = 0.0) }
            refused { Nc2Config(offsetSdX = -0.01) }
            refused { Nc2Config(offsetSdY = -0.01) }
            refused { Nc2Config(offsetScales = emptyList()) }
            refused { Nc2Config(offsetScales = listOf(1.0, -1.0)) }
            refused { Nc2Config(offsetScales = listOf(Double.NaN)) }
        }

        @Test
        fun `les seuils et priors hors de zéro à un exclus sont refusés`() {
            refused { Nc2Config(thresholds = emptyList()) }
            refused { Nc2Config(thresholds = listOf(0.9, 1.0)) }
            refused { Nc2Config(thresholds = listOf(0.0)) }
            refused { Nc2Config(oovPrior = 0.0) }
            refused { Nc2Config(oovPrior = 1.0) }
        }

        @Test
        fun `les tranches, corrélation et poids invalides sont refusés`() {
            refused { Nc2Config(buckets = listOf(100, 100)) }
            refused { Nc2Config(buckets = listOf(300, 100)) }
            refused { Nc2Config(buckets = listOf(0, 100)) }
            refused { Nc2Config(transferCorrelation = -0.1) }
            refused { Nc2Config(transferCorrelation = 1.1) }
            refused { Nc2Config(priorWeight = 0.0) }
            refused { Nc2Config(trainingWords = listOf(0)) }
            refused { Nc2Config(trainingCalm = 0.0) }
            refused { Nc2Config(trainingWeight = 0.0) }
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les valeurs juste à l'intérieur des bornes sont acceptées`() {
            assertThatCode {
                Nc2Config(
                    sentences = 1, unknownSentences = 0, sigmas = listOf(0.001), decoderSigma = 0.001, offsetSdX = 0.0, offsetSdY = 0.0,
                    thresholds = listOf(0.001, 0.999), oovPrior = 0.999, beam = 1, offsetScales = listOf(0.0), users = 1, streamWords = 1,
                    buckets = listOf(1), transferCorrelation = 1.0, priorWeight = 0.001, trainingWords = listOf(1), trainingCalm = 0.001,
                    trainingWeight = 0.001, threads = 1,
                )
            }.doesNotThrowAnyException()
            assertThatCode { Nc2Config(transferCorrelation = 0.0, buckets = emptyList(), trainingWords = emptyList()) }.doesNotThrowAnyException()
        }

        @Test
        fun `sans tranche tous les mots sont dans la seule tranche`() {
            val c = Nc2Config(buckets = emptyList())

            assertThat(c.bucketLabels()).containsExactly("≥ 0 mots")
            assertThat(c.bucketOf(0)).isZero()
            assertThat(c.bucketOf(10_000)).isZero()
        }

        @Test
        fun `une seule tranche sépare le tout premier mot du suivant`() {
            val c = Nc2Config(buckets = listOf(1))

            assertThat(c.bucketOf(0)).isZero()
            assertThat(c.bucketOf(1)).isEqualTo(1)
        }
    }
}
