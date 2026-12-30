package nextglyph.tools.training

import nextglyph.tools.wordlists.Language
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class PhraseRulesTest {

    private val words = setOf(
        "le", "chat", "dort", "dans", "un", "grand", "jardin", "et", "petit", "chien",
        "court", "vite", "ceci", "est", "une", "phrase", "de", "test", "the", "cat", "runs",
        "big", "garden", "know", "that", "sure", "today", "bien",
    )

    @Nested
    inner class HappyPath {

        @Test
        fun `une phrase simple et complète est acceptée`() {
            assertThat(PhraseRules.check("Le chat dort dans un grand jardin.", Language.FR, words))
                .isEqualTo(PhraseRules.Verdict.Accepted)
        }

        @Test
        fun `les majuscules accentuées en tête de phrase sont admises`() {
            assertThat(PhraseRules.structuralVerdict("Élève vite ce grand chien ici.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Accepted)
        }

        @Test
        fun `les apostrophes typographiques et espaces multiples sont nettoyés`() {
            assertThat(PhraseRules.clean("  l’école   dort. ")).isEqualTo("l'école dort.")
        }

        @Test
        fun `anglais - le pronom I et ses contractions gardent leur majuscule`() {
            assertThat(PhraseRules.check("I know that the cat runs today.", Language.EN, words))
                .isEqualTo(PhraseRules.Verdict.Accepted)
            assertThat(PhraseRules.check("I'm sure that the big cat runs.", Language.EN, words))
                .isEqualTo(PhraseRules.Verdict.Accepted)
        }

        @Test
        fun `le verdict structurel n'exige pas la liste de mots`() {
            assertThat(PhraseRules.structuralVerdict("Ceci est une phrase de test.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Accepted)
        }

        @Test
        fun `les listes de mots interdits couvrent les quatre langues`() {
            for (language in listOf(Language.FR, Language.EN, Language.ES, Language.NL)) {
                assertThat(BannedWords.of(language)).contains("god")
                assertThat(BannedWords.of(language)).isNotEmpty()
            }
        }

        @Test
        fun `les noms propres fréquents en tête de phrase sont écartés`() {
            val verdict = PhraseRules.structuralVerdict("Tom dort dans un grand jardin.", Language.FR)

            assertThat(verdict).isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.PROPER_NOUN))
        }
    }

    @Nested
    inner class ErrorCases {

        @Test
        fun `une majuscule hors début de phrase est un nom propre probable`() {
            val verdict = PhraseRules.structuralVerdict("Le chat dort dans un Grand jardin.", Language.FR)

            assertThat(verdict).isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.PROPER_NOUN))
        }

        @Test
        fun `anglais - une majuscule qui n'est pas I est rejetée`() {
            val verdict = PhraseRules.structuralVerdict("I know that The cat runs today.", Language.EN)

            assertThat(verdict).isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.PROPER_NOUN))
        }

        @Test
        fun `français - le I anglais ne bénéficie d'aucune exception`() {
            val verdict = PhraseRules.structuralVerdict("Le chat dort, I know, vite ici.", Language.FR)

            assertThat(verdict).isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.PROPER_NOUN))
        }

        @Test
        fun `un mot absent de la liste est rejeté`() {
            val verdict = PhraseRules.check("Le chat dort dans un immense jardin.", Language.FR, words)

            assertThat(verdict).isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.UNKNOWN_WORD))
        }

        @Test
        fun `un chiffre, une URL ou une ponctuation rare sont rejetés`() {
            assertThat(PhraseRules.structuralVerdict("Le chat dort 2 heures ici.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.CHARACTER))
            assertThat(PhraseRules.structuralVerdict("Voir https://exemple.fr ici vite.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.CHARACTER))
            assertThat(PhraseRules.structuralVerdict("Le chat dort (très) vite ici.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.CHARACTER))
        }

        @Test
        fun `une phrase sans ponctuation finale simple est rejetée`() {
            assertThat(PhraseRules.structuralVerdict("Le chat dort dans un grand jardin", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
            assertThat(PhraseRules.structuralVerdict("Le chat dort dans un grand jardin,", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
            assertThat(PhraseRules.structuralVerdict("Le chat dort ici vite", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
        }

        @Test
        fun `une phrase incomplète ou avec ponctuation mal placée est rejetée`() {
            assertThat(PhraseRules.structuralVerdict("! le chat dort ici vite.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
            assertThat(PhraseRules.structuralVerdict("Le chat dort , vite ici.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
            assertThat(PhraseRules.structuralVerdict("Le chat dort ici.. Vite.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
            assertThat(PhraseRules.structuralVerdict("Le chat dort ici! Vite.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
        }

        @Test
        fun `un mot interdit par langue est rejeté, accents compris`() {
            assertThat(PhraseRules.structuralVerdict("Le prêtre dort dans un grand jardin.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.BANNED_WORD))
            assertThat(PhraseRules.structuralVerdict("La guerre dort, le chat court vite.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.BANNED_WORD))
            assertThat(PhraseRules.structuralVerdict("El dios duerme aquí, muy bien.", Language.ES))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.BANNED_WORD))
            assertThat(PhraseRules.structuralVerdict("De oorlog slaapt hier, heel goed.", Language.NL))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.BANNED_WORD))
            assertThat(PhraseRules.structuralVerdict("The church sleeps here, very well.", Language.EN))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.BANNED_WORD))
        }

        @Test
        fun `une majuscule à l'intérieur du premier mot est un nom propre probable`() {
            val verdict = PhraseRules.structuralVerdict("lE chat dort ici, vite et bien.", Language.FR)

            assertThat(verdict).isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.PROPER_NOUN))
        }

        @Test
        fun `un début non lettre ou une ponctuation flottante est mal placé`() {
            assertThat(PhraseRules.structuralVerdict("- le chat dort ici, vite et bien.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
            assertThat(PhraseRules.structuralVerdict("Le chat dort ici . Vite.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
            assertThat(PhraseRules.structuralVerdict("Le chat dort ici? Vite.", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.FORM))
        }

        @Test
        fun `check renvoie d'abord le verdict structurel`() {
            val verdict = PhraseRules.check("Le chat dort 2 heures ici.", Language.FR, words)

            assertThat(verdict).isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.CHARACTER))
        }
    }

    @Nested
    inner class BoundaryValues {

        @Test
        fun `les bornes de longueur sont exactement 20 et 60 caractères`() {
            val vingt = "un petit chat dort !"
            assertThat(vingt).hasSize(20)
            assertThat(PhraseRules.structuralVerdict(vingt, Language.FR)).isEqualTo(PhraseRules.Verdict.Accepted)

            val dixNeuf = "un petit chat dort."
            assertThat(dixNeuf).hasSize(19)
            assertThat(PhraseRules.structuralVerdict(dixNeuf, Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.LENGTH))

            val soixante = "le " + "a".repeat(47) + " dort ici."
            val soixanteEtUn = "le " + "a".repeat(48) + " dort ici."
            assertThat(soixante).hasSize(60)
            assertThat(PhraseRules.structuralVerdict(soixante, Language.FR)).isEqualTo(PhraseRules.Verdict.Accepted)
            assertThat(soixanteEtUn).hasSize(61)
            assertThat(PhraseRules.structuralVerdict(soixanteEtUn, Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.LENGTH))
        }

        @Test
        fun `les bornes de mots sont exactement 4 et 9`() {
            val quatre = "un petit chat dort !"
            val tokensQuatre = nextglyph.tools.wordlists.Tokenizer(Language.FR).tokens(quatre)
            assertThat(tokensQuatre).hasSize(4)
            assertThat(PhraseRules.structuralVerdict(quatre, Language.FR)).isEqualTo(PhraseRules.Verdict.Accepted)

            val neuf = "le chat dort ici, vite et bien chaque jour."
            assertThat(nextglyph.tools.wordlists.Tokenizer(Language.FR).tokens(neuf)).hasSize(9)
            assertThat(PhraseRules.structuralVerdict(neuf, Language.FR)).isEqualTo(PhraseRules.Verdict.Accepted)

            val dix = "le chat dort ici, vite et bien chaque jour encore."
            assertThat(nextglyph.tools.wordlists.Tokenizer(Language.FR).tokens(dix)).hasSize(10)
            assertThat(PhraseRules.structuralVerdict(dix, Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.WORD_COUNT))

            val trois = "hippopotame dort vraiment."
            assertThat(nextglyph.tools.wordlists.Tokenizer(Language.FR).tokens(trois)).hasSize(3)
            assertThat(PhraseRules.structuralVerdict(trois, Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.WORD_COUNT))
        }

        @Test
        fun `une phrase vide ou réduite à un point est rejetée`() {
            assertThat(PhraseRules.structuralVerdict("", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.LENGTH))
            assertThat(PhraseRules.structuralVerdict(".", Language.FR))
                .isEqualTo(PhraseRules.Verdict.Rejected(PhraseRules.Rejection.LENGTH))
        }

        @Test
        fun `les exclusions manuelles sont connues par langue et par identifiant`() {
            assertThat(ExcludedSentences.isExcluded(Language.FR, 3701L)).isTrue()
            assertThat(ExcludedSentences.isExcluded(Language.FR, 1L)).isFalse()
            assertThat(ExcludedSentences.isExcluded(Language.EN, 32871L)).isTrue()
            assertThat(ExcludedSentences.ids(Language.FR)).contains(4208L)
            assertThat(ExcludedSentences.ids(Language.NL)).isNotEmpty()
            assertThat(ExcludedSentences.isExcluded(Language.EN, 3701L)).isFalse()
        }

        @Test
        fun `chaque motif de rejet porte un libellé explicite`() {
            for (reason in PhraseRules.Rejection.entries) {
                assertThat(reason.label).isNotBlank()
            }
        }
    }
}
