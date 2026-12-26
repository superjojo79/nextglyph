package nextglyph.engine.extreme

import nextglyph.engine.adapt.DistributionSource
import nextglyph.engine.adapt.TapSpatialModel
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.predict.Prudence
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeKeyboardTest {

    private val layout = ExtremeLayouts.of(ExtremeLayoutKind.ALPHABETIC, LayoutKind.AZERTY)
    private val geometry = KeyboardGeometry.compute(layout, 360f, 38f, 0f)

    /** Après `a`, seul `b` (9996) ou `c` (4) est possible ; après `d`, `e` (9999) ou `z` (1). */
    private val lexicon = LexiconFixtures.lexicon(listOf("ab" to 9_996L, "ac" to 4L, "de" to 9_999L, "dz" to 1L, "f" to 50L))
    private val source = DistributionSource { lexicon.distribution(it) }

    private fun keyboard() = ExtremeKeyboard(layout).also { it.setSource(source, 0L) }

    private fun mask(letters: String): Int = letters.fold(0) { acc, c -> acc or (1 shl AlphabeticGrid.indexOf(c)) }

    private fun ExtremeKeyboard.settle(at: Long = 1000L) {
        advance(at, 1f)
        advance(at + 1000L, 1f)
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `une lettre rare mais attendue reste active à toutes les prudences, comme le s d'attestation`() {
            // Proportions mesurées en français seul : après `atte`, le `s` pèse 0,19 % de la masse.
            val french = LexiconFixtures.lexicon(listOf("attends" to 9_981L, "attestation" to 19L))
            for (prudence in Prudence.entries) {
                val keyboard = ExtremeKeyboard(layout)
                keyboard.setSource(DistributionSource { french.distribution(it) }, 0L)
                keyboard.setPrudence(prudence, 0L)

                keyboard.onPrefix("atte", 0L)

                assertThat(keyboard.activeMask and mask("s")).describedAs("%s", prudence).isNotZero()
            }
        }

        @Test
        fun `le modèle spatial installé est utilisé par le décodage`() {
            val keyboard = ExtremeKeyboard(layout)
            val out = ExtremeDecoding()
            val model = object : TapSpatialModel {
                override fun offsetX(letter: Char) = if (letter == 'b') 0.2f else 0f
                override fun offsetY(letter: Char) = 0f
                override fun sigmaScaleX(letter: Char) = 1f
                override fun sigmaScaleY(letter: Char) = 1f
            }
            keyboard.setFree(FreeMode.WORD, 0L)

            assertThat(keyboard.spatialModel).isSameAs(TapSpatialModel.NONE)
            keyboard.decode(42f, 19f, geometry, out)
            assertThat(out.key?.label).isEqualTo("b")

            keyboard.spatialModel = model
            keyboard.decode(42f, 19f, geometry, out)
            assertThat(out.key?.label).isEqualTo("a")
        }

        @Test
        fun `le début de mot est celui d'un préfixe vide`() {
            val keyboard = keyboard()

            assertThat(keyboard.isWordStart).isFalse()
            keyboard.onPrefix("", 0L)
            assertThat(keyboard.isWordStart).isTrue()
            keyboard.onPrefix("a", 10L)
            assertThat(keyboard.isWordStart).isFalse()
            keyboard.onPrefix(null, 20L)
            assertThat(keyboard.isWordStart).isFalse()
        }
        @Test
        fun `la source et les lettres protégées installées sont relues`() {
            val keyboard = keyboard()
            val protection = ProtectedLetters { 0 }

            keyboard.setProtection(protection, 0L)

            assertThat(keyboard.source).isSameAs(source)
            assertThat(keyboard.protection).isSameAs(protection)
        }

        @Test
        fun `une image en attente est signalée avec sa date`() {
            val keyboard = keyboard()

            keyboard.onPrefix("a", 1000L)

            assertThat(keyboard.hasPendingUpdate).isTrue()
            assertThat(keyboard.nextUpdateTimeMs).isGreaterThanOrEqualTo(1000L)
            assertThat(keyboard.advance(1000L, 1f)).isTrue()
            assertThat(keyboard.advance(1100L, 1f)).isFalse()
        }

        @Test
        fun `le décodage retourne vrai dans le clavier et faux dehors`() {
            val keyboard = keyboard()

            assertThat(keyboard.decode(20f, 19f, geometry, ExtremeDecoding())).isTrue()
            assertThat(keyboard.decode(-1f, 19f, geometry, ExtremeDecoding())).isFalse()
        }

        @Test
        fun `la lettre la plus probable a l'opacité et le libellé de la formule`() {
            val keyboard = keyboard()
            val config = keyboard.config
            val a = config.adaptation

            keyboard.onPrefix("d", 1000L)
            keyboard.settle()

            val opacity = 1f - config.profile.opacityStrength * (1f - (a.opacityBase + a.opacitySlope))
            val label = 1f + config.profile.labelStrength * (config.labelGrowthBase + config.labelGrowthSlope)
            assertThat(keyboard.frame.opacity(0, 4)).isCloseTo(opacity, within(1e-4f))
            assertThat(keyboard.frame.labelScale(0, 4)).isCloseTo(label, within(1e-4f))
            assertThat(keyboard.overflow(0, 4)).isCloseTo(config.overflow, within(1e-4f))
        }

        @Test
        fun `une lettre de poids partiel suit la racine de son poids relatif`() {
            val keyboard = keyboard()
            val config = keyboard.config
            val a = config.adaptation
            val s = kotlin.math.sqrt(4.0 / 9996.0).toFloat()

            keyboard.onPrefix("a", 1000L)
            keyboard.settle()

            val opacity = 1f - config.profile.opacityStrength * (1f - (a.opacityBase + a.opacitySlope * s))
            val label = 1f + config.profile.labelStrength * (config.labelGrowthBase + config.labelGrowthSlope * s)
            assertThat(keyboard.frame.opacity(0, 2)).isCloseTo(opacity, within(1e-3f))
            assertThat(keyboard.frame.labelScale(0, 2)).isCloseTo(label, within(1e-3f))
        }

        @Test
        fun `le début de mot module à demi-intensité`() {
            val keyboard = keyboard()
            val config = keyboard.config
            val a = config.adaptation

            keyboard.onPrefix("", 1000L)
            keyboard.settle()

            // `a` et `d` ont la même masse : poids relatif 1.
            val opacity = 1f - config.profile.opacityStrength * a.wordStartIntensity * (1f - (a.opacityBase + a.opacitySlope))
            assertThat(keyboard.frame.opacity(0, 0)).isCloseTo(opacity, within(1e-4f))
        }

        @Test
        fun `la touche de ponctuation reste active et au repos`() {
            val keyboard = keyboard()

            keyboard.onPrefix("a", 1000L)
            keyboard.settle()

            assertThat(keyboard.isActive(2, 8)).isTrue()
            assertThat(keyboard.frame.opacity(2, 8)).isEqualTo(1f)
            assertThat(keyboard.frame.labelScale(2, 8)).isEqualTo(1f)
        }

        @Test
        fun `un tap hors de la case de la ponctuation n'écrit jamais un signe`() {
            val keyboard = keyboard()
            val out = ExtremeDecoding()
            keyboard.onPrefix("a", 1000L)

            // Case de `z`, juste à gauche de la touche de ponctuation (neuf cases de 40 px).
            keyboard.decode(40f * 7.9f, 38f * 2.5f, geometry, out)
            assertThat(out.key?.label).isNotEqualTo("'")
            keyboard.decode(40f * 8.5f, 38f * 2.5f, geometry, out)
            assertThat(out.key?.label).isEqualTo("'")
        }

        @Test
        fun `les lettres protégées posées après le préfixe sont prises en compte`() {
            val keyboard = keyboard()
            keyboard.onPrefix("a", 0L)

            keyboard.setProtection({ mask("z") }, 10L)

            assertThat(keyboard.activeMask).isEqualTo(mask("bcz'"))
        }

        @Test
        fun `la Prudence changée après le préfixe est prise en compte`() {
            val keyboard = keyboard()
            keyboard.onPrefix("a", 0L)

            keyboard.setPrudence(Prudence.BOLD, 10L)

            assertThat(keyboard.activeMask).isEqualTo(mask("b'"))
        }

        @Test
        fun `après un nouveau champ, le même préfixe est recalculé`() {
            val keyboard = keyboard()
            keyboard.onPrefix("a", 0L)

            keyboard.reset()
            keyboard.onPrefix("a", 10L)

            assertThat(keyboard.activeMask).isEqualTo(mask("bc'"))
        }

        @Test
        fun `un clavier neuf a toutes les lettres actives, au repos`() {
            val keyboard = ExtremeKeyboard(layout)

            assertThat(keyboard.activeMask).isEqualTo(AlphabeticGrid.FULL_MASK)
            assertThat(keyboard.activeCount).isEqualTo(27)
            assertThat(keyboard.frame.isRest).isTrue()
            assertThat(keyboard.free).isEqualTo(FreeMode.MAGIC)
            assertThat(keyboard.prudence).isEqualTo(Prudence.NORMAL)
        }

        @Test
        fun `un préfixe désactive les lettres impossibles`() {
            val keyboard = keyboard()

            keyboard.onPrefix("a", 1000L)

            assertThat(keyboard.activeMask).isEqualTo(mask("bc'"))
            assertThat(keyboard.isActive(0, 1)).isTrue()
            assertThat(keyboard.isActive(0, 3)).isFalse()
        }

        @Test
        fun `le début de mot ne désactive aucune lettre mais module de moitié`() {
            val keyboard = keyboard()

            keyboard.onPrefix("", 1000L)
            keyboard.settle()

            assertThat(keyboard.activeMask).isEqualTo(AlphabeticGrid.FULL_MASK)
            assertThat(keyboard.frame.isRest).isFalse()
            assertThat(keyboard.frame.opacity(0, 0)).isGreaterThan(0.8f)
        }

        @Test
        fun `après animation, une lettre inactive n'a plus de fond et un libellé réduit`() {
            val keyboard = keyboard()

            keyboard.onPrefix("a", 1000L)
            keyboard.settle()

            assertThat(keyboard.frame.opacity(0, 0)).isZero()
            assertThat(keyboard.frame.labelScale(0, 0)).isEqualTo(0.9f)
            assertThat(keyboard.frame.opacity(0, 1)).isGreaterThan(0.6f)
            assertThat(keyboard.frame.labelScale(0, 1)).isGreaterThan(1f)
        }

        @Test
        fun `les touches ne bougent pas, les largeurs restent celles du repos`() {
            val keyboard = keyboard()

            keyboard.onPrefix("a", 1000L)
            keyboard.settle()

            assertThat(keyboard.frame.widthsByRow()).isEqualTo(layout.restWidths())
        }

        @Test
        fun `le décodage utilise aussitôt l'état logique`() {
            val keyboard = keyboard()
            val out = ExtremeDecoding()

            keyboard.onPrefix("a", 1000L)
            keyboard.decode(40f * 0.5f, 19f, geometry, out)

            assertThat(out.key?.label).isEqualTo("b")
            assertThat(out.redistributed).isTrue()
        }

        @Test
        fun `le débordement est proportionnel à la croissance du libellé`() {
            val keyboard = keyboard()

            keyboard.onPrefix("d", 1000L)
            keyboard.settle()

            assertThat(keyboard.overflow(0, 4)).isGreaterThan(0f).isLessThanOrEqualTo(keyboard.config.overflow)
            assertThat(keyboard.overflow(0, 0)).isZero()
        }

        @Test
        fun `les touches de la zone sont indexées à plat`() {
            val keyboard = keyboard()

            assertThat(keyboard.zoneSize).isEqualTo(27)
            assertThat(keyboard.zoneKey(10).label).isEqualTo("k")
            assertThat(keyboard.zoneRow(10)).isEqualTo(1)
            assertThat(keyboard.zoneKeyIndex(10)).isEqualTo(1)
            assertThat(keyboard.isZoneActive(10)).isTrue()
        }

        @Test
        fun `la Prudence audacieuse désactive davantage que la prudente`() {
            val cautious = keyboard().also { it.setPrudence(Prudence.CAUTIOUS, 0L) }
            val bold = keyboard().also { it.setPrudence(Prudence.BOLD, 0L) }

            cautious.onPrefix("a", 0L)
            bold.onPrefix("a", 0L)

            assertThat(cautious.activeMask).isEqualTo(mask("bc'"))
            assertThat(bold.activeMask).isEqualTo(mask("b'"))
        }

        @Test
        fun `les lettres protégées restent actives`() {
            val keyboard = keyboard()

            keyboard.setProtection({ mask("z") }, 0L)
            keyboard.onPrefix("a", 1000L)

            assertThat(keyboard.activeMask).isEqualTo(mask("bcz'"))
        }

        @Test
        fun `✦ rend toutes les lettres actives au repos`() {
            val keyboard = keyboard()
            keyboard.onPrefix("a", 1000L)
            keyboard.settle()

            keyboard.setFree(FreeMode.WORD, 3000L)
            keyboard.settle(3000L)

            assertThat(keyboard.activeMask).isEqualTo(AlphabeticGrid.FULL_MASK)
            assertThat(keyboard.frame.isRest).isTrue()
            keyboard.setFree(FreeMode.MAGIC, 5000L)
            assertThat(keyboard.activeMask).isEqualTo(mask("bc'"))
        }

        @Test
        fun `un nouveau champ remet tout au repos immédiatement`() {
            val keyboard = keyboard()
            keyboard.onPrefix("a", 1000L)
            keyboard.setFree(FreeMode.LOCKED, 1000L)

            keyboard.reset()

            assertThat(keyboard.free).isEqualTo(FreeMode.MAGIC)
            assertThat(keyboard.activeMask).isEqualTo(AlphabeticGrid.FULL_MASK)
            assertThat(keyboard.frame.isRest).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `sans source, toutes les lettres restent actives`() {
            val keyboard = ExtremeKeyboard(layout)

            keyboard.onPrefix("a", 0L)

            assertThat(keyboard.activeMask).isEqualTo(AlphabeticGrid.FULL_MASK)
            assertThat(keyboard.frame.isRest).isTrue()
        }

        @Test
        fun `un préfixe nul ou inconnu laisse toutes les lettres actives`() {
            val keyboard = keyboard()

            keyboard.onPrefix(null, 0L)
            assertThat(keyboard.activeMask).isEqualTo(AlphabeticGrid.FULL_MASK)
            keyboard.onPrefix("qq", 10L)
            assertThat(keyboard.activeMask).isEqualTo(AlphabeticGrid.FULL_MASK)
        }

        @Test
        fun `un mot fini, que rien ne prolonge, laisse toutes les lettres actives`() {
            val keyboard = keyboard()

            keyboard.onPrefix("f", 0L)

            assertThat(keyboard.activeMask).isEqualTo(AlphabeticGrid.FULL_MASK)
        }

        @Test
        fun `retirer la source rétablit toutes les lettres`() {
            val keyboard = keyboard()
            keyboard.onPrefix("a", 0L)

            keyboard.setSource(null, 10L)

            assertThat(keyboard.activeMask).isEqualTo(AlphabeticGrid.FULL_MASK)
        }

        @Test
        fun `un masque protégé hors grille est ignoré`() {
            val keyboard = keyboard()

            keyboard.setProtection({ 1 shl 30 }, 0L)
            keyboard.onPrefix("a", 0L)

            assertThat(keyboard.activeMask and AlphabeticGrid.FULL_MASK.inv()).isZero()
        }

        @Test
        fun `la touche de fonction n'est pas une lettre de la zone`() {
            val keyboard = keyboard()

            assertThat(keyboard.isActive(3, 0)).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `la première case est une lettre active au repos`() {
            assertThat(keyboard().isZoneActive(0)).isTrue()
        }

        @Test
        fun `un emplacement vide n'est jamais actif`() {
            val classic = ExtremeKeyboard(ExtremeLayouts.of(ExtremeLayoutKind.CLASSIC, LayoutKind.AZERTY))
            val empties = (0 until classic.zoneSize).filter { classic.zoneKey(it).kind == nextglyph.engine.layout.KeyKind.EMPTY }

            assertThat(empties).allSatisfy { assertThat(classic.isZoneActive(it)).isFalse() }
        }

        @Test
        fun `un même préfixe ne recalcule rien`() {
            val keyboard = keyboard()
            keyboard.onPrefix("a", 1000L)
            keyboard.settle()

            keyboard.onPrefix("a", 5000L)

            assertThat(keyboard.hasPendingUpdate).isFalse()
        }

        @Test
        fun `un même état de ✦ ou de Prudence est sans effet`() {
            val keyboard = keyboard()
            keyboard.onPrefix("a", 0L)
            keyboard.settle(0L)

            keyboard.setFree(FreeMode.MAGIC, 5000L)
            keyboard.setPrudence(Prudence.NORMAL, 5000L)

            assertThat(keyboard.hasPendingUpdate).isFalse()
        }

        @Test
        fun `l'image est gelée tant qu'un doigt est posé`() {
            val keyboard = keyboard()

            keyboard.pointerDown(0L)
            keyboard.onPrefix("a", 10L)
            keyboard.advance(2000L, 1f)
            assertThat(keyboard.frame.isRest).isTrue()
            assertThat(keyboard.pointersDown).isEqualTo(1)
            assertThat(keyboard.activeMask).isEqualTo(mask("bc'"))

            keyboard.pointerUp(2100L)
            keyboard.settle(2100L)
            assertThat(keyboard.frame.opacity(0, 0)).isZero()
        }

        @Test
        fun `annuler les pointeurs libère l'image`() {
            val keyboard = keyboard()
            keyboard.pointerDown(0L)

            keyboard.cancelPointers(5L)

            assertThat(keyboard.pointersDown).isZero()
        }

        @Test
        fun `une animation en cours est signalée puis terminée`() {
            val keyboard = keyboard()
            keyboard.onPrefix("a", 1000L)

            keyboard.advance(1000L, 1f)
            assertThat(keyboard.isAnimating).isTrue()
            assertThat(keyboard.nextUpdateTimeMs).isGreaterThanOrEqualTo(Long.MIN_VALUE)
            keyboard.advance(2000L, 1f)
            assertThat(keyboard.isAnimating).isFalse()
        }

        @Test
        fun `le débordement est nul sans croissance configurée`() {
            val flat = ExtremeKeyboard(layout, ExtremeConfig(labelGrowthBase = 0f, labelGrowthSlope = 0f))

            assertThat(flat.overflow(0, 0)).isZero()
        }
    }
}
