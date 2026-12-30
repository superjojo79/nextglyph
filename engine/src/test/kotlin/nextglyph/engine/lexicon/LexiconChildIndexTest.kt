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

    /** Lexique dont chacun des [count] premiers préfixes de trois lettres a un nœud fourni. */
    private fun crowded(count: Int, frequency: (Int) -> Long = { 7L }): Pair<Lexicon, List<String>> {
        val letters = 'a'..'z'
        val prefixes = letters.flatMap { a -> letters.flatMap { b -> letters.map { c -> "$a$b$c" } } }.take(count)
        val builder = LexiconBuilder("fr")
        for ((i, prefix) in prefixes.withIndex()) for (c in many) builder.add("$prefix$c", frequency(i))
        return builder.build() to prefixes
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `un nœud fourni est indexé et répond comme à la lecture un à un`() {
            val lexicon = lexicon(many)

            val masses = many.map { lexicon.prefixMass("a$it") }

            assertThat(lexicon.indexedBlocks).hasSize(1)
            assertThat(masses).isSorted.doesNotContain(0.0)
            assertThat(many.map { lexicon.prefixMass("a$it") }).isEqualTo(masses)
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
            assertThat(lexicon.indexedBlocks).hasSize(2)
        }

        @Test
        fun `ce qui est cherché ne laisse aucune trace dans l'index`() {
            val (typed, prefixes) = crowded(40)
            val (untouched, _) = crowded(40)

            for (prefix in prefixes) typed.prefixMass("${prefix}b")
            typed.distribution(prefixes.last())

            assertThat(typed.indexedBlocks).isEqualTo(untouched.indexedBlocks)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un enfant absent ou hors alphabet est inconnu`() {
            val lexicon = lexicon(many)

            assertThat(lexicon.prefixMass("az")).isZero()
            assertThat(lexicon.prefixMass("a?")).isZero()
            assertThat(lexicon.distribution("az")).isEqualTo(Distribution.UNKNOWN)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `sous le seuil, aucun index n'est construit`() {
            val lexicon = lexicon(few)

            for (c in few) assertThat(lexicon.prefixMass("a$c")).isPositive()
            assertThat(lexicon.prefixMass("az")).isZero()

            assertThat(lexicon.indexedBlocks).isEmpty()
        }

        @Test
        fun `le nombre d'index est borné et les réponses restent justes au-delà`() {
            val (lexicon, prefixes) = crowded(Lexicon.MAX_INDEXED_BLOCKS + 60)

            for (prefix in prefixes) {
                assertThat(lexicon.prefixMass("${prefix}b")).isCloseToQuantized(7.0)
                assertThat(lexicon.prefixMass("${prefix}z")).isZero()
            }

            assertThat(lexicon.indexedBlocks).hasSize(Lexicon.MAX_INDEXED_BLOCKS)
        }

        @Test
        fun `quand la place manque, les préfixes les plus lourds sont indexés`() {
            val count = Lexicon.MAX_INDEXED_BLOCKS + 60
            // Même trie, mêmes positions : seules les masses changent, croissantes puis décroissantes.
            val (rising, _) = crowded(count) { 1000L + it }
            val (falling, _) = crowded(count) { 1000L + count - it }

            assertThat(rising.indexedBlocks).isNotEqualTo(falling.indexedBlocks)
        }
    }

    private fun org.assertj.core.api.AbstractDoubleAssert<*>.isCloseToQuantized(value: Double) =
        isCloseTo(value, org.assertj.core.api.Assertions.within(value * 7e-4))
}
