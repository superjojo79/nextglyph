package nextglyph.engine.training.game

import nextglyph.engine.layout.LayoutKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class RaceGhostTest {

    private val azerty = Ghost(listOf(100))
    private val qwerty = Ghost(listOf(200))
    private val reads = ArrayList<LayoutKind>()
    private val records = HashMap<LayoutKind, Ghost>()
    private val race = RaceGhost { letters ->
        reads += letters
        records[letters]
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `un ordre inchange garde le fantome lu au depart`() {
            records[LayoutKind.AZERTY] = azerty
            race.start(LayoutKind.AZERTY)

            assertThat(race.accept(LayoutKind.AZERTY)).isTrue()
            assertThat(race.accept(LayoutKind.AZERTY)).isTrue()

            assertThat(race.ghost).isSameAs(azerty)
            assertThat(race.letters).isEqualTo(LayoutKind.AZERTY)
            assertThat(reads).containsExactly(LayoutKind.AZERTY)
        }

        @Test
        fun `un ordre change avant la premiere frappe fait relire le fantome une fois`() {
            records[LayoutKind.AZERTY] = azerty
            records[LayoutKind.QWERTY] = qwerty
            race.start(LayoutKind.AZERTY)

            race.accept(LayoutKind.QWERTY)
            race.accept(LayoutKind.QWERTY)

            assertThat(race.ghost).isSameAs(qwerty)
            assertThat(reads).containsExactly(LayoutKind.AZERTY, LayoutKind.QWERTY)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un ordre qui change apres la premiere frappe est refuse sans relecture`() {
            records[LayoutKind.AZERTY] = azerty
            race.start(LayoutKind.AZERTY)
            race.accept(LayoutKind.AZERTY)

            assertThat(race.accept(LayoutKind.QWERTY)).isFalse()

            assertThat(race.ghost).isSameAs(azerty)
            assertThat(race.letters).isEqualTo(LayoutKind.AZERTY)
            assertThat(reads).containsExactly(LayoutKind.AZERTY)
        }

        @Test
        fun `le fantome du depart disparait si l'ordre retenu n'a pas de record`() {
            records[LayoutKind.AZERTY] = azerty
            race.start(LayoutKind.AZERTY)

            race.accept(LayoutKind.QWERTY)

            assertThat(race.ghost).isNull()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `avant le depart il n'y a ni ordre ni fantome`() {
            assertThat(race.ghost).isNull()
            assertThat(race.letters).isNull()
            assertThat(reads).isEmpty()
        }

        @Test
        fun `repartir libere l'ordre et relit le fantome`() {
            records[LayoutKind.QWERTY] = qwerty
            race.start(LayoutKind.AZERTY)
            race.accept(LayoutKind.AZERTY)

            race.start(LayoutKind.QWERTY)

            assertThat(race.letters).isNull()
            assertThat(race.ghost).isSameAs(qwerty)
            assertThat(race.accept(LayoutKind.QWERTY)).isTrue()
        }
    }
}
