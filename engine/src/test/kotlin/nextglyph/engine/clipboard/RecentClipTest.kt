package nextglyph.engine.clipboard

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class RecentClipTest {

    private var now = 1_000L
    private val recent = RecentClip({ now })

    @Nested
    inner class HappyPath {
        @Test
        fun `un texte effacé n'est plus proposé`() {
            val recent = RecentClip({ 0L })
            recent.onCopied("secret")

            recent.forget("secret")

            assertThat(recent.current("secret")).isNull()
        }

        @Test
        fun `effacer un autre texte garde le texte noté`() {
            val recent = RecentClip({ 0L })
            recent.onCopied("récent")

            recent.forget("ancien")

            assertThat(recent.current("récent")).isEqualTo("récent")
        }

        @Test
        fun `un texte juste copié et en tête de l'historique est proposé`() {
            recent.onCopied("bonjour")

            assertThat(recent.current("bonjour")).isEqualTo("bonjour")
        }

        @Test
        fun `une nouvelle copie remplace la précédente`() {
            recent.onCopied("un")
            recent.onCopied("deux")

            assertThat(recent.current("deux")).isEqualTo("deux")
            assertThat(recent.current("un")).isNull()
        }

        @Test
        fun `recopier le même texte rajeunit l'entrée`() {
            recent.onCopied("un")
            now += 100_000L
            recent.onCopied("un")
            now += 100_000L

            assertThat(recent.current("un")).isEqualTo("un")
        }

        @Test
        fun `le délai restant diminue avec le temps`() {
            recent.onCopied("un")
            now += 30_000L

            assertThat(recent.remainingMs("un")).isEqualTo(90_000L)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `rien de copié - aucune puce`() {
            assertThat(recent.current("un")).isNull()
            assertThat(recent.remainingMs("un")).isEqualTo(0L)
        }

        @Test
        fun `historique vide ou effacé - aucune puce`() {
            recent.onCopied("un")

            assertThat(recent.current(null)).isNull()
            assertThat(recent.remainingMs(null)).isEqualTo(0L)
        }

        @Test
        fun `texte plus en tête de l'historique - aucune puce`() {
            recent.onCopied("un")

            assertThat(recent.current("autre")).isNull()
        }

        @Test
        fun `après effacement - aucune puce`() {
            recent.onCopied("un")
            recent.clear()

            assertThat(recent.current("un")).isNull()
        }

        @Test
        fun `durée de fraîcheur nulle ou négative refusée`() {
            assertThatThrownBy { RecentClip({ 0L }, 0L) }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("fraîcheur")
            assertThatThrownBy { RecentClip({ 0L }, -1L) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une milliseconde avant deux minutes - encore frais`() {
            recent.onCopied("un")
            now += 119_999L

            assertThat(recent.current("un")).isEqualTo("un")
            assertThat(recent.remainingMs("un")).isEqualTo(1L)
        }

        @Test
        fun `deux minutes pile - périmé`() {
            recent.onCopied("un")
            now += 120_000L

            assertThat(recent.current("un")).isNull()
            assertThat(recent.remainingMs("un")).isEqualTo(0L)
        }

        @Test
        fun `une milliseconde après deux minutes - périmé`() {
            recent.onCopied("un")
            now += 120_001L

            assertThat(recent.current("un")).isNull()
        }

        @Test
        fun `à l'instant de la copie - frais pour deux minutes`() {
            recent.onCopied("un")

            assertThat(recent.remainingMs("un")).isEqualTo(120_000L)
        }

        @Test
        fun `durée personnalisée d'une milliseconde`() {
            val short = RecentClip({ now }, 1L)
            short.onCopied("un")

            assertThat(short.current("un")).isEqualTo("un")
            now += 1L
            assertThat(short.current("un")).isNull()
        }
    }
}
