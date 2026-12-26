package nextglyph.engine.predict

import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.predict.noisy.NoisyConfig

/**
 * Réglage « Prudence de la validation » (spec §5.5, §14) : seuils `autocommit.minProb` (probabilité
 * minimale du premier candidat) et `autocommit.minRatio` (rapport minimal entre le premier et le
 * deuxième candidat). Valeurs provisoires, à recalibrer ici et nulle part ailleurs.
 *
 * @property minProb probabilité minimale du premier candidat.
 * @property minRatio rapport minimal `p1 / p2` (au moins 1).
 * @property confusionShare part minimale de la forme proposée parmi les formes confondues après le mot précédent
 *   pour qu'une confusion (`a`/`à`, `ces`/`ses`, issue #55) soit corrigée sans demander à l'utilisateur.
 * @property confusionCount nombre minimal d'occurrences du mot précédent suivi d'une des formes confondues.
 * @property rankedMinProb probabilité minimale du premier candidat quand le second avis neuronal les a reclassés
 *   (rapport LM2 : à ce seuil, l'avis ne remplace à tort guère plus souvent que le moteur seul, et corrige davantage).
 * @property noisyThreshold probabilité a posteriori minimale du mot proposé par le décodeur à canal bruité pour qu'une
 *   faute soit corrigée sans demander (issue #104, §10.4 ; NC2 recommande au moins 0,95).
 */
enum class Prudence(val minProb: Double, val minRatio: Double, val confusionShare: Double, val confusionCount: Int, val rankedMinProb: Double, val noisyThreshold: Double) {
    /** Prudente : 0,80 et 3,0 ; confusions : part 0,99 sur au moins 50 occurrences ; correction sûre à 0,97. */
    CAUTIOUS(0.80, 3.0, 0.99, 50, 0.98, 0.97),

    /** Normale (défaut) : 0,70 et 2,0 ; confusions : part 0,98 sur au moins 30 occurrences ; correction sûre à 0,95. */
    NORMAL(0.70, 2.0, 0.98, 30, 0.95, 0.95),

    /** Audacieuse : 0,60 et 1,5 ; confusions : part 0,97 sur au moins 20 occurrences ; correction sûre à 0,90. */
    BOLD(0.60, 1.5, 0.97, 20, 0.95, 0.90),
    ;

    /**
     * Seuil après second avis dans une phrase en [language] : les modèles anglais et espagnol, plus sûrs d'eux que le
     * français, remplacent à tort sous 0,995 et 0,98 (`docs/analysis/LM3-anglais-espagnol.md`).
     */
    fun rankedMinProb(language: String): Double = when (language) {
        LexiconLanguage.ENGLISH -> maxOf(rankedMinProb, ENGLISH_MIN_PROB)
        LexiconLanguage.SPANISH -> maxOf(rankedMinProb, SPANISH_MIN_PROB)
        else -> rankedMinProb
    }

    private companion object {
        const val ENGLISH_MIN_PROB = 0.995
        const val SPANISH_MIN_PROB = 0.98
    }
}

/**
 * Coûts multiplicatifs de la correction à distance d'édition 1 (spec §10.4), repris de l'analyse M0
 * (`docs/analysis/M0-corpus.md`, partie 2). Le score d'un mot `w` atteint par une édition `e` du
 * texte tapé est `poids(e) × fréquence(w)` ; une complétion exacte a le poids 1.
 *
 * @property adjacentSubstitution lettre remplacée par une touche voisine (`bonjoir` → `bonjour`).
 * @property otherSubstitution lettre remplacée par une lettre non voisine.
 * @property omission caractère manquant.
 * @property extra caractère en trop.
 * @property transposition deux caractères consécutifs inversés.
 * @property separator apostrophe ou trait d'union omis (`dont` → `don't`, `peutetre` →
 *   `peut-être`) ; aussi le poids de base d'une élision française omise (`jai` → `j'ai`).
 */
