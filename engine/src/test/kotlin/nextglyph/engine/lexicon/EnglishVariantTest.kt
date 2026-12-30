package nextglyph.engine.lexicon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class EnglishVariantTest {

    @Nested
    inner class HappyPath {
        @ParameterizedTest
        @ValueSource(strings = ["en-GB", "en-IE", "en-AU", "en-NZ", "en-ZA", "en-IN", "en_GB", "en-Latn-GB", "en-001", "en-150", "en-BE", "en-HK", "en-SG", "en-GB-u-ca-gregory"])
        fun `les régions à orthographe britannique`(locale: String) {
            assertThat(EnglishVariant.fromLocales(listOf(locale))).isEqualTo(EnglishVariant.UK)
        }

        @ParameterizedTest
        @ValueSource(strings = ["en-US", "en-CA", "en-PH", "en-PR", "en-GU", "en-VI", "en", "en-Latn", "en-u-ca-gregory", "fr-BE", "fr-GB"])
        fun `les autres locales prennent l'américain`(locale: String) {
            assertThat(EnglishVariant.fromLocales(listOf(locale))).isEqualTo(EnglishVariant.US)
        }

        @Test
        fun `le code enregistré se relit`() {
            assertThat(EnglishVariant.entries.map { EnglishVariant.fromCode(it.code) }).containsExactly(EnglishVariant.US, EnglishVariant.UK)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un code absent ou inconnu laisse le choix à la locale`() {
            assertThat(EnglishVariant.fromCode(null)).isNull()
            assertThat(EnglishVariant.fromCode("au")).isNull()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la première locale anglaise décide, et sans locale c'est l'américain`() {
            assertThat(EnglishVariant.fromLocales(listOf("fr-BE", "en-GB", "en-US"))).isEqualTo(EnglishVariant.UK)
            assertThat(EnglishVariant.fromLocales(listOf("en-US", "en-GB"))).isEqualTo(EnglishVariant.US)
            assertThat(EnglishVariant.fromLocales(emptyList())).isEqualTo(EnglishVariant.US)
            assertThat(EnglishVariant.fromLocales(listOf(""))).isEqualTo(EnglishVariant.US)
        }
    }
}
