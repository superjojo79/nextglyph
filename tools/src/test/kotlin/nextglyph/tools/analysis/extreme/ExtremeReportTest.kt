package nextglyph.tools.analysis.extreme

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class ExtremeReportTest {

    private val speed = SpeedCoefficients(a = 0.0, b = 1.0, novice = 0.0, trained = 0.0, escapePenalty = 0.0)
    private val config = ExtremeConfig(epsilons = listOf(0.001, 0.002), normalEpsilon = 0.002, sigmas = listOf(0.2, 0.3), speed = speed)
    private val report = ExtremeReport(config)

    private fun stats(name: String = "fr"): ScenarioStats = ScenarioStats(name, config.epsilons, config.sigmas)

    /** Un mot d'une frappe de difficulté [id] pour la référence, et [candidate] pour l'extrême à ε Normale. */
    private fun withSpeed(s: ScenarioStats, reference: Double, candidate: Double): ScenarioStats = s.also {
        it.calm.tap(reference, 0.0)
        it.calm.endWord()
        it.extreme[1].tap(candidate, 0.0)
        it.extreme[1].endWord()
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le critère de vitesse demande un gain entraîné d'au moins 10 pour cent sur Calme renforcé`() {
            assertThat(report.trainedGain(withSpeed(stats(), 100.0, 89.0)).passed).isTrue()
            assertThat(report.trainedGain(withSpeed(stats(), 100.0, 91.0)).passed).isFalse()
            assertThat(report.trainedGain(withSpeed(stats(), 100.0, 50.0)).value).isEqualTo("50,00 %")
            assertThat(report.trainedGain(withSpeed(stats("en"), 100.0, 50.0)).scenario).isEqualTo("en")
        }

        @Test
        fun `le critère des mots inutilisables compte hors dictionnaire et bloqués à ε Normale`() {
            val s = stats().also { it.words = 100 }
            s.outOfDictionary.add(WordKind.OTHER, "xyz")
            s.blocked[1].add(WordKind.OTHER, "ac")
            // Un mot bloqué à ε 0,1 % seulement ne compte pas pour ε Normale.
            s.blocked[0].add(WordKind.OTHER, "ad")

            val result = report.unusableWords(s)

            assertThat(result.value).isEqualTo("2,00 %")
            assertThat(result.passed).isTrue()
            assertThat(report.unusableRate(s)).isEqualTo(0.02)
        }

        @Test
        fun `trois mots inutilisables sur cent dépassent le seuil`() {
            val s = stats().also { it.words = 100 }
            s.outOfDictionary.add(WordKind.OTHER, "xyz")
            s.outOfDictionary.add(WordKind.OTHER, "xyw")
            s.blocked[1].add(WordKind.OTHER, "ac")

            assertThat(report.unusableWords(s).passed).isFalse()
        }

        @Test
        fun `le critère de décodage exige l'extrême au plus égal à Calme renforcé pour chaque sigma`() {
            val ok = stats().also {
                repeat(10) { _ -> it.noise[1][0].add(false, false, true) }
                repeat(10) { _ -> it.noise[1][1].add(true, false, true) }
            }
            val ko = stats().also {
                repeat(10) { _ -> it.noise[1][0].add(false, false, false) }
                repeat(10) { _ -> it.noise[1][1].add(true, false, false) }
            }

            assertThat(report.decodedLetters(ok).passed).isTrue()
            assertThat(report.decodedLetters(ko).passed).isFalse()
            assertThat(report.decodedLetters(ko).value).isEqualTo("écart max +100,00 pt")
            assertThat(report.decodedLetters(ok).value).isEqualTo("écart max 0,00 pt")
        }

        @Test
        fun `le verdict est GO quand tous les critères sont satisfaits`() {
            val good = withSpeed(stats(), 100.0, 50.0).also {
                it.words = 100
                repeat(5) { _ -> it.noise[1][0].add(false, false, true) }
                repeat(5) { _ -> it.noise[1][1].add(false, false, true) }
            }

            val text = report.render(listOf(good, good, good), "Lexiques : test")

            assertThat(report.verdict(listOf(good, good, good))).isTrue()
            assertThat(text).contains("**Verdict : GO**")
        }

        @Test
        fun `un seul critère en échec dans un scénario donne NO-GO`() {
            val good = withSpeed(stats(), 100.0, 50.0).also {
                it.words = 100
                repeat(5) { _ -> it.noise[1][0].add(false, false, true) }
                repeat(5) { _ -> it.noise[1][1].add(false, false, true) }
            }
            val slow = withSpeed(stats("en"), 100.0, 99.0).also { it.words = 100 }

            val text = report.render(listOf(good, slow, good), "Lexiques : test")

            assertThat(report.verdict(listOf(good, slow, good))).isFalse()
            assertThat(text).contains("**Verdict : NO-GO**").contains("✗")
        }

        @Test
        fun `le rapport contient toutes les sections`() {
            val text = report.render(listOf(stats("fr"), stats("en"), stats("mixte")), "Lexiques : fr 2 fichier(s) ; en 1 fichier(s)")

            assertThat(text).contains(
                "# Résultats bruts de `:tools:analyzeExtreme` (X1)",
                "Lexiques : fr 2 fichier(s) ; en 1 fichier(s)",
                "## Verdict du go/no-go 1 (§11.2), ε Normale (0,2 %)",
                "## 1. Lettres actives |V(p)| par position",
                "## 2. Mots hors dictionnaire et mots bloqués",
                "## 3. Zone de frappe, largeur effective et difficulté de Fitts",
                "## 4. Modèle de vitesse",
                "## 5. Taps bruités",
                "## 6. Frappes réellement tapées",
                "## Limites",
                "### fr", "### en", "### mixte",
                "| ε 0,1 % | ε 0,2 % (Normale) |",
                "| 8+ |",
                "| dès la 2e |",
                "| toutes |",
                "a = 0,00 s, b = 1,00 s/bit",
                "| σ (case) |",
                "| 0,20 |",
                "| 0,30 |",
            )
        }

        @Test
        fun `les tableaux de vitesse et de bruit donnent les valeurs calculées`() {
            val c = ExtremeConfig(epsilons = listOf(0.002), normalEpsilon = 0.002, sigmas = listOf(0.2))
            val s = ScenarioStats("fr", c.epsilons, c.sigmas)
            s.compact.tap(2.0, 4.0)
            s.compact.endWord()
            s.extreme[0].tap(2.0, 4.0)
            s.extreme[0].endWord()
            s.noise[0][0].add(false, true, true)
            s.noise[0][0].add(false, false, true)
            s.noise[0][0].add(false, false, false)
            s.noise[0][0].add(false, false, false)

            val text = ExtremeReport(c).render(listOf(s, s, s), "L")

            assertThat(text).contains("| AZERTY/QWERTY compact au repos | 1,00 | 187,5 | 107,1 | 187,5 |")
            assertThat(text).contains("| Extrême, ε 0,2 % (Normale) | 1,00 | 187,5 | 107,1 | 107,1 |")
            assertThat(text).contains("| 0,20 | 4 | 25,00 % | 50,00 % | 0,00 % | ✓ -50,00 pt |")
        }

        @Test
        fun `les gains par disposition et par lecture sont affichés`() {
            val c = ExtremeConfig(epsilons = listOf(0.002), normalEpsilon = 0.002, sigmas = listOf(0.2))
            val s = ScenarioStats("fr", c.epsilons, c.sigmas)
            for (t in listOf(s.compact, s.calm)) { t.tap(2.0, 4.0); t.endWord() }
            s.extreme[0].tap(1.0, 2.0)
            s.extreme[0].endWord()

            val text = ExtremeReport(c).render(listOf(s, s, s), "L")

            // Entraîné : 0,22 s contre 0,32 s ; novice : 0,34 s contre 0,56 s ; grille non apprise : 0,34 s contre 0,32 s.
            assertThat(text).contains("| ε 0,2 % (Normale) | 31,25 % | 39,29 % | -6,25 % | 31,25 % | 39,29 % | -6,25 % |")
            assertThat(text).contains("| Scénario | Mots tapés |")
        }

        @Test
        fun `les libellés de position sont ceux du tableau`() {
            assertThat(ExtremeReport.positionLabel(0)).isEqualTo("1")
            assertThat(ExtremeReport.positionLabel(6)).isEqualTo("7")
            assertThat(ExtremeReport.positionLabel(PositionedHistogram.POSITIONS - 1)).isEqualTo("8+")
            assertThat(ExtremeReport.positionLabel(PositionedHistogram.ALL)).isEqualTo("toutes")
            assertThat(ExtremeReport.positionLabel(PositionedHistogram.FROM_SECOND)).isEqualTo("dès la 2e")
        }

        @Test
        fun `les statistiques d'un scénario apparaissent dans les tableaux`() {
            val s = stats().also {
                it.words = 50
                it.typedWords = 40
                it.letters = 200
                it.typedLetters = 100
                it.types.add("a")
                it.outOfDictionary.add(WordKind.CAPITALIZED, "tom")
                it.active[0].add(1, 7.0)
                it.active[1].add(1, 7.0)
                it.zoneArea[1].add(1, 4.0)
            }

            val text = report.render(listOf(s, s, s), "Lexiques : x")

            assertThat(text).contains("### fr : 50 mots, 1 types")
            assertThat(text).contains("| initiale majuscule en milieu de phrase | 1 | 2,00 % | 1 | 100,00 % |")
            assertThat(text).contains("| 2 | 1 | 7,0 (7) | 7,0 (7) |")
            assertThat(text).contains("| 40 | 200 | 100 | 50,00 % |")
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un scénario sans aucun mot ne provoque aucune division par zéro`() {
            val text = report.render(listOf(stats(), stats("en"), stats("mixte")), "Lexiques : vide")

            assertThat(text).doesNotContain("NaN").doesNotContain("Infinity")
            assertThat(report.unusableRate(stats())).isEqualTo(0.0)
        }

        @Test
        fun `sans mot le critère de vitesse échoue`() {
            assertThat(report.trainedGain(stats()).passed).isFalse()
            assertThat(report.verdict(listOf(stats(), stats(), stats()))).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les seuils du go no-go sont ceux du cadrage`() {
            assertThat(ExtremeReport.MIN_TRAINED_GAIN).isEqualTo(0.10)
            assertThat(ExtremeReport.MAX_UNUSABLE_WORDS).isEqualTo(0.02)
        }

        @Test
        fun `l'égalité des lettres décodées fausses satisfait le critère`() {
            val s = stats().also {
                repeat(4) { _ -> it.noise[1][0].add(true, false, true) }
                repeat(4) { _ -> it.noise[1][1].add(true, false, true) }
            }

            assertThat(report.decodedLetters(s).passed).isTrue()
            assertThat(report.decodedLetters(s).value).isEqualTo("écart max 0,00 pt")
        }

        @Test
        fun `un gain nul n'atteint pas 10 pour cent et un gain négatif non plus`() {
            assertThat(report.trainedGain(withSpeed(stats(), 100.0, 100.0)).passed).isFalse()
            assertThat(report.trainedGain(withSpeed(stats(), 100.0, 120.0)).passed).isFalse()
        }

        @Test
        fun `les non-critères restent affichés quand l'epsilon Normale n'est pas le premier`() {
            val text = report.render(listOf(stats(), stats("en"), stats("mixte")), "L")

            assertThat(text).contains("ε 0,2 % (Normale)")
            assertThat(text).doesNotContain("ε 0,1 % (Normale)")
        }
    }
}