data class CorrectionWeights(
    val adjacentSubstitution: Double = 0.01,
    val otherSubstitution: Double = 0.0005,
    val omission: Double = 0.002,
    val extra: Double = 0.002,
    val transposition: Double = 0.002,
    val separator: Double = 0.5,
) {
    init {
        for ((name, value) in listOf(
            "adjacentSubstitution" to adjacentSubstitution,
            "otherSubstitution" to otherSubstitution,
            "omission" to omission,
            "extra" to extra,
            "transposition" to transposition,
            "separator" to separator,
        )) {
            require(value in 0.0..1.0) { "Le poids $name doit être dans [0, 1] ($value)." }
        }
    }
}

/**
 * Corrections des erreurs d'espace (issue #52, spec §5.5) : espace tapée sur une touche voisine
 * (`bonjournmonsieur`), mots collés (`jesuis`), espace en trop (`ordina teur`). Valeurs mesurées
 * (`docs/analysis/M52-spaces.md`), à recalibrer ici et nulle part ailleurs.
 *
 * Un candidat « gauche droite » a pour score `poids × P(gauche) × P(droite | gauche)`, dans l'échelle
 * des autres candidats (fréquence rapportée à la masse du lexique) : `P(droite | gauche)` vient du
 * bigramme du modèle de mot suivant (§10.3) quand il l'a conservé, sinon `unigramBackoff × P(droite)`
 * (`P(droite)` sans modèle).
 *
 * @property spaceBarWeight poids d'une espace tapée sur une touche voisine, frappe dans le bas de la touche.
 * @property gluedWeight poids de deux mots collés.
 * @property joinWeight poids de deux fragments d'un même mot séparés par une espace.
 * @property spaceBarLetters lettres voisines de la barre d'espace (AZERTY et QWERTY) pouvant en être une frappe ratée.
 * @property minTapDy descente minimale de la frappe sous le centre de sa touche, en hauteurs de rangée,
 *   pour qu'elle puisse être une espace tapée trop haut ; sans position de frappe, aucune correction de ce type.
 * @property minPartProbability probabilité minimale de chaque mot d'une coupure.
 * @property minSingleLetterProbability probabilité minimale d'une coupure à une seule lettre (`a`, `y`, `I`).
 * @property minScore score minimal d'une coupure : en dessous, la coupure est trop improbable pour être proposée.
 * @property unigramBackoff part de `P(droite)` retenue quand le bigramme n'est pas dans le modèle.
 * @property rareWordProbability probabilité en dessous de laquelle un mot est assimilé à une faute pour la
 *   correction d'une espace en trop (§5.5, cas 3).
 * @property minJoinProbability probabilité minimale du mot obtenu en supprimant une espace en trop.
 */
data class SpaceEditConfig(
    val spaceBarWeight: Double = 1.0,
    val gluedWeight: Double = 0.5,
    val joinWeight: Double = 1.0,
    val spaceBarLetters: String = "nbvc",
    val minTapDy: Double = 0.25,
    val minPartProbability: Double = 1e-6,
    val minSingleLetterProbability: Double = 2e-3,
    val minScore: Double = 1e-9,
    val unigramBackoff: Double = 0.5,
    val rareWordProbability: Double = 2e-5,
    val minJoinProbability: Double = 1e-7,
) {
    init {
        for ((name, value) in listOf(
            "spaceBarWeight" to spaceBarWeight,
            "gluedWeight" to gluedWeight,
            "joinWeight" to joinWeight,
            "unigramBackoff" to unigramBackoff,
        )) {
            require(value in 0.0..1.0) { "Le poids $name doit être dans [0, 1] ($value)." }
        }
        require(minTapDy >= 0.0) { "minTapDy doit être positif ou nul ($minTapDy)." }
        for ((name, value) in listOf(
            "minPartProbability" to minPartProbability,
            "minSingleLetterProbability" to minSingleLetterProbability,
            "minScore" to minScore,
            "rareWordProbability" to rareWordProbability,
            "minJoinProbability" to minJoinProbability,
        )) {
            require(value in 0.0..1.0) { "$name doit être dans [0, 1] ($value)." }
        }
    }
}

