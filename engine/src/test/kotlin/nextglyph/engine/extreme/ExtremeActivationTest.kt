package nextglyph.engine.extreme

import nextglyph.engine.profile.AndroidInputConstants as C
import nextglyph.engine.profile.InputProfile
import nextglyph.engine.profile.InputProfileResolver
import nextglyph.engine.profile.ProfileLayout
import nextglyph.engine.profile.ProfileType
import nextglyph.engine.profile.ShortcutBar
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeActivationTest {

    private fun resolve(inputType: Int, imeOptions: Int = 0): InputProfile = InputProfileResolver.resolve(inputType, imeOptions, null)

    private val prose = resolve(C.TYPE_CLASS_TEXT)

    @Nested
    inner class HappyPath {
        @Test
        fun `un champ de texte libre est de la prose`() {
            assertThat(ExtremeActivation.isProse(prose)).isTrue()
        }

        @Test
        fun `un champ de texte libre multiligne est de la prose`() {
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_FLAG_MULTI_LINE))).isTrue()
        }

        @Test
        fun `l'incognito reste de la prose`() {
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_TEXT, C.IME_FLAG_NO_PERSONALIZED_LEARNING))).isTrue()
        }

        @Test
        fun `le mode est actif en portrait sans TalkBack dans un champ de prose`() {
            assertThat(ExtremeActivation.isActive(fieldAllowed = true, portrait = true, touchExploration = false)).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un mot de passe n'est pas de la prose`() {
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_PASSWORD))).isFalse()
        }

        @Test
        fun `les pavés ne sont pas de la prose`() {
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_NUMBER))).isFalse()
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_PHONE))).isFalse()
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_DATETIME))).isFalse()
        }

        @Test
        fun `un e-mail, une URL et un nom de personne ne sont pas de la prose`() {
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))).isFalse()
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_URI))).isFalse()
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_VARIATION_PERSON_NAME))).isFalse()
        }

        @Test
        fun `un champ sans suggestions n'est pas de la prose`() {
            assertThat(ExtremeActivation.isProse(resolve(C.TYPE_CLASS_TEXT or C.TYPE_TEXT_FLAG_NO_SUGGESTIONS))).isFalse()
        }

        @Test
        fun `chaque propriété du profil est nécessaire`() {
            assertThat(ExtremeActivation.isProse(prose.copy(type = ProfileType.EMAIL))).isFalse()
            assertThat(ExtremeActivation.isProse(prose.copy(layout = ProfileLayout.PASSWORD))).isFalse()
            assertThat(ExtremeActivation.isProse(prose.copy(readsText = false))).isFalse()
            assertThat(ExtremeActivation.isProse(prose.copy(suggestions = false))).isFalse()
            assertThat(ExtremeActivation.isProse(prose.copy(autocommit = false))).isFalse()
            assertThat(ExtremeActivation.isProse(prose.copy(adaptation = false))).isFalse()
            assertThat(ExtremeActivation.isProse(prose.copy(shortcutBar = ShortcutBar.URL))).isFalse()
        }

        @Test
        fun `le paysage, TalkBack ou un champ refusé désactivent le mode`() {
            assertThat(ExtremeActivation.isActive(fieldAllowed = true, portrait = false, touchExploration = false)).isFalse()
            assertThat(ExtremeActivation.isActive(fieldAllowed = true, portrait = true, touchExploration = true)).isFalse()
            assertThat(ExtremeActivation.isActive(fieldAllowed = false, portrait = true, touchExploration = false)).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `toutes les combinaisons des trois conditions, une seule active le mode`() {
            val results = listOf(true, false).flatMap { f ->
                listOf(true, false).flatMap { p -> listOf(true, false).map { t -> ExtremeActivation.isActive(f, p, t) } }
            }

            assertThat(results.count { it }).isEqualTo(1)
        }
    }
}
