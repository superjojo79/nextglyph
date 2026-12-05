package nextglyph.tools.analysis.extreme

import nextglyph.tools.analysis.CorpusAnalysis.Companion.f
import nextglyph.tools.analysis.CorpusAnalysis.Companion.pct

/** Verdict d'un critère du go/no-go 1 pour un scénario. */
class CriterionResult(val scenario: String, val value: String, val passed: Boolean)

/** Rapport Markdown de la simulation X1 (`docs/analysis/X1-mode-extreme.md`). */
class ExtremeReport(private val config: ExtremeConfig) {

    private val normal = config.normalIndex
    private val speed = config.speed

    // ---------------------------------------------------------------- go/no-go 1

    /** Seuils du go/no-go 1 (cadrage §11.2). */
    companion object {
        const val MIN_TRAINED_GAIN: Double = 0.10
        const val MAX_UNUSABLE_WORDS: Double = 0.02

        fun positionLabel(index: Int): String = when (index) {
            PositionedHistogram.ALL -> "toutes"
            PositionedHistogram.FROM_SECOND -> "dès la 2e"
            PositionedHistogram.POSITIONS - 1 -> "${PositionedHistogram.POSITIONS}+"
            else -> (index + 1).toString()
        }

        private val POSITION_ROWS = (0 until PositionedHistogram.POSITIONS) + PositionedHistogram.FROM_SECOND + PositionedHistogram.ALL
    }

    /** Critère 1 : gain « entraîné » sur Calme renforcé, sur les frappes réellement tapées, ≥ 10 %. */
    fun trainedGain(s: ScenarioStats): CriterionResult {
        val gain = speedGain(s.extreme[normal], speed.trained, s.calm, speed.trained, speed)
        return CriterionResult(s.name, pct(gain), gain >= MIN_TRAINED_GAIN)
    }

    /** Taux de mots hors dictionnaire ou bloqués (ε Normale), par occurrence. */
    fun unusableRate(s: ScenarioStats): Double =
        share(s.outOfDictionary.totalOccurrences + s.blocked[normal].totalOccurrences, s.words)

    /** Critère 2 : mots hors dictionnaire plus mots bloqués ≤ 2 % des mots. */
    fun unusableWords(s: ScenarioStats): CriterionResult {
        val rate = unusableRate(s)
        return CriterionResult(s.name, pct(rate), rate <= MAX_UNUSABLE_WORDS)
    }

    /** Critère 3 : lettres décodées fausses, extrême ≤ Calme renforcé, pour chaque σ (ε Normale). */
    fun decodedLetters(s: ScenarioStats): CriterionResult {
        val cells = s.noise[normal]
        val worst = cells.maxOf { share(it.wrongExtreme, it.taps) - share(it.wrongCalm, it.taps) }
        val passed = cells.all { it.wrongExtreme <= it.wrongCalm }
        val sign = if (worst > 0) "+" else ""
        return CriterionResult(s.name, "écart max $sign${f(worst * 100, 2)} pt", passed)
    }

    /** Verdict global : tous les critères, dans les trois scénarios. */
    fun verdict(all: List<ScenarioStats>): Boolean =
        all.all { trainedGain(it).passed && unusableWords(it).passed && decodedLetters(it).passed }

    // ---------------------------------------------------------------- rendu

    fun render(all: List<ScenarioStats>, lexicons: String): String = buildString {
        appendLine("# Résultats bruts de `:tools:analyzeExtreme` (X1)").appendLine()
        appendLine("Configuration : $config").appendLine()
        appendLine(lexicons).appendLine()
        append(verdictSection(all))
        append(activeSection(all))
        append(wordsSection(all))
        append(zonesSection(all))
        append(speedSection(all))
        append(noiseSection(all))
        append(typedSection(all))
        append(limitsSection())
    }

    private fun epsilonLabel(e: Int): String = "ε ${f(config.epsilons[e] * 100, 1)} %" + if (e == normal) " (Normale)" else ""

    private fun table(header: List<String>, rows: List<List<String>>): String = buildString {
        appendLine("| " + header.joinToString(" | ") + " |")
        appendLine("|" + header.joinToString("|") { "---" } + "|")
        for (row in rows) appendLine("| " + row.joinToString(" | ") + " |")
        appendLine()
    }