/**
 * Formes que le clavier peut confondre (issue #55, §5.5) : `à`/`a`, `ou`/`où`, `ces`/`ses`. Le mot tapé est l'une
 * des [forms] ; la forme à garder dépend du mot qui précède.
 *
 * @property forms formes en minuscules, avec leurs accents (au moins deux, au plus huit).
 * @property auto la correction peut être appliquée à la validation ; sinon l'autre forme n'est que proposée dans la barre.
 */
data class ConfusionSet(val forms: List<String>, val auto: Boolean = true) {
    init {
        require(forms.size in 2..MAX_FORMS) { "Un ensemble de confusion a de 2 à $MAX_FORMS formes (${forms.size})." }
        require(forms.all { it.isNotEmpty() && it == it.lowercase(java.util.Locale.ROOT) }) { "Les formes de confusion sont non vides et en minuscules ($forms)." }
        require(forms.toSet().size == forms.size) { "Les formes de confusion sont distinctes ($forms)." }
    }

    /** Rang de [typed] (mis en minuscules) parmi les formes, ou −1. */
    fun indexOf(typed: String): Int = forms.indexOf(typed.lowercase(java.util.Locale.ROOT))

    companion object {
        const val MAX_FORMS: Int = 8
    }
}

/**
 * Contexte de la correction (issue #55, §5.5, §10.3) : confusions décidées par le mot précédent et mots techniques.
 *
 * @property sets ensembles de confusion par code de langue ; les comptes viennent du modèle de mot suivant de la
 *   langue (`NgramModel.confusionCounts`, construit avec les mêmes formes).
 * @property offerShare part minimale d'une autre forme pour être placée en premier dans la barre.
 * @property minOfferCount nombre minimal d'occurrences du mot précédent pour proposer cette forme.
 * @property protectTechnical aucun remplacement automatique d'un sigle (au moins deux lettres, toutes majuscules)
 *   ni d'un mot collé à `@`, `/`, `_` ou à un point intérieur (chiffres : jamais un mot en cours).
 */
data class ConfusionConfig(
    val sets: Map<String, List<ConfusionSet>> = mapOf("fr" to FRENCH_SETS),
    val offerShare: Double = 0.5,
    val minOfferCount: Int = 5,
    val protectTechnical: Boolean = true,
) {
    init {
        require(offerShare > 0.0 && offerShare <= 1.0) { "offerShare doit être dans ]0 ; 1] ($offerShare)." }
        require(minOfferCount >= 1) { "minOfferCount doit être au moins 1 ($minOfferCount)." }
    }

    companion object {
        /** Confusions françaises (mesure : `docs/analysis/M55-context.md`). */
        val FRENCH_SETS: List<ConfusionSet> = listOf(
            ConfusionSet(listOf("a", "à")),
            ConfusionSet(listOf("ou", "où")),
            ConfusionSet(listOf("la", "là")),
            ConfusionSet(listOf("du", "dû")),
            ConfusionSet(listOf("ces", "ses")),
            ConfusionSet(listOf("et", "est")),
        )
    }
}

