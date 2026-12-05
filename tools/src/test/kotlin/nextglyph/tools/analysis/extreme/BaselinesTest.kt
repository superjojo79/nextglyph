package nextglyph.tools.analysis.extreme

import nextglyph.engine.adapt.DistributionSource
import nextglyph.engine.layout.LayoutKind
import nextglyph.tools.analysis.WordListLoader
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.data.Offset
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class BaselinesTest {

    private val lexicon = WordListLoader.load(listOf("the\t1000", "to\t500", "tea\t100", "zoo\t1").asSequence(), "en")
    private val source = DistributionSource(lexicon::distribution)

    private fun calm(prefix: String): CalmBaseline = CalmBaseline(LayoutKind.QWERTY).also { it.prepare(prefix, lexicon.distribution(prefix), source) }

    @Nested
    inner class HappyPath {
        @Test
        fun `la largeur effective est le côté du carré de même surface`() {
            assertThat(effectiveWidth(40.0, 40.0)).isEqualTo(40.0)
            assertThat(effectiveWidth(36.0, 36.0)).isEqualTo(36.0)
            assertThat(effectiveWidth(72.0, 18.0)).isCloseTo(36.0, Offset.offset(1e-12))
        }

        @Test
        fun `la cible mesure la distance entre deux centres en dp`() {
            val a = Target(0.0, 0.0, 30.0, 40.0)
            val b = Target(3.0, 4.0, 10.0, 10.0)

            assertThat(a.distanceTo(b)).isEqualTo(5.0)
            assertThat(a.width).isCloseTo(Math.sqrt(1200.0), Offset.offset(1e-12))
        }

        @Test
        fun `l'AZERTY compact au repos donne la cible de chaque lettre`() {
            val azerty = CompactBaseline(LayoutKind.AZERTY)

            val a = azerty.target('a')!!
            val q = azerty.target('q')!!

            // « a » : première touche de 36 dp, rangée 1.
            assertThat(a.x).isCloseTo(18.0, Offset.offset(1e-3))
            assertThat(a.y).isCloseTo(19.0, Offset.offset(1e-3))
            assertThat(a.w).isCloseTo(36.0, Offset.offset(1e-3))
            assertThat(a.h).isCloseTo(38.0, Offset.offset(1e-3))
            // « q » : première touche de la rangée 2.
            assertThat(q.y).isCloseTo(57.0, Offset.offset(1e-3))
            assertThat(azerty.hasLetter('a')).isTrue()
        }

        @Test
        fun `la touche espace est celle de la rangée du bas`() {
            val space = CompactBaseline(LayoutKind.AZERTY).space

            // ?123 (1 u) + 6 lettres de 0,9 u = 6,4 u, puis l'espace de 1,6 u.
            assertThat(space.x).isCloseTo(7.2 * 36.0, Offset.offset(1e-3))
            assertThat(space.w).isCloseTo(1.6 * 36.0, Offset.offset(1e-3))
            assertThat(space.y).isCloseTo(2.5 * 38.0, Offset.offset(1e-3))
        }

        @Test
        fun `la lettre sous un point est celle de la touche au repos`() {
            val azerty = CompactBaseline(LayoutKind.AZERTY)
            val qwerty = CompactBaseline(LayoutKind.QWERTY)

            assertThat(azerty.letterAt(18.0, 19.0)).isEqualTo('a')
            assertThat(azerty.letterAt(18.0 + 36.0, 19.0)).isEqualTo('z')
            assertThat(qwerty.letterAt(18.0, 19.0)).isEqualTo('q')
        }

        @Test
        fun `Calme renforcé agrandit la touche probable par rapport à une touche improbable`() {
            val calm = calm("t")

            val h = calm.target('h')!!
            val q = calm.target('q')!!

            assertThat(h.w).isGreaterThan(q.w)
        }

        @Test
        fun `Calme renforcé décode le centre d'une touche en cette touche`() {
            val calm = calm("t")
            val h = calm.target('h')!!

            assertThat(calm.decode(h.x, h.y)).isEqualTo('h')
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `l'apostrophe et un caractère inconnu n'ont pas de cible compacte`() {
            val azerty = CompactBaseline(LayoutKind.AZERTY)

            assertThat(azerty.target('\'')).isNull()
            assertThat(azerty.hasLetter('\'')).isFalse()
            assertThat(azerty.target('é')).isNull()
        }

        @Test
        fun `une touche de fonction n'est pas une lettre`() {
            val azerty = CompactBaseline(LayoutKind.AZERTY)

            // Rangée 3, première touche : ?123.
            assertThat(azerty.letterAt(10.0, 2.5 * 38.0)).isNull()
        }

        @Test
        fun `Calme renforcé ne connaît pas l'apostrophe`() {
            assertThat(calm("t").target('\'')).isNull()
        }

        @Test
        fun `Calme renforcé décode une touche de fonction en aucune lettre`() {
            val calm = calm("t")

            assertThat(calm.decode(10.0, 2.5 * 38.0)).isNull()
        }

        @Test
        fun `un préfixe inconnu laisse Calme renforcé calculer sans erreur`() {
            val calm = calm("zzz")

            assertThat(calm.target('a')).isNotNull()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `un point hors du clavier est ramené au bord`() {
            val azerty = CompactBaseline(LayoutKind.AZERTY)

            assertThat(azerty.letterAt(-50.0, -50.0)).isEqualTo('a')
            assertThat(azerty.letterAt(1000.0, -1.0)).isEqualTo('p')
            assertThat(calm("t").decode(-50.0, -50.0)).isEqualTo('q')
        }

        @Test
        fun `la largeur du clavier est de 360 dp et la hauteur de rangée de 38 dp`() {
            assertThat(CompactBaseline.WIDTH_DP).isEqualTo(360.0)
            assertThat(CompactBaseline.ROW_HEIGHT_DP).isEqualTo(38.0)
            assertThat(CompactBaseline.APOSTROPHE_ID).isEqualTo(2.0)
        }

        @Test
        fun `au début du mot Calme renforcé donne des cibles pour les 26 lettres`() {
            val calm = calm("")

            assertThat(('a'..'z').count { calm.target(it) != null }).isEqualTo(26)
        }

        @Test
        fun `la cible est celle du dernier préfixe préparé`() {
            val calm = CalmBaseline(LayoutKind.QWERTY)
            calm.prepare("t", lexicon.distribution("t"), source)
            val afterT = calm.target('h')!!.w
            calm.prepare("z", lexicon.distribution("z"), source)
            val afterZ = calm.target('h')!!.w

            assertThat(afterT).isNotEqualTo(afterZ)
        }
    }
}
