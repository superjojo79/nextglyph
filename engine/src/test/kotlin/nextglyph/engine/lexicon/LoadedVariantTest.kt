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
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans chargement demandé, toute variante est à charger`() {
            assertThat(LoadedVariant().isOutdated(EnglishVariant.US)).isTrue()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la variante chargée n'est pas rechargée`() {
            val loaded = LoadedVariant()
            loaded.load(EnglishVariant.UK)

            assertThat(loaded.isOutdated(EnglishVariant.UK)).isFalse()
        }
    }
}