/**
 * Constantes de la prédiction, de la validation par espace et du bilinguisme. Immuable : une
 * recalibration ne touche que cette classe.
 *
 * @property correction poids des éditions (§10.4).
 * @property spaceEdits corrections des erreurs d'espace (issue #52).
 * @property confusion contexte de la correction (issue #55).
 * @property neighborDistance distance maximale entre les centres au repos de deux touches voisines,
 *   en unités de touche (1,5 u, comme l'analyse M0).
 * @property formsPerPrefix nombre de formes lues par préfixe candidat et de candidats conservés par
 *   langue (6, comme l'analyse M0).
 * @property spatialSigma écart type (en largeurs de touche, hauteurs de rangée) de la frappe autour du
 *   centre d'une touche, pour le score spatial des substitutions : 0,35 (= `TapDecoderConfig.sigma`).
 * @property spatialScale facteur du rapport de vraisemblances d'une substitution (]0, 1]) : 0,6, de sorte
 *   qu'une frappe au centre de la touche tapée donne à une voisine horizontale le poids d'environ 0,01
 *   (`adjacentSubstitution`).
 * @property rejectLimit `autocommit.rejectLimit` (§5.5) : nombre d'annulations d'une même
 *   correction après lequel elle n'est plus validée automatiquement (2).
 * @property languageWindow fenêtre du score de langue, en mots validés (§10.6) : 4.
 * @property languagePrior poids de la langue préférée de départ dans le score (1 mot).
 * @property preferredLanguageShare part `π` de départ de la langue préférée (0,75, comme l'analyse M0).
 * @property elisions élisions par code de langue (§5.8), sans l'apostrophe : candidates de la
 *   validation quand l'apostrophe est omise (`lecole` → `l'école`).
 * @property elisionInitials initiales (clés normalisées) devant lesquelles une élision est possible.
 * @property accentDominance part minimale des occurrences d'une clé que doit représenter une
 *   orthographe pour être restituée sans ambiguïté (§5.8) : 0,95.
 * @property noisy décodeur à canal bruité de la correction automatique sûre (issue #104).
 * @property foreignSlots nombre maximal de candidats de la barre pris hors de la langue dominante tant qu'elle en a
 *   d'autres à proposer (§5.4) : 1, soit au moins deux des trois cases pour la langue dominante.
 */
data class PredictionConfig(
    val correction: CorrectionWeights = CorrectionWeights(),
    val spaceEdits: SpaceEditConfig = SpaceEditConfig(),
    val confusion: ConfusionConfig = ConfusionConfig(),
    val neighborDistance: Double = 1.5,
    val formsPerPrefix: Int = 6,
    val spatialSigma: Double = 0.35,
    val spatialScale: Double = 0.6,
    val rejectLimit: Int = 2,
    val languageWindow: Int = 4,
    val languagePrior: Double = 1.0,
    val preferredLanguageShare: Double = 0.75,
    val elisions: Map<String, List<String>> = mapOf("fr" to FRENCH_ELISIONS),
    val elisionInitials: String = "aeiouyh",
    val accentDominance: Double = 0.95,
    val noisy: NoisyConfig = NoisyConfig(),
    val foreignSlots: Int = 1,
) {
    init {
        require(neighborDistance > 0.0) { "La distance de voisinage doit être strictement positive ($neighborDistance)." }
        require(formsPerPrefix >= 1) { "Au moins une forme par préfixe ($formsPerPrefix)." }
        require(spatialSigma > 0.0) { "spatialSigma doit être strictement positif ($spatialSigma)." }
        require(spatialScale > 0.0 && spatialScale <= 1.0) { "spatialScale doit être dans ]0 ; 1] ($spatialScale)." }
        require(foreignSlots >= 0) { "foreignSlots doit être positif ou nul ($foreignSlots)." }
        require(rejectLimit >= 1) { "rejectLimit doit être au moins 1 ($rejectLimit)." }
        require(languageWindow >= 1) { "La fenêtre de langue doit contenir au moins un mot ($languageWindow)." }
        require(languagePrior > 0.0) { "Le poids de la langue de départ doit être strictement positif ($languagePrior)." }
        require(accentDominance > 0.5 && accentDominance <= 1.0) { "accentDominance doit être dans ]0,5 ; 1] ($accentDominance)." }
        require(preferredLanguageShare in 0.0..1.0) { "La part de la langue préférée doit être dans [0, 1] ($preferredLanguageShare)." }
    }

    companion object {
        /** Élisions françaises (§5.8), comme `WordPrefix`. */
        val FRENCH_ELISIONS: List<String> =
            listOf("c", "d", "j", "l", "m", "n", "s", "t", "qu", "jusqu", "lorsqu", "puisqu", "quoiqu")
    }
}
