package nextglyph.tools.wordlists

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.lexicon.AcceptedSpellings
import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.predict.PredictionSettings
import nextglyph.engine.predict.Predictor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path

/**
 * Anglais britannique sur les données réelles et le vrai moteur (issue #81). Ignoré tant que
 * `:tools:buildLexicons` n'a pas écrit les lexiques dans `build/lexicons`.
 */
class BritishRealDataTest {

    private fun uk(): Predictor {
        val dir = Path.of("build", "lexicons")
        val lexicon = dir.resolve("en-GB.nglx")
        val accepted = dir.resolve("en-GB.accepted.tsv")
        assumeTrue(Files.isRegularFile(lexicon) && Files.isRegularFile(accepted), "Lexiques non construits")
        val set = LexiconSet(
            listOf(Lexicon.load(ByteBuffer.wrap(Files.readAllBytes(lexicon)))),
            accepted = Files.readAllLines(accepted).let { AcceptedSpellings.parse(it.asSequence()) },
        )
        return Predictor(mapOf("en" to set), KeyboardLayouts.QWERTY)
    }

    private fun typed(text: String): String {
        val predictor = uk()
        return predictor.predict(text, predictor.initialLanguageState("en"), PredictionSettings()).inserted
    }

    @Nested
    inner class HappyPath {
        @ParameterizedTest
        @ValueSource(strings = ["grey", "honour", "saviour", "counsellor", "realise", "organise", "judgement"])
        fun `un mot britannique tapé juste reste tel quel`(word: String) {
            assertThat(typed("in his $word")).isEqualTo(word)
        }

        @ParameterizedTest
        @CsvSource("Manila", "Romania", "Greenville", "Danville")
        fun `un nom propre reste lui-même`(name: String) {
            assertThat(typed("I went to $name")).isEqualTo(name)
        }
    }

    @Nested
    inner class ErrorCases {
        @ParameterizedTest
        @ValueSource(strings = ["gray", "honor", "judgment", "advisor", "adapter", "hippie", "realize", "organization", "recognized"])
        fun `une graphie admise n'est changée en aucun autre mot`(word: String) {
            assertThat(typed("in his $word")).isEqualTo(word)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `une faute tapée avec un z va vers la forme en -ise`() {
            assertThat(typed("we recognizwd")).isEqualTo("recognised")
        }
    }
}
