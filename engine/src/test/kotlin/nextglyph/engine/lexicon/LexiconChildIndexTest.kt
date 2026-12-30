package nextglyph.engine.lexicon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Index des enfants d'un nœud très fourni (issue #104, coût) : mêmes réponses qu'avec la lecture un à un. */
class LexiconChildIndexTest {

    /** Lexique dont le nœud [prefix] a une lettre par caractère de [children]. */
    private fun lexicon(children: String, prefix: String = "a"): Lexicon {
        val builder = LexiconBuilder("fr")
        for ((i, c) in children.withIndex()) builder.add("$prefix$c", 10L + i)
        return builder.build()
    }

    private val many = "bcdefgh".take(Lexicon.INDEXED_CHILDREN)
    private val few = many.drop(1)

    @Nested
    inner class HappyPath {
        @Test
        fun `un nœud fourni est indexé à la première descente et répond pareil ensuite`() {
            val lexicon = lexicon(many)
            assertThat(lexicon.indexedBlocks).isZero()

            val first = many.map { lexicon.prefixMass("a$it") }

            assertThat(lexicon.indexedBlocks).isEqualTo(1)
            assertThat(many.map { lexicon.prefixMass("a$it") }).isEqualTo(first)
            assertThat(first).isSorted.doesNotContain(0.0)
        }

        @Test
        fun `deux nœuds fournis ont chacun leur index`() {
            val builder = LexiconBuilder("fr")
            for (c in many) {
                builder.add("a$c", 3)
                builder.add("e$c", 5)
            }
            val lexicon = builder.build()

            assertThat(lexicon.prefixMass("ab")).isCloseToQuantized(3.0)
            assertThat(lexicon.prefixMass("eb")).isCloseToQuantized(5.0)
            assertThat(lexicon.indexedBlocks).isEqualTo(2)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un enfant absent ou hors alphabet est inconnu, avant comme après l'indexation`() {
            val lexicon = lexicon(many)

            repeat(2) {
                assertThat(lexicon.prefixMass("az")).isZero()
                assertThat(lexicon.prefixMass("a?")).isZero()
                assertThat(lexicon.distribution("az")).isEqualTo(Distribution.UNKNOWN)
            }
            assertThat(lexicon.indexedBlocks).isEqualTo(1)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sous le seuil, aucun index n'est construit`() {
            val lexicon = lexicon(few)

            for (c in few) assertThat(lexicon.prefixMass("a$c")).isPositive()
            assertThat(lexicon.prefixMass("az")).isZero()

            assertThat(lexicon.indexedBlocks).isZero()
        }

        @Test
        fun `le nombre d'index est borné et les réponses restent justes au-delà`() {
            val letters = 'a'..'z'
            val prefixes = letters.flatMap { a -> letters.flatMap { b -> letters.map { c -> "$a$b$c" } } }.take(Lexicon.MAX_INDEXED_BLOCKS + 60)
            val builder = LexiconBuilder("fr")
            for (prefix in prefixes) for (c in many) builder.add("$prefix$c", 7)
            val lexicon = builder.build()

            for (prefix in prefixes) {
                assertThat(lexicon.prefixMass("${prefix}b")).isCloseToQuantized(7.0)
                assertThat(lexicon.prefixMass("${prefix}z")).isZero()
            }

            assertThat(lexicon.indexedBlocks).isEqualTo(Lexicon.MAX_INDEXED_BLOCKS)
        }
    }

    private fun org.assertj.core.api.AbstractDoubleAssert<*>.isCloseToQuantized(value: Double) =
        isCloseTo(value, org.assertj.core.api.Assertions.within(value * 7e-4))
}
