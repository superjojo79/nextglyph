package nextglyph.engine.clipboard

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ClipChipTest {

    /** Largeur simulée : un caractère par unité. */
    private fun fitting(max: Int): (String) -> Boolean = { it.length <= max }

    @Nested
    inner class HappyPath {
        @Test
        fun `un texte court tient en entier`() {
            assertThat(ClipChip.label("bonjour", fitting(100))).isEqualTo("📋 bonjour")
        }

        @Test
        fun `un texte long est tronqué avec des points de suspension`() {
            // « 📋 » compte 2 caractères Java, plus l'espace : 3 ; 3 + 5 + 1 = 9.
            assertThat(ClipChip.label("bonjour tout le monde", fitting(9))).isEqualTo("📋 bonjo…")
        }

        @Test
        fun `les retours à la ligne et les espaces multiples sont réduits`() {
            assertThat(ClipChip.label("  un\n\n  deux\t trois  ", fitting(100))).isEqualTo("📋 un deux trois")
        }

        @Test
        fun `texte lu - une ligne`() {
            assertThat(ClipChip.spoken("a\nb")).isEqualTo("a b")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `texte blanc - libellé réduit au préfixe`() {
            assertThat(ClipChip.label(" \n ", fitting(100))).isEqualTo("📋 ")
            assertThat(ClipChip.singleLine(" \n ")).isEmpty()
        }

        @Test
        fun `rien ne tient - au moins le préfixe et les points`() {
            assertThat(ClipChip.label("bonjour", fitting(0))).isEqualTo("📋 …")
        }

        @Test
        fun `la coupure ne laisse pas d'espace avant les points`() {
            assertThat(ClipChip.label("un deux", fitting(7))).isEqualTo("📋 un…")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `texte de la largeur exacte - pas de troncature`() {
            assertThat(ClipChip.label("abcdef", fitting(9))).isEqualTo("📋 abcdef")
        }

        @Test
        fun `texte d'un caractère de plus - tronqué`() {
            assertThat(ClipChip.label("abcdefg", fitting(9))).isEqualTo("📋 abcde…")
        }

        @Test
        fun `la coupure ne sépare pas une paire de substitution`() {
            // « 😀😀 » : 4 caractères Java ; 3 + 1 + 1 = 5 laisserait une moitié d'émoji.
            val label = ClipChip.label("😀😀😀", fitting(6))

            assertThat(label).isEqualTo("📋 😀…")
        }

        @Test
        fun `texte lu - exactement la limite, puis un caractère de plus`() {
            val exact = "a".repeat(ClipChip.SPOKEN_MAX)

            assertThat(ClipChip.spoken(exact)).isEqualTo(exact)
            assertThat(ClipChip.spoken(exact + "b")).isEqualTo(exact + "…")
        }
    }
}