    private fun verdictSection(all: List<ScenarioStats>): String = buildString {
        appendLine("## Verdict du go/no-go 1 (§11.2), ε Normale (${f(config.normalEpsilon * 100, 1)} %)").appendLine()
        val rows = listOf(
            listOf("Gain de vitesse « entraîné » sur Calme renforcé, frappes réellement tapées", "≥ ${pct(MIN_TRAINED_GAIN)}") + all.map { trainedGain(it).let { r -> mark(r) } },
            listOf("Mots hors dictionnaire + mots bloqués (par occurrence)", "≤ ${pct(MAX_UNUSABLE_WORDS)}") + all.map { mark(unusableWords(it)) },
            listOf("Lettres décodées fausses (taps bruités, σ de ${f(config.sigmas.min(), 2)} à ${f(config.sigmas.max(), 2)})", "≤ Calme renforcé, à σ égal") + all.map { mark(decodedLetters(it)) },
        )
        append(table(listOf("Critère", "Seuil") + all.map { it.name }, rows))
        val passing = verdict(all)
        appendLine("**Verdict : ${if (passing) "GO" else "NO-GO"}** (${if (passing) "tous les critères sont satisfaits dans les trois scénarios" else "au moins un critère n'est pas satisfait : voir les cases ✗"}).")
        appendLine()
        appendLine(
            "Le gain de vitesse dépend de coefficients provisoires (section « Modèle de vitesse »). " +
                "Gain « entraîné » sur l'AZERTY compact au repos : " +
                all.joinToString(", ") { "${it.name} ${pct(speedGain(it.extreme[normal], speed.trained, it.compact, speed.trained, speed))}" } + ".",
        )
        appendLine()
    }

    private fun mark(r: CriterionResult): String = "${if (r.passed) "✓" else "✗"} ${r.value}"

    private fun activeSection(all: List<ScenarioStats>): String = buildString {
        appendLine("## 1. Lettres actives |V(p)| par position").appendLine()
        appendLine(
            "Moyenne (médiane) du nombre de lettres actives sur les 27 cases, sur toutes les lettres des mots dont le préfixe est connu " +
                "(mot entier, sans arrêt de complétion). Position 1 : jamais filtrée (27).",
        ).appendLine()
        for (s in all) {
            appendLine("### ${s.name}").appendLine()
            val header = listOf("Position", "Lettres") + s.epsilons.indices.map(::epsilonLabel)
            val rows = POSITION_ROWS.map { p ->
                listOf(positionLabel(p), s.active[0][p].count.toString()) + s.epsilons.indices.map { e ->
                    val h = s.active[e][p]
                    "${f(h.mean, 1)} (${f(h.quantile(0.5), 0)})"
                }
            }
            append(table(header, rows))
        }
    }

    private fun wordsSection(all: List<ScenarioStats>): String = buildString {
        appendLine("## 2. Mots hors dictionnaire et mots bloqués").appendLine()
        appendLine(
            "Un mot est **hors dictionnaire** si sa clé n'est pas un mot des lexiques actifs (ou s'il sort de l'alphabet, ou contient un chiffre " +
                "ou un symbole) ; il est **bloqué** s'il est dans le dictionnaire mais qu'une de ses lettres est sous ε (inactive : il faut `✦`). " +
                "Les segments à chiffre ou symbole, ignorés par le découpage des autres analyses, sont comptés ici comme des mots hors dictionnaire. " +
                "Taux par occurrence (sur tous les mots du corpus) et par type (sur les formes distinctes).",
        ).appendLine()
        for (s in all) {
            appendLine("### ${s.name} : ${s.words} mots, ${s.types.size} types").appendLine()
            val kinds = WordKind.entries
            val dictRows = kinds.map { k ->
                listOf(
                    k.label, s.outOfDictionary.occurrences(k).toString(), pct(share(s.outOfDictionary.occurrences(k), s.words)),
                    s.outOfDictionary.types(k).toString(), pct(share(s.outOfDictionary.types(k).toLong(), s.types.size.toLong())),
                )
            } + listOf(
                listOf(
                    "**hors dictionnaire (total)**", s.outOfDictionary.totalOccurrences.toString(), pct(share(s.outOfDictionary.totalOccurrences, s.words)),
                    s.outOfDictionary.totalTypes.toString(), pct(share(s.outOfDictionary.totalTypes.toLong(), s.types.size.toLong())),
                ),
            )
            append(table(listOf("Hors dictionnaire", "Occurrences", "% occurrences", "Types", "% types"), dictRows))
            val header = listOf("Bloqués (mot entier)") + s.epsilons.indices.map(::epsilonLabel)
            val blockedRows = kinds.map { k ->
                listOf(k.label) + s.epsilons.indices.map { e -> "${pct(share(s.blocked[e].occurrences(k), s.words))} (${s.blocked[e].occurrences(k)})" }
            } + listOf(
                listOf("**bloqués (total), occurrences**") + s.epsilons.indices.map { e -> "${pct(share(s.blocked[e].totalOccurrences, s.words))} (${s.blocked[e].totalOccurrences})" },
                listOf("**bloqués (total), types**") + s.epsilons.indices.map { e -> "${pct(share(s.blocked[e].totalTypes.toLong(), s.types.size.toLong()))} (${s.blocked[e].totalTypes})" },
                listOf("bloqués avant l'arrêt de la complétion") + s.epsilons.indices.map { e -> pct(share(s.blockedBeforeStop[e].totalOccurrences, s.words)) },
                listOf("**hors dictionnaire + bloqués (critère §5.4 : ≤ 2 %)**") + s.epsilons.indices.map { e ->
                    pct(share(s.outOfDictionary.totalOccurrences + s.blocked[e].totalOccurrences, s.words))
                },
                listOf("mots où `✦` est réellement appuyé (bloqués ou hors dictionnaire)") + s.epsilons.indices.map { e -> pct(share(s.wordsWithEscape[e], s.words)) },
            )
            append(table(header, blockedRows))
        }
    }

    private fun zonesSection(all: List<ScenarioStats>): String = buildString {
        appendLine("## 3. Zone de frappe, largeur effective et difficulté de Fitts").appendLine()
        appendLine(
            "Lettres réellement tapées (jusqu'à l'arrêt de la complétion) dont la lettre voulue est active. Zone en cases de ${f(ExtremeGrid.CELL_WIDTH_DP, 0)} × " +
                "${f(ExtremeGrid.CELL_HEIGHT_DP, 0)} dp (diagramme de Voronoï pondéré avec noyau). Largeur effective W = √(aire) en dp. " +
                "ID = log2(D/W + 1), D = distance entre la cible précédente (l'espace pour la première lettre) et le centre de la case visée. " +
                "Références : AZERTY ou QWERTY compact au repos, et Calme renforcé au régime établi (mêmes lettres).",
        ).appendLine()
        for (s in all) {
            appendLine("### ${s.name}, ${epsilonLabel(normal)}").appendLine()
            val rows = POSITION_ROWS.map { p ->
                val area = s.zoneArea[normal][p]
                listOf(
                    positionLabel(p), area.count.toString(), f(area.mean, 2), f(area.quantile(0.5), 1), f(area.quantile(0.1), 1),
                    f(s.zoneWidth[normal][p].value, 1), f(s.idExtreme[normal][p].value, 2), f(s.idCompact[normal][p].value, 2), f(s.idCalm[normal][p].value, 2),
                )
            }
            append(table(listOf("Position", "Lettres", "Zone moyenne (cases)", "médiane", "10e centile", "W moyen (dp)", "ID extrême", "ID compact", "ID Calme renforcé"), rows))
            appendLine("Selon ε, dès la 2e position :").appendLine()
            val byEpsilon = s.epsilons.indices.map { e ->
                val area = s.zoneArea[e][PositionedHistogram.FROM_SECOND]
                listOf(
                    epsilonLabel(e), area.count.toString(), f(area.mean, 2), f(area.quantile(0.5), 1), f(area.quantile(0.1), 1),
                    f(s.zoneWidth[e][PositionedHistogram.FROM_SECOND].value, 1), f(s.idExtreme[e][PositionedHistogram.FROM_SECOND].value, 2),
                    f(s.idCompact[e][PositionedHistogram.FROM_SECOND].value, 2), f(s.idCalm[e][PositionedHistogram.FROM_SECOND].value, 2),
                )
            }
            append(table(listOf("ε", "Lettres", "Zone moyenne (cases)", "médiane", "10e centile", "W moyen (dp)", "ID extrême", "ID compact", "ID Calme renforcé"), byEpsilon))
        }
    }

    private fun speedSection(all: List<ScenarioStats>): String = buildString {
        appendLine("## 4. Modèle de vitesse").appendLine()
        appendLine(
            "Temps par frappe `t = a + b · ID + c · H`, `H = log2(n + 1)`, n = lettres actives parmi lesquelles chercher " +
                "(27 pour la grille au repos après `✦`, 26 pour la disposition compacte et pour Calme renforcé, sans réduction de la recherche). " +
                "Coefficients **provisoires** (ordres de grandeur de la littérature sur la frappe au pouce, de mémoire, à recaler sur le prototype X2) : " +
                "a = ${f(speed.a, 2)} s, b = ${f(speed.b, 2)} s/bit, c novice = ${f(speed.novice, 2)} s/bit, c entraîné = ${f(speed.trained, 2)}, " +
                "pénalité d'une lettre bloquée = ${f(speed.escapePenalty, 2)} s en plus de l'appui sur `✦`. " +
                "Trois lectures : **entraîné** (c = 0 partout), **novice** (même c partout : l'utilisateur cherche aussi sur l'AZERTY) et " +
                "**grille non apprise** (c = 0 sur les dispositions habituelles, c novice pour la grille alphabétique : cas défavorable). " +
                "Le temps du mot compte les frappes réellement tapées (arrêt à la complétion) et l'espace. L'apostrophe est comptée à ID = ${f(CompactBaseline.APOSTROPHE_ID, 1)} " +
                "sur la disposition compacte (elle n'y est pas sur la couche des lettres), sans surcoût de changement de couche.",
        ).appendLine()
        for (s in all) {
            appendLine("### ${s.name}").appendLine()
            val rows = buildList {
                add(speedRow("AZERTY/QWERTY compact au repos", s.compact, false))
                add(speedRow("Calme renforcé", s.calm, false))
                for (e in s.epsilons.indices) add(speedRow("Extrême, ${epsilonLabel(e)}", s.extreme[e], true))
            }
            append(table(listOf("Disposition", "Frappes/mot", "Entraîné (mots/min)", "Novice (mots/min)", "Grille non apprise (mots/min)"), rows))
            val gains = s.epsilons.indices.map { e ->
                val x = s.extreme[e]
                listOf(epsilonLabel(e)) +
                    listOf(s.compact, s.calm).flatMap { ref ->
                        listOf(
                            pct(speedGain(x, speed.trained, ref, speed.trained, speed)),
                            pct(speedGain(x, speed.novice, ref, speed.novice, speed)),
                            pct(speedGain(x, speed.novice, ref, speed.trained, speed)),
                        )
                    }
            }
            appendLine("Gain de temps par mot de l'extrême (positif : plus rapide) :").appendLine()
            append(
                table(
                    listOf("ε", "sur compact, entraîné", "novice", "grille non apprise", "sur Calme renforcé, entraîné", "novice", "grille non apprise"),
                    gains,
                ),
            )
        }
    }

    private fun speedRow(label: String, totals: TimeTotals, extreme: Boolean): List<String> {
        val grid = if (extreme) speed.novice else speed.trained
        return listOf(
            label, f(totals.tapsPerWord, 2),
            f(totals.wordsPerMinute(speed, speed.trained), 1),
            f(totals.wordsPerMinute(speed, speed.novice), 1),
            f(totals.wordsPerMinute(speed, grid), 1),
        )
    }

    private fun noiseSection(all: List<ScenarioStats>): String = buildString {
        appendLine("## 5. Taps bruités").appendLine()
        appendLine(
            "Chaque lettre active réellement tapée l'est en un point tiré selon `N(centre de la touche voulue, σ · largeur, σ · hauteur)`, " +
                "avec le même tirage pour les trois dispositions. Compact : touche qui contient le point. Calme renforcé : décodeur réel (`TapDecoder`, " +
                "poids du préfixe). Extrême : zone de frappe du point (noyau puis Voronoï pondéré sur les lettres actives). " +
                "Lettres a–z uniquement ; une lettre décodée fausse est une autre lettre, éventuellement valide.",
        ).appendLine()
        for (s in all) {
            appendLine("### ${s.name}, ${epsilonLabel(normal)}").appendLine()
            val rows = s.sigmas.indices.map { i ->
                val n = s.noise[normal][i]
                listOf(
                    f(s.sigmas[i], 2), n.taps.toString(), pct(share(n.wrongCompact, n.taps)), pct(share(n.wrongCalm, n.taps)), pct(share(n.wrongExtreme, n.taps)),
                    (if (n.wrongExtreme <= n.wrongCalm) "✓ " else "✗ ") + f((share(n.wrongExtreme, n.taps) - share(n.wrongCalm, n.taps)) * 100, 2) + " pt",
                )
            }
            append(table(listOf("σ (case)", "Taps", "Compact au repos", "Calme renforcé", "Extrême", "Extrême − Calme renforcé"), rows))
            appendLine("Lettres décodées fausses de l'extrême selon ε :").appendLine()
            val byEpsilon = s.epsilons.indices.map { e ->
                listOf(epsilonLabel(e)) + s.sigmas.indices.map { i -> pct(share(s.noise[e][i].wrongExtreme, s.noise[e][i].taps)) }
            }
            append(table(listOf("ε") + s.sigmas.map { "σ ${f(it, 2)}" }, byEpsilon))
        }
    }

    private fun typedSection(all: List<ScenarioStats>): String = buildString {
        appendLine("## 6. Frappes réellement tapées").appendLine()
        appendLine(
            "L'utilisateur s'arrête dès que la barre d'espace propose le bon mot (`Predictor.decide`, prudence ${config.prudence}) ; " +
                "le gain du mode se mesure au-delà de cette complétion, déjà offerte par le mode normal.",
        ).appendLine()
        val rows = all.map { s ->
            listOf(
                s.name, s.typedWords.toString(), s.letters.toString(), s.typedLetters.toString(), pct(share(s.typedLetters, s.letters)),
                pct(share(s.stoppedEarly, s.typedWords)), f(s.compact.tapsPerWord, 2),
            )
        }
        append(table(listOf("Scénario", "Mots tapés", "Caractères", "Tapés", "Part tapée", "Mots complétés avant la fin", "Frappes/mot (espace comprise)"), rows))
        val escapes = all.map { s -> listOf(s.name) + s.epsilons.indices.map { e -> f(s.extreme[e].escapes.toDouble() / s.typedWords.coerceAtLeast(1), 3) } }
        appendLine("Appuis sur `✦` par mot tapé :").appendLine()
        append(table(listOf("Scénario") + all.first().epsilons.indices.map(::epsilonLabel), escapes))
    }

    private fun limitsSection(): String = buildString {
        appendLine("## Limites").appendLine()
        appendLine("- Corpus de test Tatoeba (phrases courtes) : les fréquences anglaises viennent aussi de Tatoeba, ce qui sous-estime les mots hors dictionnaire (cadrage §5.2). Second corpus d'évaluation à classer dans `docs/DATA.md` (non fait ici).")
        appendLine("- Le modèle de vitesse est linéaire avec des coefficients provisoires ; il ignore l'apprentissage, la fatigue, le temps de lecture des suggestions et la prise en main à un ou deux pouces. Les chiffres de vitesse sont des ordres de grandeur, pas des mesures.")
        appendLine("- Les zones et les IDs supposent que le doigt vise le centre de la case voulue (grille fixe, mémoire spatiale) ; la largeur effective est √aire, sans tenir compte de la forme de la zone.")
        appendLine("- Calme renforcé : largeurs et décodeur réels au régime établi (sans animation, sans gel), mais sans réduction de la recherche visuelle (H = log2(27)) ; ne modélise pas le mode « Élastique ».")
        appendLine("- Taps bruités : une seule lettre à la fois sur le préfixe exact (pas de propagation des erreurs d'un tap au suivant), pas de mots valides erronés après validation, pas d'évaluation des accents (EngineAnalysis.accents reste à rejouer avec l'affichage accentué en composition).")
        appendLine("- Pas de modèle de mot suivant ni de contexte (`previous`, `context`) dans `Predictor.decide` ; pas de dictionnaire personnel ni de lettres protégées (§3.7), qui réduiraient les mots bloqués.")
        appendLine("- Les mots à trait d'union gardent le trait d'union dans le préfixe, sans frappe (couche `?123` identique dans les deux modes) ; les segments à chiffre ou symbole ne sont pas tapés dans le modèle de vitesse.")
        appendLine("- Après `✦`, le reste du mot est tapé sur la grille au repos (27 cases actives), sans complétion plus tôt que dans le mode normal.")
        appendLine("- Mixte : le score de langue évolue mot après mot (`Predictor.observe`) ; l'ensemble actif et les zones sont mis en cache avec le score arrondi à 1 %.")
    }
}
