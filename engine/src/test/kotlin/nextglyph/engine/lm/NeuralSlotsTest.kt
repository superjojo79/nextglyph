package nextglyph.engine.lm

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NeuralSlotsTest {
    private val slots = NeuralSlots(setOf("fr", "en", "es"))

    @Nested
    inner class HappyPath {
        @Test
        fun `la premiere phrase d'une langue charge son modele une seule fois`() {
            assertThat(slots.use("fr")).isEqualTo(NeuralSlots.Change("fr", null))
            assertThat(slots.use("fr")).isNull()
            assertThat(slots.holds("fr")).isTrue()
        }

        @Test
        fun `une troisieme langue libere la moins recemment utilisee`() {
            slots.use("fr")
            slots.use("en")
            slots.use("fr")

            assertThat(slots.use("es")).isEqualTo(NeuralSlots.Change("es", "en"))
            assertThat(slots.holds("en")).isFalse()
            assertThat(slots.holds("fr")).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un chargement en échec rend la place et n'est pas redemandé`() {
            slots.use("fr")
            slots.fail("fr")

            assertThat(slots.holds("fr")).isFalse()
            assertThat(slots.use("fr")).isNull()
            slots.use("en")
            assertThat(slots.use("es")).isEqualTo(NeuralSlots.Change("es", null))
        }

        @Test
        fun `une capacite nulle est refusee`() {
            assertThatThrownBy { NeuralSlots(setOf("fr"), 0) }.hasMessageContaining("au moins un modèle")
        }

        @Test
        fun `une langue sans modele ne change rien`() {
            assertThat(slots.use("nl")).isNull()
            assertThat(slots.holds("nl")).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `avec une seule place chaque changement de langue remplace le modele`() {
            val single = NeuralSlots(setOf("fr", "en"), 1)
            single.use("fr")

            assertThat(single.use("en")).isEqualTo(NeuralSlots.Change("en", "fr"))
            assertThat(single.use("fr")).isEqualTo(NeuralSlots.Change("fr", "en"))
        }
    }
}
