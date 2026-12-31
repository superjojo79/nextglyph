package nextglyph.engine.lexicon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class LoadedVariantTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `sans choix enregistré, un changement de langue du téléphone périme les dictionnaires chargés`() {
            val loaded = LoadedVariant()
            loaded.load(EnglishVariant.fromLocales(listOf("en-US")))

            assertThat(loaded.isOutdated(EnglishVariant.fromLocales(listOf("en-GB")))).isTrue()
        }

        @Test
        fun `une variante périmée est rechargée quand l'anglais sert, ignorée sinon`() {
            val loaded = LoadedVariant()
            loaded.load(EnglishVariant.US)

            assertThat(loaded.isOutdated(EnglishVariant.UK, englishUsed = true)).isTrue()
            assertThat(loaded.isOutdated(EnglishVariant.UK, englishUsed = false)).isFalse()
        }

        @Test
        fun `l'anglais secondaire sert aux prédicteurs`() {
            assertThat(LoadedVariant.usesEnglish(listOf("fr", "en"), listOf("fr", "en"))).isTrue()
            assertThat(LoadedVariant.usesEnglish(listOf("en"), listOf("fr", "en"))).isTrue()
        }

        @Test
        fun `le repli sur les langues embarquées utilise l'anglais`() {
            assertThat(LoadedVariant.usesEnglish(listOf("es"), listOf("fr", "en"))).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans chargement demandé, toute variante est à charger`() {
            assertThat(LoadedVariant().isOutdated(EnglishVariant.US)).isTrue()
            assertThat(LoadedVariant().isOutdated(EnglishVariant.US, englishUsed = false)).isFalse()
        }

        @Test
        fun `l'anglais inactif ne sert pas quand une langue active est chargée`() {
            assertThat(LoadedVariant.usesEnglish(listOf("fr"), listOf("fr", "en"))).isFalse()
            assertThat(LoadedVariant.usesEnglish(listOf("fr", "es"), listOf("fr", "en"))).isFalse()
        }

        @Test
        fun `si la langue de paquet active a son lexique, le repli n'utilise pas l'anglais`() {
            assertThat(LoadedVariant.usesEnglish(listOf("es"), listOf("fr", "en", "es"))).isFalse()
        }

        @Test
        fun `un anglais actif dont le lexique manque ne sert pas`() {
            assertThat(LoadedVariant.usesEnglish(listOf("fr", "en"), listOf("fr"))).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la variante chargée n'est pas rechargée`() {
            val loaded = LoadedVariant()
            loaded.load(EnglishVariant.UK)

            assertThat(loaded.isOutdated(EnglishVariant.UK)).isFalse()
            assertThat(loaded.isOutdated(EnglishVariant.UK, englishUsed = true)).isFalse()
            assertThat(loaded.isOutdated(EnglishVariant.UK, englishUsed = false)).isFalse()
        }

        @Test
        fun `sans anglais chargé, le repli ne l'utilise pas`() {
            assertThat(LoadedVariant.usesEnglish(listOf("es"), listOf("fr"))).isFalse()
            assertThat(LoadedVariant.usesEnglish(listOf("en"), emptyList())).isFalse()
            assertThat(LoadedVariant.usesEnglish(emptyList(), listOf("fr", "en"))).isTrue()
        }

        @Test
        fun `une langue active absente des lexiques déclenche le repli`() {
            assertThat(LoadedVariant.usesEnglish(listOf("fr"), listOf("en"))).isTrue()
        }
    }
}
