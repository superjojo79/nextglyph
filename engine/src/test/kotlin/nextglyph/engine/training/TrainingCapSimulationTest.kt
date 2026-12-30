package nextglyph.engine.training

import nextglyph.engine.adapt.TapDecoder
import nextglyph.engine.adapt.TapDecoding
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.learn.SpatialModel
import nextglyph.engine.predict.PredictionSettings
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.util.Random

/**
 * Justification du plafond [TrainingCalibration.MAX_SAMPLES_PER_KEY] (issue #107) par simulation, avec le vrai
 * modèle spatial et le vrai décodeur, sans modèle de langue.
 *
 * Utilisateurs simulés : un biais propre à chaque lettre et une dispersion, identiques à chaque tirage de la même
 * graine. Deux recopies : **fidèle** (on recopie comme on tape) et **contraire** (le pire cas : on recopie avec le
 * biais opposé à celui qu'on aura ensuite). L'erreur est la part de frappes naturelles décodées sur une autre lettre.
 *
 * Ce sont des utilisateurs simulés : les chiffres comparent des plafonds entre eux, ils ne mesurent pas un gain réel.
 */
class TrainingCapSimulationTest {

    private val rest = KeyboardGeometry.compute(KeyboardLayouts.AZERTY, 360f, 52f)
    private val letters = rest.rows.flatten().filter { it.key.kind == KeyKind.LETTER }.associateBy { it.key.label[0] }

    private class User(val biasX: DoubleArray, val biasY: DoubleArray)

    private fun user(random: Random): User {
        // Biais commun à tout le clavier (le pouce tombe d'un côté) et écart propre à chaque lettre.
        val commonX = random.nextGaussian() * 0.12
        val commonY = 0.10 + random.nextGaussian() * 0.08
        return User(
            DoubleArray(26) { commonX + random.nextGaussian() * 0.07 },
            DoubleArray(26) { commonY + random.nextGaussian() * 0.07 },
        )
    }

    /** [count] frappes par lettre, biaisées de `sign` fois le biais de [user], dans [model]. */
    private fun feed(model: SpatialModel, user: User, count: Int, sign: Double, cap: Int, random: Random) {
        repeat(count) {
            for (letter in 'a'..'z') {
                if (model.sampleCount(letter) >= cap) continue
                val i = letter - 'a'
                model.stage(
                    letter,
                    sign * user.biasX[i] + random.nextGaussian() * SPREAD,
                    sign * user.biasY[i] + random.nextGaussian() * SPREAD,
                    PredictionSettings(),
                )
                model.confirm()
            }
        }
    }

    private fun errorRate(model: SpatialModel, user: User, random: Random): Double {
        val decoder = TapDecoder(KeyboardLayouts.AZERTY, spatial = model)
        val out = TapDecoding(KeyboardLayouts.AZERTY)
        var wrong = 0
        var total = 0
        for ((letter, rect) in letters) {
            val i = letter - 'a'
            repeat(TEST_TAPS) {
                val x = rect.centerX + (user.biasX[i] + random.nextGaussian() * SPREAD).toFloat() * rect.width
                val y = rect.centerY + (user.biasY[i] + random.nextGaussian() * SPREAD).toFloat() * rect.height
                if (!decoder.decode(x, y, rest, rest, null, out) || out.key?.label != letter.toString()) wrong++
                total++
            }
        }
        return wrong.toDouble() / total
    }

    /**
     * Part d'erreurs moyenne sur [USERS] utilisateurs après une recopie de [trained] frappes par lettre ([sign] : +1
     * fidèle, -1 contraire), plafonnée à [cap], puis [natural] frappes naturelles par lettre.
     */
    private fun error(cap: Int, natural: Int, sign: Double = 1.0, trained: Int = TRAINING_TAPS): Double {
        var sum = 0.0
        for (seed in 0 until USERS) {
            val user = user(Random(seed.toLong()))
            val model = SpatialModel()
            feed(model, user, trained, sign, cap, Random(1000L + seed))
            feed(model, user, natural, 1.0, Int.MAX_VALUE, Random(2000L + seed))
            sum += errorRate(model, user, Random(3000L + seed))
        }
        return sum / USERS
    }

    private val cap = TrainingCalibration.MAX_SAMPLES_PER_KEY

    /** Points d'erreur ajoutés (positif) ou retirés (négatif) par l'entraînement. */
    private fun effect(limit: Int, natural: Int, sign: Double): Double = error(limit, natural, sign) - error(0, natural, sign)

    @Nested
    inner class HappyPath {
        @Test
        fun `à froid le plafond garde les deux tiers du gain d'une recopie sans limite`() {
            val capped = -effect(cap, natural = 0, sign = 1.0)
            val unlimited = -effect(Int.MAX_VALUE, natural = 0, sign = 1.0)

            assertThat(capped).isGreaterThan(0.02).isGreaterThan(unlimited * 2 / 3)
        }

        @Test
        fun `une recopie fidèle ne nuit jamais ensuite à la frappe naturelle`() {
            for (natural in listOf(20, 100, 300)) assertThat(effect(cap, natural, 1.0)).isLessThan(0.002)
        }

        @Test
        fun `une recopie à moitié fidèle aide encore à froid`() {
            assertThat(effect(cap, natural = 0, sign = 0.5)).isLessThan(-0.01)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une recopie soignée, sans le biais habituel, coûte moins d'un point`() {
            for (natural in listOf(0, 20, 100)) assertThat(effect(cap, natural, 0.0)).isLessThan(0.01)
        }

        @Test
        fun `dans le pire cas, au biais inversé, le plafond limite le dommage`() {
            for (natural in listOf(0, 20, 100)) {
                assertThat(effect(cap, natural, -1.0)).isLessThan(effect(Int.MAX_VALUE, natural, -1.0))
            }
        }

        @Test
        fun `même ce dommage s'efface devant la frappe naturelle`() {
            assertThat(effect(cap, natural = 100, sign = -1.0)).isLessThan(0.015)
            assertThat(effect(cap, natural = 300, sign = -1.0)).isLessThan(0.005)
        }
    }

    @Nested
    inner class BoundaryValues {
        /** Une recopie de « abc » aux bords droits des touches, par le code de calibration réel. */
        private fun calibrate(model: SpatialModel): Int {
            val cells = KeyCells(rest)
            val taps = "abc".map { letter ->
                val rect = letters.getValue(letter)
                TrainingTap.normal(cells, rect.centerX + rect.width * 0.3f, rect.centerY, letter)
            }
            return TrainingCalibration.apply(listOf(CalibrationWord("abc", taps)), model)
        }

        private fun natural(count: Int): SpatialModel = SpatialModel().also { model ->
            repeat(count) {
                for (letter in "abc") model.stage(letter, 0.0, 0.0, PredictionSettings())
                model.confirm()
            }
        }

        @Test
        fun `avec assez de frappes naturelles l'entraînement ne change rien`() {
            val model = natural(cap)

            assertThat(calibrate(model)).isZero()
            assertThat(model.offsetX('a')).isZero()
            assertThat(model.sampleCount('a')).isEqualTo(cap)
        }

        @Test
        fun `à une frappe du plafond, une seule entre encore`() {
            val model = natural(cap - 1)

            assertThat(calibrate(model)).isEqualTo(3)
            assertThat(calibrate(model)).isZero()
            assertThat(model.sampleCount('a')).isEqualTo(cap)
        }
    }
    private companion object {
        const val USERS = 40
        const val TEST_TAPS = 40
        const val TRAINING_TAPS = 100
        const val SPREAD = 0.23
    }
}
