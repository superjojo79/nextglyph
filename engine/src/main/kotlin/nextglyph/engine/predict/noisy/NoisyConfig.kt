package nextglyph.engine.predict.noisy

import kotlin.math.ln

/**
 * Réglages du décodeur à canal bruité de la correction automatique sûre (issue #104, §10.4), repris de la mesure NC2
 * (`docs/analysis/NC2-fautes-structure-modele-extreme.md`).
 *
 * @property enabled décodeur actif ; sinon le moteur décide seul, comme avant #104.
 * @property extreme décodeur consulté aussi pour les frappes du mode extrême (§5.15) ; il ne l'est pas sans [enabled].
 * @property extremeSoloThreshold en mode extrême, probabilité a posteriori minimale pour que le décodeur corrige vers un
 *   mot que le moteur ne propose pas (le seuil de la prudence s'applique aussi) ; `null` : jamais (mesure NC4). Vers
 *   le mot que le moteur propose aussi, le seuil de la prudence suffit.
 * @property maxErrors fautes au plus entre le texte tapé et le mot corrigé (NC2 : 2).
 * @property sigma écart-type des frappes, en largeurs de touche (NC2 : 0,30).
 * @property omissionCost coût (log) d'une lettre sautée ; [insertionCost] d'une frappe en trop ; [transpositionCost]
 *   de deux lettres inversées.
 * @property oovPrior probabilité a priori que le texte tapé soit un mot hors lexique voulu (NC1 : 0,03).
 * @property contextWeight poids λ du bigramme dans `P(mot | précédent) = λ · P_bigramme + (1 − λ) · P_unigramme`.
 * @property judgeWeight poids α du modèle neuronal, quand il juge : `(1 − α) · P(mot) + α · P(mot | phrase)` (LM4).
 * @property followers suivants du mot précédent lus dans le modèle de bigrammes.
 * @property calibrationWords mots fréquents qui mesurent l'échelle des mots hors lexique (nats par lettre).
 * @property minLength, [maxLength] longueurs du texte tapé pour lesquelles le décodeur est consulté.
 * @property beam préfixes gardés à chaque position ; [nodeBudget] états créés au plus par appel, sinon le décodeur
 *   renonce ; [cacheLimit] distributions gardées en mémoire.
 */
data class NoisyConfig(
    val enabled: Boolean = true,
    val extreme: Boolean = true,
    val extremeSoloThreshold: Double? = null,
    val maxErrors: Int = 2,
    val sigma: Double = 0.30,
    val omissionCost: Double = ln(0.008),
    val insertionCost: Double = ln(0.008),
    val transpositionCost: Double = ln(0.004),
    val oovPrior: Double = 0.03,
    val contextWeight: Double = 0.7,
    val followers: Int = 3000,
    val judgeWeight: Double = 0.5,
    val calibrationWords: Int = 2000,
    val minLength: Int = 2,
    val maxLength: Int = 24,
    val beam: Int = 60,
    val nodeBudget: Int = 20_000,
    val cacheLimit: Int = 2_000,
) {
    init {
        require(maxErrors >= 0) { "maxErrors ne peut pas être négatif ($maxErrors)." }
        require(extremeSoloThreshold == null || extremeSoloThreshold in 0.0..1.0) { "extremeSoloThreshold doit être dans [0, 1] ($extremeSoloThreshold)." }
        require(sigma > 0.0 && sigma.isFinite()) { "sigma doit être strictement positif ($sigma)." }
        require(omissionCost < 0.0 && insertionCost < 0.0 && transpositionCost < 0.0) { "Les coûts sont des logarithmes de probabilités (< 0)." }
        require(oovPrior > 0.0 && oovPrior < 1.0) { "oovPrior doit être dans ]0 ; 1[ ($oovPrior)." }
        require(contextWeight in 0.0..1.0) { "contextWeight doit être dans [0, 1] ($contextWeight)." }
        require(judgeWeight in 0.0..1.0) { "judgeWeight doit être dans [0, 1] ($judgeWeight)." }
        require(followers >= 1) { "Au moins un suivant ($followers)." }
        require(calibrationWords >= 1) { "Au moins un mot de calibration ($calibrationWords)." }
        require(minLength >= 1 && maxLength >= minLength) { "Longueurs invalides ($minLength, $maxLength)." }
        require(beam >= 1) { "Le faisceau doit garder au moins un préfixe ($beam)." }
        require(nodeBudget >= 1) { "Le budget doit être strictement positif ($nodeBudget)." }
        require(cacheLimit >= 1) { "Le cache doit garder au moins une distribution ($cacheLimit)." }
    }
}
