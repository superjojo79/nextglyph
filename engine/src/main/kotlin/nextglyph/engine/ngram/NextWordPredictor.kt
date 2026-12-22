package nextglyph.engine.ngram

import nextglyph.engine.predict.Candidate
import nextglyph.engine.predict.CandidateRanker
import nextglyph.engine.predict.LanguageState
import nextglyph.engine.predict.Suggestion
import java.util.Locale

/**
 * Réglages de [NextWordPredictor].
 *
 * @property groupMinProbability probabilité minimale (`P(w1 | contexte) · P(w2 | contexte, w1)`, mélangée
 *   entre langues) pour proposer un groupe de deux mots dans la troisième case.
 * @property candidates nombre de mots demandés à chaque modèle pour le classement.
 */
data class NextWordConfig(
    val groupMinProbability: Double = 0.12,
    val candidates: Int = 5,
) {
    init {
        require(groupMinProbability in 0.0..1.0) { "La probabilité minimale d'un groupe doit être dans [0, 1] ($groupMinProbability)." }
        require(candidates >= SLOTS) { "Au moins $SLOTS candidats sont nécessaires ($candidates)." }
    }

    companion object {
        /** Nombre de cases de la barre. */
        const val SLOTS: Int = 3
    }
}

/**
 * Prédiction du mot suivant (issue #51) : au plus trois propositions après le dernier mot saisi,
 * mélangées entre les langues actives selon leur poids (`score = Σ π_L · P_L(mot | contexte)`, §10.6).
 *
 * Aucune donnée de l'utilisateur n'est retenue : le texte est lu à chaque appel. Sans modèle pour
 * les langues actives, ou sans contexte exploitable, la liste est vide.
 *
 * @param models modèles par code de langue (`fr`, `en`), comme les lexiques.
 */
class NextWordPredictor(
    models: Map<String, NgramModel>,
    private val config: NextWordConfig = NextWordConfig(),
) {
    private val models: Map<String, NgramModel> = LinkedHashMap(models)

    /** Langues pour lesquelles un modèle est disponible. */
    val languages: Set<String> get() = models.keys

    /** Vrai si au moins un modèle est disponible. */
    val isAvailable: Boolean get() = models.isNotEmpty()

    /**
     * Propositions classées (la première au centre de la barre) après [textBefore].
     *
     * - La troisième est le meilleur groupe de deux mots s'il atteint [NextWordConfig.groupMinProbability],
     *   sinon le troisième meilleur mot. Un mot qui finit par une apostrophe (`j'`) est collé au suivant.
     * - [capitalize] met la première lettre en majuscule (début de phrase) ; `I` reste `I`.
     * - Le texte lu est borné à [NextWordContext.LOOKBACK] caractères.
     * - [neural] : second avis dans la langue [neuralLanguage], qui choisit les mots parmi les suivants du modèle et les mots [frequent] ; tant
     *   qu'il n'est pas disponible, le classement du n-gramme reste. Le groupe de deux mots reste celui du n-gramme.
     */
    fun suggest(
        textBefore: CharSequence?,
        language: LanguageState,
        capitalize: Boolean,
        neural: CandidateRanker? = null,
        frequent: List<String> = emptyList(),
        neuralLanguage: String = FRENCH,
    ): List<Suggestion> {
        val scores = HashMap<String, Double>()
        val groups = HashMap<String, Double>()
        for ((tag, model) in models) {
            val weight = language.weight(tag)
            if (weight <= 0.0) continue
            val context = NextWordContext.read(textBefore, tag == FRENCH || tag.startsWith("$FRENCH-")) ?: continue
            val words = model.next(context, config.candidates)
            for (word in words) scores.merge(word.text, weight * word.probability, Double::plus)
            for (first in words.take(NextWordConfig.SLOTS)) {
                for (second in model.next(context + first.text, NextWordConfig.SLOTS)) {
                    groups.merge(join(first.text, second.text), weight * first.probability * second.probability, Double::plus)
                }
            }
        }
        val engine = scores.entries.sortedWith(RANKING).take(NextWordConfig.SLOTS).map { it.key }
        // Sans proposition du n-gramme, rien n'est montré : l'avis ne fait que choisir autrement.
        val singles = neural?.takeIf { engine.isNotEmpty() }?.let { opinion(it, neuralLanguage, language.weight(neuralLanguage), textBefore, frequent) } ?: engine
        val group = groups.entries.filter { it.value >= config.groupMinProbability && it.key !in singles }.minWithOrNull(RANKING)
        val ranked = if (group != null && singles.size >= 2) singles.take(2) + group.key else singles
        return ranked.map { Suggestion(if (capitalize) capitalized(it) else it) }
    }

    /** Les mots choisis par [neural] parmi les suivants du n-gramme de [tag] et [frequent], ou `null` en attendant. */
    private fun opinion(neural: CandidateRanker, tag: String, share: Double, textBefore: CharSequence?, frequent: List<String>): List<String>? {
        val model = models[tag] ?: return null
        // Le modèle n'a qu'une langue : mêlé à une autre, il en effacerait les propositions.
        if (share < NEURAL_MIN_SHARE) return null
        val context = NextWordContext.read(textBefore, tag == FRENCH) ?: return null
        val pool = (model.next(context, NEURAL_FOLLOWERS).map { it.text } + frequent).distinctBy { it.lowercase(Locale.ROOT) }
        if (pool.size < 2) return null
        val offered = pool.toHashSet()
        val ranked = neural.rank(pool.map { Candidate(it, it, 1.0 / pool.size) }) ?: return null
        // L'avis n'est retenu que s'il réordonne exactement les mots soumis.
        val texts = ranked.map { it.text }
        if (texts.size != pool.size || texts.toHashSet() != offered) return null
        return texts.take(NextWordConfig.SLOTS)
    }

    private fun join(first: String, second: String): String = if (first.endsWith('\'')) first + second else "$first $second"

    private fun capitalized(text: String): String = text.replaceFirstChar { it.titlecase(Locale.ROOT) }

    companion object {
        /** Mots fréquents du lexique soumis à l'avis neuronal, en plus des suivants du n-gramme (rapport LM1). */
        const val NEURAL_FREQUENT: Int = 150

        private const val NEURAL_MIN_SHARE = 0.9
        private const val FRENCH = "fr"

        /** Suivants du n-gramme soumis à l'avis neuronal (rapport LM1). */
        private const val NEURAL_FOLLOWERS = 30

        private val RANKING: Comparator<Map.Entry<String, Double>> =
            compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key }
    }
}
