package nextglyph.engine.training

import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfileResolver
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class TrainingFieldOptionsTest {

    private val own = "org.nextglyph"
    private val valid = "nextglyph.training:v1;disposition=normal;language=fr;calibration=on"

    private fun parse(options: String?, fieldPackage: String? = own, ownPackage: String = own) =
        TrainingFieldOptions.parse(options, fieldPackage, ownPackage)

    @Nested
    inner class HappyPath {
        @Test
        fun `les options encodées sont relues à l'identique, avec ou sans calibration`() {
            for (disposition in TrainingDisposition.entries) {
                for (calibrate in listOf(true, false)) {
                    val options = TrainingFieldOptions(disposition, "nl", calibrate)

                    assertThat(parse(options.encode())).isEqualTo(options)
                    assertThat(parse(options.encode())?.calibrate).isEqualTo(calibrate)
                }
            }
        }

        @Test
        fun `la forme encodée est stable`() {
            assertThat(TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", true).encode()).isEqualTo(valid)
            assertThat(TrainingFieldOptions(TrainingDisposition.EXTREME_ALPHABETIC, "es", false).encode())
                .isEqualTo("nextglyph.training:v1;disposition=extreme_alphabetic;language=es;calibration=off")
        }

        @Test
        fun `chaque disposition désigne sa disposition extrême`() {
            assertThat(TrainingDisposition.entries.map { it.extremeKind })
                .containsExactly(null, ExtremeLayoutKind.CLASSIC, ExtremeLayoutKind.ALPHABETIC)
        }

        @Test
        fun `la frappe ne compte pour un mode extrême que si le clavier affiche sa disposition`() {
            assertThat(TrainingDisposition.EXTREME_CLASSIC.isShownBy(ExtremeLayoutKind.CLASSIC)).isTrue()
            assertThat(TrainingDisposition.NORMAL.isShownBy(null)).isTrue()
            // TalkBack ou le paysage : le clavier normal est affiché à la place.
            assertThat(TrainingDisposition.EXTREME_CLASSIC.isShownBy(null)).isFalse()
            assertThat(TrainingDisposition.EXTREME_ALPHABETIC.isShownBy(null)).isFalse()
            assertThat(TrainingDisposition.EXTREME_ALPHABETIC.isShownBy(ExtremeLayoutKind.CLASSIC)).isFalse()
            assertThat(TrainingDisposition.NORMAL.isShownBy(ExtremeLayoutKind.CLASSIC)).isFalse()
        }

        @Test
        fun `une séance dont la langue a été retirée des réglages n'est plus proposée`() {
            val options = TrainingFieldOptions(TrainingDisposition.NORMAL, "en", true)

            assertThat(options.isOffered(listOf("fr", "en"))).isTrue()
            assertThat(options.isOffered(listOf("fr"))).isFalse()
        }

        @Test
        fun `le profil d'entraînement ne corrige, ne propose et n'apprend rien`() {
            val profile = InputProfileResolver.resolve(C.TYPE_CLASS_TEXT, 0, null)

            val training = profile.forTraining()

            assertThat(training.suggestions).isFalse()
            assertThat(training.autocommit).isFalse()
            assertThat(training.learning).isFalse()
            assertThat(training.incognito).isTrue()
            assertThat(training.contactsPriority).isFalse()
            // La frappe reste celle du vrai clavier.
            assertThat(training.adaptation).isEqualTo(profile.adaptation).isTrue()
            assertThat(training.readsText).isEqualTo(profile.readsText)
            assertThat(training.layout).isEqualTo(profile.layout)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un champ d'une autre application ne déclenche rien`() {
            assertThat(parse(valid, fieldPackage = "com.example.autre")).isNull()
            assertThat(parse(valid, fieldPackage = null)).isNull()
            assertThat(parse(valid, fieldPackage = "", ownPackage = "")).isNull()
        }

        @Test
        fun `des options absentes, étrangères ou incomplètes sont ignorées`() {
            for (options in listOf(
                null,
                "",
                "autre",
                valid.replace(":v1", ":v2"),
                valid.substringBeforeLast(';'),
                "$valid;x=1",
                valid.replace("disposition=normal", "disposition=inconnue"),
                valid.replace("disposition=", "layout="),
                valid.replace("language=fr", "language=français"),
                valid.replace("language=", "langue="),
                valid.replace("calibration=on", "calibration=peut-être"),
                valid.replace("calibration=", "calibrate="),
            )) {
                assertThat(parse(options)).describedAs("$options").isNull()
            }
        }

        @Test
        fun `le service refuse un autre paquet, un autre uid et des options invalides, puis le champ ordinaire suivant`() {
            fun accept(options: String? = valid, fieldPackage: String = own, callerUid: Int? = 10_001) =
                TrainingFieldOptions.accept(options, fieldPackage, callerUid, own, 10_001)

            assertThat(accept()).isEqualTo(TrainingFieldOptions(TrainingDisposition.NORMAL, "fr", true))
            assertThat(accept(fieldPackage = "com.example.autre")).isNull()
            // Une autre application qui se donne le nom de paquet de NextGlyph.
            assertThat(accept(callerUid = 10_002)).isNull()
            assertThat(accept(callerUid = null)).isNull()
            assertThat(accept(options = "nextglyph.training:v1;disposition=normal")).isNull()
            assertThat(accept(options = null)).isNull()
        }

        @Test
        fun `une langue mal formée est refusée à la construction`() {
            assertThatThrownBy { TrainingFieldOptions(TrainingDisposition.NORMAL, "f", true) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("« f »")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les codes de langue ont deux ou trois lettres`() {
            assertThat(parse(valid.replace("language=fr", "language=ast"))?.language).isEqualTo("ast")
            assertThat(parse(valid.replace("language=fr", "language=abcd"))).isNull()
        }

        @Test
        fun `un nom de disposition inconnu ou absent ne désigne rien`() {
            assertThat(TrainingDisposition.of(null)).isNull()
            assertThat(TrainingDisposition.of("NORMAL")).isNull()
            assertThat(TrainingDisposition.of("extreme_classic")).isEqualTo(TrainingDisposition.EXTREME_CLASSIC)
        }
    }
}
