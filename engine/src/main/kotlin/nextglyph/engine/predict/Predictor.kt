package nextglyph.engine.predict

import nextglyph.engine.edit.ShiftState
import nextglyph.engine.glide.GlideWord
import nextglyph.engine.input.EditOperation
import nextglyph.engine.input.TextEdit
import nextglyph.engine.layout.KeyboardLayout
import nextglyph.engine.lexicon.Distribution
import nextglyph.engine.lexicon.LexiconAlphabet
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.noisy.NoisyCorrector
import nextglyph.engine.predict.noisy.NoisyVerdict
import nextglyph.engine.text.TextNormalizer
import nextglyph.engine.text.WordPrefix
import java.util.Locale

/**
 * Prédiction, validation par espace et bilinguisme (spec §5.4, §5.5, §5.8, §10.4, §10.6).
 *
 * API sans état propre (en dehors de la mémoire des refus, [RejectionStore]) : chaque appel prend
 * l'état (texte avant le curseur, [LanguageState], [PredictionSettings]) et renvoie une décision
 * ([Prediction]) ou une modification abstraite du texte ([TextEdit]) que l'IME applique via
 * `InputConnection`. Les modifications se composent avec celles de `nextglyph.engine.edit`
 * (ponctuation, typographie) : [commitSpace] se termine par une espace automatique marquée
 * ([TextEdit.endsWithAutoSpace]) que la ponctuation peut remplacer, et [commitBeforePunctuation]
 * valide le mot sans espace avant un signe (§5.6).
 *
 * Séquence type dans l'IME :
 * 1. après chaque frappe : `predict(texte, langue, réglages)` → barre et libellé de l'espace ;
 * 2. espace : `commitSpace(prédiction, langue, réglages)` → appliquer `edit`, garder `undo` et `language` ;
 * 3. ⌫ immédiatement après : `undo(texte, jeton, réglages)` → appliquer, sinon effacement normal ;
 * 4. ponctuation finale : `language.endSentence()`.
 *
 * **Erreurs d'espace** (§5.5, issue #52) : quand le texte tapé n'est pas un mot, les coupures (`jesuis`,
 * espace tapée sur `n`, `b`, `v`, `c`) et l'espace en trop (`ordina teur`, le mot précédent étant lu dans
 * [predict]) sont des candidats comme les autres ([SpaceEdits]) ; [Prediction.span] dit alors quel texte
 * [commitSpace] remplace et [UndoToken.typed] ce que [undo] restitue. Les bigrammes de [useNgrams] les départagent.
 *
 * @param lexicons lexiques actifs par code de langue (`fr`, `en`) ; l'ordre est celui des langues
 *   du [LanguageState] attendu.
 * @param layout disposition courante (adjacence des touches pour la correction).
 * @param blockedAutocommit clés qui ne peuvent jamais être insérées par complétion ou correction (cas 2
 *   du §5.5) : noms de contacts hors du contexte qui les justifie (§5.5, §6.3). Elles restent proposées
 *   dans la barre ; sans effet sur un mot tapé qui est déjà un mot (cas 1).
 * @param cacheSize nombre de textes tapés dont les candidats sont gardés en mémoire, par langue
 *   (0 : aucun cache). Les candidats d'une langue ne dépendent que du texte tapé : un cache évite de
 *   les recalculer après ⌫ ou dans les simulations. Avec un cache, l'instance n'est pas thread-safe.
 */
class Predictor(
    lexicons: Map<String, LexiconSet>,
    layout: KeyboardLayout,
    val config: PredictionConfig = PredictionConfig(),
    private val rejections: RejectionStore = InMemoryRejectionStore(),
    cacheSize: Int = 0,
    private val blockedAutocommit: (String) -> Boolean = { false },
) {
    /** Lexiques reçus, par code de langue, sans les inversions ajoutées (lus par la saisie par glissement). */
    val lexicons: Map<String, LexiconSet> = LinkedHashMap(lexicons)

    /** Codes des langues actives. */
    val languages: List<String> = lexicons.keys.toList()

    // Inversions verbe-pronom ajoutées au lexique français (`peut-on`, `a-t-il`).
    private val inversions: Inversions.Extension? = lexicons[LexiconLanguage.FRENCH]?.let(Inversions::extension)
    private val sets: List<LexiconSet> = languages.map {
        val set = lexicons.getValue(it)
        if (it == LexiconLanguage.FRENCH && inversions != null) set + inversions.lexicon else set
    }
    private val adjacency = KeyAdjacency(layout, config.neighborDistance)
    private val substitution = SpatialSubstitution(layout, config)
    private val sources: List<CandidateSource> = sets.map {
        CandidateSource(it, adjacency, config, substitution, if (it.language == LexiconLanguage.FRENCH) inversions?.glued.orEmpty() else emptyList())
    }
    // Avec un second avis, le moteur lit RANKER_POOL formes par préfixe au lieu de formsPerPrefix, comme dans les
    // mesures du rapport LM1 ; ces sources et leur cache ne servent qu'alors.
    private val wideSources: List<CandidateSource> by lazy {
        val wide = config.copy(formsPerPrefix = maxOf(config.formsPerPrefix, RANKER_POOL))
        sets.map {
            CandidateSource(it, adjacency, wide, substitution, if (it.language == LexiconLanguage.FRENCH) inversions?.glued.orEmpty() else emptyList())
        }
    }
    private val wideCaches: List<LruCache>? by lazy { if (cacheSize > 0) sets.map { LruCache(cacheSize) } else null }
    private val display = DisplayForms(config.accentDominance)
    private val spaceEdits = SpaceEdits(languages.map { lexicons.getValue(it) }, languages, config.spaceEdits)
    private val confusions = Confusions(config.confusion)
    private val elisionWords: Set<String> = config.elisions.values.flatten().toSet()
    private val frenchIndex = languages.indexOfFirst { it in config.elisions.keys }
    private val caches: List<LruCache>? =
        if (cacheSize > 0) sets.map { LruCache(cacheSize) } else null
    private val noisy = NoisyCorrector(sets, layout, config.noisy)

    init {
        require(cacheSize >= 0) { "La taille du cache doit être positive ou nulle ($cacheSize)." }
        require(languages.isNotEmpty()) { "Au moins une langue active est requise." }
        lexicons.forEach { (code, set) ->
            require(set.language == code) { "Le lexique de « $code » est en « ${set.language} »." }
        }
    }

    /**
     * Prépare ce qui se calcule une fois par lexique (issue #104), pour ne pas le faire pendant la saisie : l'index des
     * blocs les plus chargés, que la correction automatique sûre soit activée ou non, puis sa calibration. À appeler
     * hors du fil de frappe ; [from] : prédicteur des mêmes lexiques déjà préparé.
     */
    fun prepare(from: Predictor? = null) {
        for (set in sets) set.prepare()
        noisy.prepare(from?.noisy)
    }

    /** Oublie le texte tapé gardé par la correction automatique sûre (§12) : au changement de champ. */
    fun forget() = noisy.forget()

    /**
     * Modèles de mot suivant par code de langue (issue #51) qui départagent les coupures des erreurs d'espace
     * (issue #52, §5.5) par `P(droite | gauche)` et choisissent entre les formes confondues d'après le mot précédent
     * (issue #55, §5.5). Vide : unigrammes, aucune confusion corrigée. Rien n'en est retenu d'autre.
     */
    fun useNgrams(models: Map<String, NgramModel>) {
        spaceEdits.models = LinkedHashMap(models)
        confusions.models = LinkedHashMap(models)
        noisy.models = languages.map { models[it] }
    }

    private val frequent = HashMap<String, List<String>>()

    /** Les [limit] mots les plus fréquents de la langue [code] (vide si elle n'est pas active). */
    fun frequentWords(code: String, limit: Int): List<String> {
        val i = languages.indexOf(code)
        if (i < 0) return emptyList()
        return frequent.getOrPut("$code:$limit") { sets[i].completions("", limit).map { it.form }.distinct() }
    }

    /** État de langue de départ, [preferred] étant la langue préférée (§10.6, §14). */
    fun initialLanguageState(preferred: String): LanguageState =
        LanguageState.initial(languages, preferred, config.languageWindow, config.languagePrior, config.preferredLanguageShare)

    /**
     * Décision de l'espace et barre de suggestions pour le texte [textBeforeCursor] (au moins
     * `WordPrefix.LOOKBACK` caractères ; `null` si indisponible).
     *
     * [taps] : frappes du mot en cours, qui pondèrent les substitutions d'après la position réelle des
     * doigts (issue #53) ; `null` si inconnues.
     *
     * @throws IllegalArgumentException si [language] ne porte pas sur les langues de ce prédicteur.
     */
    fun predict(textBeforeCursor: CharSequence?, language: LanguageState, settings: PredictionSettings, taps: WordTaps? = null, ranker: CandidateRanker? = null): Prediction {
        requireLanguages(language)
        val sentence = language.sentenceLanguage
        if (!settings.suggestionsEnabled) return Prediction("", "", SpaceCase.DISABLED, "", emptyList(), SuggestionBar.EMPTY, sentence)
        val raw = WordPrefix.currentWord(textBeforeCursor, 0, elisionLanguage(language)).orEmpty()
        if (raw.isEmpty()) return Prediction("", "", SpaceCase.NO_WORD, "", emptyList(), SuggestionBar.EMPTY, sentence)
        val key = keyOf(raw) ?: return Prediction(raw, "", SpaceCase.LITERAL, raw, emptyList(), SuggestionBar.EMPTY, sentence)
        val technical = Confusions.isTechnical(textBeforeCursor, raw)
        return decide(raw, key, language, settings, taps, previousWord(textBeforeCursor, raw), contextWord(textBeforeCursor, raw), technical, ranker)
    }

    /**
     * Décision pour le mot [raw] de clé [key] déjà extraits (simulations, mesures) ; voir [predict].
     * Les candidats ne passent pas par le cache quand des frappes de la disposition normale s'alignent sur [key] ; des
     * frappes du mode extrême ([WordTaps.surface]) n'y changent rien : seule la correction automatique sûre les lit.
     *
     * [previous] : le mot écrit juste avant une seule espace, elle-même juste avant [raw] (`null` sinon) : il permet
     * de supprimer une espace en trop (§5.5, issue #52). [context] : le mot qui précède [raw] une seule espace,
     * même après une élision (`qu'il a`), qui décide entre les formes confondues (issue #55) ; `null` si inconnu
     * (début de phrase, ponctuation, trait d'union). [technical] : le mot en cours est collé à `@`, `/`, `_` ou à un
     * point intérieur ; il n'est alors jamais remplacé, pas plus qu'un sigle (§5.5, issue #55).
     */
    fun decide(
        raw: String,
        key: String,
        language: LanguageState,
        settings: PredictionSettings,
        taps: WordTaps? = null,
        previous: String? = null,
        context: String? = null,
        technical: Boolean = false,
        ranker: CandidateRanker? = null,
    ): Prediction {
        requireLanguages(language)
        val literal = config.confusion.protectTechnical && (technical || Confusions.isAcronym(raw))
        val weights = languageWeights(language)
        val active = sets.filterIndexed { i, _ -> weights[i] > 0.0 }
        val activeWeights = weights.filter { it > 0.0 }
        val aligned = taps?.alignedTo(key)
        val spatialTaps = if (aligned != null && taps.surface == null) taps else null
        val judgedTaps = if (taps?.surface == null || config.noisy.extreme) aligned else null
        val sentenceSet = sets[languages.indexOf(language.sentenceLanguage)]
        var isWord = false
        var total = 0.0
        val scores = LinkedHashMap<String, ScoredKey>()
        val readers = if (ranker == null) sources else wideSources
        val cached = if (ranker == null) caches else wideCaches
        // Langue dominante et ses candidats : la barre leur réserve ses cases (§5.4).
        val dominantIndex = languages.indexOf(language.dominant)
        var dominantKeys = emptySet<String>()
        val respelled = HashSet<String>()
        for (i in sets.indices) {
            val pi = weights[i]
            if (pi <= 0.0) continue
            val found = if (spatialTaps != null) {
                readers[i].lookup(key, spatialTaps)
            } else {
                cached?.get(i)?.getOrPut(key) { readers[i].lookup(key) } ?: readers[i].lookup(key)
            }
            if (i == dominantIndex) dominantKeys = found.top.mapTo(HashSet()) { it.key }
            isWord = isWord || found.isWord
            respelled += found.respelled
            total += pi * found.total
            for (c in found.top) {
                val previous = scores[c.key]
                scores[c.key] = c.copy(score = (previous?.score ?: 0.0) + pi * c.score)
            }
        }
        // Erreurs d'espace (issue #52) : coupures du texte tapé, espace en trop avec le mot précédent. Elles
        // concourent avec les autres candidats, sous la même règle de dominance.
        val edits = if (settings.autocommitEnabled && !literal) spaceEditsFor(raw, key, previous, spatialTaps, isWord, weights) else emptyList()
        val editsByKey = HashMap<String, SpaceEdit>()
        for (edit in edits) {
            editsByKey[edit.key] = edit
            scores[edit.key] = ScoredKey(edit.key, edit.score)
            total += edit.score
        }
        // Les candidats des langues sont fusionnés puis ramenés aux formsPerPrefix meilleurs.
        val pool = if (ranker == null) config.formsPerPrefix else maxOf(config.formsPerPrefix, RANKER_POOL)
        val engineRanked = if (total <= 0.0) emptyList() else scores.values.sortedWith(CandidateSource.SCORE_ORDER).take(pool).map {
            val edit = editsByKey[it.key]
            if (edit == null) {
                Candidate(it.key, display(raw, it, active, activeWeights, sentenceSet), it.score / total)
            } else {
                Candidate(it.key, editText(edit, active, activeWeights, sentenceSet), it.score / total, edit.replaces)
            }
        }
        // Second avis facultatif : il réordonne les candidats, puis seuls les meilleurs sont gardés.
        // Pas d'avis sur les corrections d'espace : le modèle n'a pas été mesuré sur elles.
        // Une correction d'espace trop faible pour être affichée est écartée au lieu de priver le mot d'avis.
        val submitted = engineRanked.filterNot { it.key in editsByKey }
        val eligible = submitted.size > 1 && engineRanked.take(config.formsPerPrefix).none { it.key in editsByKey }
        val opinion = if (eligible) ranker?.rank(submitted)?.let { applyOpinion(submitted, it) } else null
        val ranked = (opinion ?: engineRanked).take(config.formsPerPrefix)
        // Reclassés, les candidats ne s'insèrent seuls qu'avec une probabilité d'au moins rankedMinProb (rapport LM2).
        val minProb = if (opinion == null) settings.prudence.minProb else settings.prudence.rankedMinProb(language.sentenceLanguage)
        val p1 = ranked.getOrNull(0)?.probability ?: 0.0
        val p2 = ranked.getOrNull(1)?.probability ?: 0.0
        val top = ranked.firstOrNull()
        val topEdit = top?.let { editsByKey[it.key] }
        val dominant = settings.autocommitEnabled && !literal && top != null && p1 >= minProb &&
            p1 >= settings.prudence.minRatio * p2 && !isRejected(top.replaces ?: raw, top.text) &&
            !(topEdit?.parts ?: listOf(top.key)).any(blockedAutocommit)
        // Correction automatique sûre (issue #104, §10.4) : pour une faute (ni complétion, ni signe omis, ni erreur
        // d'espace), le décodeur à canal bruité décide seul : il corrige au-delà du seuil de la prudence et retient
        // sinon la correction du moteur. Sans frappes, sans mots à portée ou hors budget, le moteur décide.
        val engineFix = top != null && topEdit == null && !isCompletionOrSign(key, top.key)
        // Un `z` voulu (graphie admise récrite) n'est pas une faute de position : le moteur garde la main.
        val deliberate = top != null && top.key in respelled
        val judged = if (settings.autocommitEnabled && !literal && !isWord && !deliberate && judgedTaps != null && (!dominant || engineFix)) {
            noisy.judge(key, judgedTaps, taps!!.spatial, context, weights, taps.surface)
        } else {
            null
        }
        // Juge neuronal (issue #105) : l'a priori des mots de la langue de la phrase est repris d'après la phrase. Sans
        // avis (pas de modèle, ou pas encore calculé), le décodeur décide seul.
        val weighed = judged?.let { inContext(it, ranker, raw, sentenceSet, active, activeWeights) }
        // Une élision sans apostrophe (`simportant`) n'est pas une lettre en trop : le décodeur s'abstient et le
        // moteur ne l'ampute pas non plus.
        val verdict = weighed?.takeUnless { isElided(key, it.word, weights) }
        // Mode extrême (§5.15, NC4) : par défaut le décodeur n'y corrige que vers le mot que le moteur propose aussi.
        val noisyFix = verdict?.takeIf {
            val floor = if (taps?.surface == null || (engineFix && it.word == top.key)) 0.0 else config.noisy.extremeSoloThreshold
            floor != null && it.posterior >= maxOf(settings.prudence.noisyThreshold, floor) && !blockedAutocommit(it.word)
        }
            ?.let { Candidate(it.word, display.forCandidate(raw, it.word, active, sentenceSet, activeWeights), it.posterior) }
            ?.takeIf { !isRejected(raw, it.text) }
        val shown = if (noisyFix == null) ranked else (listOf(noisyFix) + ranked.filter { it.key != noisyFix.key }).take(config.formsPerPrefix)
        val dominantFinal = when {
            noisyFix != null -> true
            verdict != null && engineFix -> false
            judged != null && engineFix && isElided(key, top.key, weights) -> false
            else -> dominant
        }
        // Un mot très rare, absorbé par l'espace en trop qui le sépare de son début, n'est pas un mot (§5.5, cas 3).
        val absorbed = isWord && dominant && topEdit?.replaces != null
        // Formes confondues (`a`/`à`, `ces`/`ses`) : le mot précédent choisit, sinon l'autre forme est seulement proposée.
        val alternatives = if (isWord && !literal && !absorbed && context != null) confusions.alternatives(language.sentenceLanguage, raw, context) else emptyList()
        val offered = alternatives.filter { it.share >= config.confusion.offerShare && it.total >= config.confusion.minOfferCount }.map { it.text }
        var case: SpaceCase
        val inserted: String
        var span = raw
        when {
            literal -> {
                case = SpaceCase.LITERAL
                inserted = raw
            }
            isWord && !absorbed -> {
                case = SpaceCase.WORD
                val restored = if (settings.autocommitEnabled) display.forTypedWord(raw, key, active, sentenceSet, activeWeights) else raw
                val kept = if (restored != raw && isRejected(raw, restored)) raw else restored
                val swap = alternatives.firstOrNull()?.takeIf { isConfident(it, settings) && !isRejected(raw, it.text) }
                inserted = if (kept == raw && swap != null) swap.text else kept
            }
            dominantFinal -> {
                case = SpaceCase.DOMINANT
                inserted = shown[0].text
                span = shown[0].replaces ?: raw
            }
            else -> {
                case = SpaceCase.LITERAL
                inserted = raw
            }
        }
        val elided = if (!literal && isElision(key, language)) "$raw'" else null
        var result = inserted
        // Apostrophe que le mot suivant révèle (`sil faut` → `s'il faut`) : le mot précédent est remplacé avec le mot en cours.
        val fixed = if (previous != null && span == raw) nextWordFix(previous, inserted, language, settings, literal) else null
        if (fixed != null && !isRejected("$previous $raw", "$fixed $inserted")) {
            span = "$previous $raw"
            result = "$fixed $inserted"
            case = SpaceCase.DOMINANT
        }
        val words = barWords(key, shown, scores.values, editsByKey.keys, dominantIndex, dominantKeys) {
            display(raw, it, active, activeWeights, sentenceSet)
        }
        val bar = bar(raw, span, key, case, result, words, active, activeWeights, offered, elided, sentenceSet)
        // Faute probable laissée telle quelle (correction retenue ou sous le seuil) : à ne pas apprendre aussitôt.
        val held = case == SpaceCase.LITERAL && verdict != null && (dominant || verdict.posterior >= HELD_POSTERIOR)
        return Prediction(raw, key, case, result, shown, bar, language.sentenceLanguage, span, held)
    }

    /**
     * [verdict] repris par le juge neuronal. Seuls les mots connus de la langue de la phrase lui sont soumis : le modèle
     * ignore les autres langues et les pénaliserait à tort. Le texte tapé [raw] l'est aussi : le modèle peut attendre un
     * mot que le lexique n'a pas.
     */
    private fun inContext(
        verdict: NoisyVerdict,
        ranker: CandidateRanker?,
        raw: String,
        sentenceSet: LexiconSet,
        active: List<LexiconSet>,
        activeWeights: List<Double>,
    ): NoisyVerdict {
        if (ranker == null) return verdict
        val words = verdict.ranked.map { it.word }.filter(sentenceSet::containsKey)
        if (words.isEmpty()) return verdict
        val probabilities = ranker.contextProbabilities(words.map { display.forCandidate(raw, it, active, sentenceSet, activeWeights) } + raw)
        // Avis incomplet ou incohérent : ignoré.
        if (probabilities == null || probabilities.size != words.size + 1 || probabilities.any { !(it >= 0.0 && it <= 1.0) }) return verdict
        return verdict.withContext(words.zip(probabilities).toMap(), config.noisy.judgeWeight, probabilities.last())
    }

    /** [key] est [word] précédé d'une élision française à laquelle manque l'apostrophe. */
    private fun isElided(key: String, word: String, weights: DoubleArray): Boolean {
        if (frenchIndex < 0 || weights[frenchIndex] <= 0.0 || word.isEmpty() || word[0] !in config.elisionInitials) return false
        return key.endsWith(word) && key.dropLast(word.length) in config.elisions.getValue(languages[frenchIndex])
    }

    /**
     * Le candidat [candidate] complète le texte tapé [key] ou ne fait qu'y rétablir une apostrophe ou un trait d'union
     * (`bonj` → `bonjour`, `cest` → `c'est`, `lecol` → `l'ecole`) : ce n'est pas une faute, le décodeur n'en juge pas.
     */
    private fun isCompletionOrSign(key: String, candidate: String): Boolean =
        candidate.filter { it != '\'' && it != '-' }.startsWith(key.filter { it != '\'' && it != '-' })

    /**
     * De l'avis ne sont retenus que l'ordre et les probabilités : le texte inséré reste celui du moteur. Un avis qui ne
     * porte pas exactement sur les mêmes candidats (périmé) ou dont une probabilité n'est pas dans [0 ; 1] est ignoré.
     */
    private fun applyOpinion(engine: List<Candidate>, opinion: List<Candidate>): List<Candidate>? {
        val byKey = engine.associateBy { it.key }
        if (opinion.size != engine.size || opinion.mapTo(HashSet()) { it.key } != byKey.keys) return null
        if (opinion.any { !(it.probability >= 0.0 && it.probability <= 1.0) }) return null
        return opinion.map { byKey.getValue(it.key).copy(probability = it.probability) }
    }

    /**
     * Apostrophe que [next] révèle dans [previous] : en français (la phrase, ou son début, le mot ambigu pouvant la faire
     * passer pour anglaise), et seulement devant un mot français.
     */
    private fun nextWordFix(previous: String, next: String, language: LanguageState, settings: PredictionSettings, literal: Boolean): String? {
        if (!settings.autocommitEnabled || literal || frenchIndex < 0) return null
        val french = LexiconLanguage.FRENCH
        if (language.sentenceLanguage != french && language.sentenceStartLanguage != french) return null
        val key = keyOf(next) ?: return null
        return if (sets[frenchIndex].containsKey(key)) NextWordFixes.fix(previous, next) else null
    }

    /** La forme [alternative] remplace le mot tapé sans demander (§5.5, issue #55) : part et occurrences selon la prudence. */
    private fun isConfident(alternative: Alternative, settings: PredictionSettings): Boolean =
        alternative.auto && settings.autocommitEnabled &&
            alternative.share >= settings.prudence.confusionShare && alternative.total >= settings.prudence.confusionCount

    private fun spaceEditsFor(raw: String, key: String, previous: String?, taps: WordTaps?, isWord: Boolean, weights: DoubleArray): List<SpaceEdit> {
        val result = ArrayList<SpaceEdit>()
        if (!isWord) result += spaceEdits.splits(raw, key, taps, weights)
        val previousKey = previous?.takeIf { !Confusions.isAcronym(it) }?.let(::keyOf)
        if (previous != null && previousKey != null) {
            spaceEdits.join(previous, previousKey, raw, key, isWord, weights)?.let(result::add)
        }
        return result
    }

    /** Texte inséré par une correction d'espace : chaque mot en forme d'affichage, séparés par une espace (un seul mot : espace supprimée). */
    private fun editText(edit: SpaceEdit, active: List<LexiconSet>, activeWeights: List<Double>, sentenceSet: LexiconSet): String =
        edit.parts.indices.joinToString(" ") { display.forCandidate(edit.rawParts[it], edit.parts[it], active, sentenceSet, activeWeights) }

    /**
     * Le mot écrit juste avant [raw], séparé de lui par une seule espace ordinaire (`null` sinon : ponctuation,
     * espace insécable, élision, début de champ, mot coupé par la fenêtre lue, mot collé à un chiffre ou à un
     * trait d'union).
     */
    private fun previousWord(text: CharSequence?, raw: String): String? {
        if (text == null || raw.isEmpty() || !text.endsWith(raw)) return null
        val space = text.length - raw.length - 1
        if (space < 1 || text[space] != ' ') return null
        var start = space
        while (start > 0 && text[start - 1].isLetter()) start--
        if (start == space) return null
        if (start == 0 && text.length >= WordPrefix.LOOKBACK) return null
        if (start > 0 && (text[start - 1].isDigit() || text[start - 1] in JOINERS)) return null
        return text.substring(start, space)
    }

    /**
     * Le mot écrit juste avant [raw], séparé de lui par une seule espace ordinaire, comme [previousWord] mais aussi
     * après une élision (`qu'il a`) ; `null` si ce mot est collé à un trait d'union, à un chiffre, à `@`, `/`, `_`, ou à
     * une apostrophe qui ne suit pas une élision (`aujourd'hui`), ou si la fenêtre lue le coupe.
     */
    private fun contextWord(text: CharSequence?, raw: String): String? {
        if (text == null || raw.isEmpty() || !text.endsWith(raw)) return null
        return wordBeforeSpace(text, text.length - raw.length - 1)
    }

    /** Le mot qui précède l'espace ordinaire à l'indice [space] de [text], aux conditions de [contextWord]. */
    private fun wordBeforeSpace(text: CharSequence, space: Int): String? {
        if (space < 1 || text[space] != ' ') return null
        var start = space
        while (start > 0 && text[start - 1].isLetter()) start--
        if (start == space) return null
        if (start == 0 && text.length >= WordPrefix.LOOKBACK) return null
        val word = text.substring(start, space)
        if (start > 0) {
            val joiner = text[start - 1]
            if (joiner.isDigit() || joiner == '-' || joiner == '‑') return null
            if (joiner in APOSTROPHES && !endsWithElision(text, start - 1)) return null
        }
        return word.takeUnless { Confusions.isTechnical(text.subSequence(0, space), it) }
    }

    /**
     * Mot précédent d'un glissement, en minuscules, pour le curseur qui suit [text] : le mot qui précède l'unique espace
     * finale, ou une élision collée (`l'`) que [knows] reconnaît ; `null` sinon.
     */
    internal fun glidePrevious(text: CharSequence?, knows: (String) -> Boolean): String? {
        if (text.isNullOrEmpty()) return null
        if (text.last() == ' ') return wordBeforeSpace(text, text.length - 1)?.lowercase(Locale.ROOT)
        val last = text.length - 1
        if (text[last] !in APOSTROPHES || !endsWithElision(text, last)) return null
        var start = last
        while (start > 0 && text[start - 1].isLetter()) start--
        return (text.substring(start, last).lowercase(Locale.ROOT) + "'").takeIf(knows)
    }

    /**
     * Forme affichée du mot glissé [word], comme une suggestion ; [shift] : initiale majuscule pour
     * [ShiftState.ONCE], tout en capitales pour [ShiftState.LOCKED].
     */
    fun glideText(word: GlideWord, language: LanguageState, shift: ShiftState): String {
        requireLanguages(language)
        val weights = languageWeights(language)
        val active = sets.filterIndexed { i, _ -> weights[i] > 0.0 }
        val sentenceSet = sets[languages.indexOf(language.sentenceLanguage)]
        val rest = word.key.removePrefix(word.elision)
        val text = word.elision + display.forCandidate("", rest, active, sentenceSet, weights.filter { it > 0.0 })
        return when (shift) {
            ShiftState.OFF -> text
            ShiftState.ONCE -> text.replaceFirstChar { it.titlecase(Locale.ROOT) }
            ShiftState.LOCKED -> text.uppercase(Locale.ROOT)
        }
    }

    /** Vrai si les lettres qui précèdent l'apostrophe en [apostrophe] sont une élision (`qu'`, `l'`). */
    private fun endsWithElision(text: CharSequence, apostrophe: Int): Boolean {
        var start = apostrophe
        while (start > 0 && text[start - 1].isLetter()) start--
        return start < apostrophe && text.substring(start, apostrophe).lowercase(Locale.ROOT) in elisionWords
    }

    /**
     * Validation par espace (§5.5) : remplace le mot en cours par [Prediction.inserted] et ajoute
     * une espace automatique. Sans mot en cours, ou suggestions désactivées, insère une simple espace.
     */
    fun commitSpace(prediction: Prediction, language: LanguageState, settings: PredictionSettings): Commit {
        if (prediction.case == SpaceCase.NO_WORD || prediction.case == SpaceCase.DISABLED) {
            return Commit(TextEdit(listOf(EditOperation.InsertText(" "))), null, language)
        }
        val edit = TextEdit(replace(prediction.span, prediction.inserted + " "), endsWithAutoSpace = true)
        val undo = if (prediction.inserted != prediction.span) UndoToken(prediction.span, prediction.inserted, prediction.case) else null
        return Commit(edit, undo, observe(language, prediction.inserted, settings))
    }

    /**
     * Validation du mot en cours avant un signe de ponctuation (§5.6, « Pendant un mot en cours ») :
     * mêmes règles que l'espace, sans espace automatique ; le signe est ensuite appliqué par le
     * module de ponctuation. Pas de jeton d'annulation : le ⌫ suivant efface le signe.
     */
    fun commitBeforePunctuation(prediction: Prediction, language: LanguageState, settings: PredictionSettings): Commit {
        if (prediction.case == SpaceCase.NO_WORD || prediction.case == SpaceCase.DISABLED) return Commit(TextEdit.NONE, null, language)
        return Commit(TextEdit(replace(prediction.span, prediction.inserted)), null, observe(language, prediction.inserted, settings))
    }

    /**
     * Tap sur une suggestion (§5.4) : remplace le mot en cours par [suggestion] et ajoute une espace automatique,
     * sauf après une apostrophe ou un trait d'union final (`j'`) : la suite s'écrit collée (§5.8).
     */
    fun pickSuggestion(prediction: Prediction, suggestion: Suggestion, language: LanguageState, settings: PredictionSettings): Commit {
        val replaced = when {
            suggestion.isTyped || suggestion.text == prediction.inserted -> prediction.span
            else -> prediction.candidates.firstOrNull { it.text == suggestion.text }?.replaces ?: prediction.word
        }
        val joined = suggestion.text.isNotEmpty() && suggestion.text.last() in JOINERS
        val edit = TextEdit(replace(replaced, if (joined) suggestion.text else suggestion.text + " "), endsWithAutoSpace = !joined)
        return Commit(edit, null, observe(language, suggestion.text, settings))
    }

    /**
     * Annulation d'une validation automatique par ⌫ (§5.5) : si [textBeforeCursor] se termine par le
     * texte inséré suivi de l'espace automatique, le remplace par le texte tapé à l'origine, sans
     * espace, et compte un refus (sauf incognito). Renvoie `null` si l'annulation ne s'applique pas
     * (l'IME efface alors normalement).
     */
    fun undo(textBeforeCursor: CharSequence?, token: UndoToken, settings: PredictionSettings): TextEdit? {
        val expected = token.inserted + " "
        if (textBeforeCursor == null || !textBeforeCursor.endsWith(expected)) return null
        if (settings.learningEnabled) rejections.recordRejection(token.typed, token.inserted)
        return TextEdit(replace(expected, token.typed))
    }

    /**
     * Vrai si le refus de [token] a atteint `rejectLimit` : la correction n'est plus appliquée (§5.5,
     * « Apprentissage du refus »). À appeler après [undo].
     */
    fun isRefusalLearned(token: UndoToken): Boolean = rejections.rejections(token.typed, token.inserted) >= config.rejectLimit

    /**
     * Score de langue après la validation du texte [text] (un mot, ou une élision et son mot :
     * `l'école` compte `l'` puis `école`). Utilisé par les validations ; à appeler aussi par l'IME
     * pour un mot terminé autrement (ponctuation tapée sans validation, par exemple). En mode mot de
     * passe, rien n'est observé (§7.2).
     */
    fun observe(language: LanguageState, text: String, settings: PredictionSettings = PredictionSettings()): LanguageState {
        requireLanguages(language)
        if (settings.profile == FieldProfile.PASSWORD) return language
        var state = language
        for (key in observedKeys(text)) state = state.observe(evidence(key, language.languages))
        return state
    }

    /**
     * Indice de langue du mot [key] (§10.6) : `(f_L) / Σ f`, où `f_L` est la fréquence du mot
     * divisée par la masse totale du lexique `L` ; tous nuls pour un mot inconnu.
     */
    fun evidence(key: String, order: List<String> = languages): DoubleArray {
        val f = DoubleArray(order.size) { i ->
            val set = sets[languages.indexOf(order[i])]
            set.displayForms(set.accepted.preferredOf(key) ?: key).sumOf { it.frequency.toDouble() } / set.totalMass
        }
        val sum = f.sum()
        if (sum > 0.0) for (i in f.indices) f[i] /= sum
        return f
    }

    /**
     * Distribution mélangée de la lettre suivante pour l'adaptation visuelle (§10.6, « Mélange ») :
     * `P(c | p) = Σ π_L · P_L(c | p)`, sur les langues où [prefix] est connu (poids renormalisés) ;
     * `P(fin | p)` de même. La masse est `Σ π_L · masse_L(p) / masse_L` (relative). Utilisable comme
     * `DistributionSource` du calcul des poids (`nextglyph.engine.adapt`).
     */
    fun distribution(prefix: String, language: LanguageState): Distribution {
        requireLanguages(language)
        val weights = languageWeights(language)
        val parts = sets.indices.mapNotNull { i ->
            if (weights[i] <= 0.0) return@mapNotNull null
            val d = sets[i].distribution(prefix)
            if (d.isUnknownPrefix) null else Triple(weights[i], d, sets[i].totalMass)
        }
        if (parts.isEmpty()) return Distribution.UNKNOWN
        if (parts.size == 1) return parts[0].second
        val norm = parts.sumOf { it.first }
        val probabilities = DoubleArray(LexiconAlphabet.SIZE)
        var end = 0.0
        var mass = 0.0
        for ((pi, d, root) in parts) {
            val w = pi / norm
            for (c in probabilities.indices) probabilities[c] += w * d.probability(LexiconAlphabet.CHARS[c])
            end += w * d.endProbability
            mass += pi * d.totalMass / root
        }
        return Distribution(false, mass, end, probabilities)
    }

    /**
     * Distribution de la lettre suivante qui tient compte des apostrophes et traits d'union que l'on n'a pas tapés
     * (mode extrême, §5.15) : aux mots qui commencent par [prefix] s'ajoutent, avec le poids que leur donne la
     * correction (§5.5, §10.4), ceux qui s'écrivent avec un signe omis (`aujourd'hui`, `peut-être`) et les élisions
     * françaises (`ces` → `c'es`, d'où le `t` de `c'est`). Une lettre qu'une correction attend reste ainsi tapable.
     * Inconnue seulement si aucune de ces lectures n'est connue.
     */
    fun typingDistribution(prefix: String, language: LanguageState): Distribution {
        requireLanguages(language)
        if (prefix.isEmpty()) return distribution(prefix, language)
        val weights = languageWeights(language)
        val parts = sets.indices.mapNotNull { i ->
            if (weights[i] <= 0.0) return@mapNotNull null
            val readings = Readings()
            addReadings(readings, i, prefix)
            if (readings.mass > 0.0) Triple(weights[i], readings, sets[i].totalMass) else null
        }
        if (parts.isEmpty()) return Distribution.UNKNOWN
        val norm = parts.sumOf { it.first }
        val probabilities = DoubleArray(LexiconAlphabet.SIZE)
        var end = 0.0
        var mass = 0.0
        for ((pi, readings, root) in parts) {
            val w = pi / norm / readings.mass
            for (c in probabilities.indices) probabilities[c] += w * readings.letters[c]
            end += w * readings.end
            mass += pi * readings.mass / root
        }
        return Distribution(false, mass, end, probabilities)
    }

    /** Masses cumulées des lectures d'un texte tapé dans une langue. */
    private class Readings {
        val letters = DoubleArray(LexiconAlphabet.SIZE)
        var end = 0.0
        var mass = 0.0

        /** Ajoute une lecture d'un seul mot : [next] est sa lettre suivante, `null` s'il est complet. */
        fun addNext(next: Char?, amount: Double) {
            mass += amount
            if (next == null) end += amount else letters[LexiconAlphabet.CHARS.indexOf(next)] += amount
        }

        /** Ajoute la lecture de distribution [d] avec le poids [weight], limitée aux lettres [only] si elles sont données. */
        fun add(d: Distribution, weight: Double, only: String? = null) {
            if (d.isUnknownPrefix) return
            val w = weight * d.totalMass
            for (c in letters.indices) {
                val char = LexiconAlphabet.CHARS[c]
                if (only != null && char !in only) continue
                val share = w * d.probability(char)
                letters[c] += share
                if (only != null) mass += share
            }
            if (only == null) {
                mass += w
                end += w * d.endProbability
            }
        }
    }

    private fun addReadings(readings: Readings, language: Int, prefix: String) {
        val set = sets[language]
        readings.add(set.distribution(prefix), 1.0)
        for (i in 1..prefix.length) {
            for (separator in SEPARATORS) {
                readings.add(set.distribution(prefix.substring(0, i) + separator + prefix.substring(i)), config.correction.separator)
            }
        }
        for (glued in sources[language].glued) {
            if (glued.typed.startsWith(prefix)) readings.addNext(glued.typed.getOrNull(prefix.length), config.correction.separator * glued.frequency)
        }
        for ((elision, weight) in sources[language].elisions) {
            if (!prefix.startsWith(elision)) continue
            val rest = prefix.substring(elision.length)
            if (rest.isEmpty()) {
                readings.add(set.distribution(""), weight, only = config.elisionInitials)
            } else if (rest[0] in config.elisionInitials) {
                readings.add(set.distribution(rest), weight)
            }
        }
    }

    /**
     * Comme [contextSign], en tenant compte de la phrase : la virgule devient `?` quand le texte [textBeforeCursor]
     * commence comme une question et que le curseur suit un mot complet.
     */
    fun contextSign(word: String, textBeforeCursor: CharSequence?, language: LanguageState): String {
        val sign = contextSign(word, language)
        if (sign != COMMA || textBeforeCursor == null) return sign
        val key = if (word.isEmpty()) null else keyOf(word)
        if (key != null && sets.none { it.containsKey(key) }) return sign
        val truncated = textBeforeCursor.length >= WordPrefix.LOOKBACK
        return if (Questions.isQuestion(textBeforeCursor, language.sentenceLanguage, truncated)) "?" else sign
    }

    /**
     * Signe que propose la touche de ponctuation dynamique du mode extrême (§5.15) après le mot en cours [word] :
     * l'apostrophe après une élision (`j`, `qu`) ou quand le mot la continue souvent (`aujourd`), le trait d'union
     * quand le mot le continue souvent (`peut`), la virgule sinon.
     */
    fun contextSign(word: String, language: LanguageState): String {
        requireLanguages(language)
        val key = keyOf(word) ?: return COMMA
        if (isElision(key, language)) return "'"
        val d = distribution(key, language)
        return when {
            d.probability('\'') >= SIGN_SHARE -> "'"
            d.probability('-') >= SIGN_SHARE -> "-"
            else -> COMMA
        }
    }

    /** Vrai si [key] est une élision du français actif, présente dans son lexique avec l'apostrophe. */
    private fun isElision(key: String, language: LanguageState): Boolean =
        frenchIndex >= 0 && language.weights[frenchIndex] > 0.0 && sources[frenchIndex].elisions.any { it.first == key }

    private fun requireLanguages(language: LanguageState) {
        require(language.languages == languages) {
            "L'état de langue porte sur ${language.languages}, le prédicteur sur $languages."
        }
    }

    private fun languageWeights(language: LanguageState): DoubleArray = language.weights

    /** Langue dont les élisions sont retirées du mot en cours : le français s'il a un poids non nul. */
    private fun elisionLanguage(language: LanguageState): String =
        if (frenchIndex >= 0 && language.weights[frenchIndex] > 0.0) languages[frenchIndex] else ""

    private fun keyOf(raw: String): String? {
        val key = try {
            TextNormalizer.normalize(raw.replace('‑', '-'))
        } catch (_: IllegalArgumentException) {
            return null
        }
        return key.takeIf(LexiconAlphabet::isValidKey)
    }

    private fun display(raw: String, candidate: ScoredKey, active: List<LexiconSet>, activeWeights: List<Double>, sentenceSet: LexiconSet): String {
        if (candidate.restStart == 0) return display.forCandidate(raw, candidate.key, active, sentenceSet, activeWeights)
        // Élision reconstituée : l'élision garde la casse tapée, le mot élidé est restitué.
        val elisionLength = candidate.restStart - 1
        val head = raw.take(elisionLength)
        val rest = display.forCandidate(raw.drop(elisionLength).lowercase(Locale.ROOT), candidate.key.substring(candidate.restStart), active, sentenceSet, activeWeights)
        return "$head'$rest"
    }

    private fun isRejected(raw: String, inserted: String): Boolean = rejections.rejections(raw, inserted) >= config.rejectLimit

    private fun bar(
        raw: String,
        typed: String,
        key: String,
        case: SpaceCase,
        inserted: String,
        words: List<BarWord>,
        active: List<LexiconSet>,
        activeWeights: List<Double>,
        offered: List<String>,
        elided: String?,
        sentenceSet: LexiconSet,
    ): SuggestionBar {
        val list = ArrayList<Suggestion>(BAR_SIZE + 2)
        val seen = HashSet<String>()
        fun add(suggestion: Suggestion) {
            if (list.size < BAR_SIZE && seen.add(suggestion.text.lowercase(Locale.ROOT))) list += suggestion
        }
        val replaces = inserted != raw
        when (case) {
            SpaceCase.WORD -> {
                add(Suggestion(inserted, highlighted = replaces))
                if (replaces) add(Suggestion(raw, isTyped = true))
                if (elided != null) add(Suggestion(elided))
                for (text in offered) add(Suggestion(text))
                for (variant in variants(raw, key, active, activeWeights, sentenceSet)) add(Suggestion(variant))
            }
            SpaceCase.DOMINANT -> {
                add(Suggestion(inserted, highlighted = true))
                add(Suggestion(typed, isTyped = true))
            }
            // Sigle ou mot technique laissé tel quel (`ARMOR`) : la graphie de la variante reste proposée.
            else -> preferredSpelling(raw, key, sentenceSet)?.let { add(Suggestion(it)) }
        }
        // La forme élidée (`j'`, `qu'`) vient avant les complétions : elle se tape ainsi d'un seul appui.
        if (elided != null) add(Suggestion(elided))
        // Au plus `foreignSlots` candidats hors de la langue dominante ; les autres ne reprennent que des cases restées vides.
        var foreign = 0
        val deferred = ArrayList<BarWord>()
        for (word in words) {
            if (word.foreign && foreign >= config.foreignSlots) {
                deferred += word
                continue
            }
            val size = list.size
            add(Suggestion(word.text))
            if (word.foreign && list.size > size) foreign++
        }
        for (word in deferred) add(Suggestion(word.text))
        return SuggestionBar.of(list)
    }

    /** Candidat de la barre : son texte, et s'il est hors de la langue dominante. */
    private class BarWord(val text: String, val foreign: Boolean)

    /**
     * Candidats offerts à la barre pour le mot de clé [key] : ceux de [shown], dans leur ordre, puis les autres
     * candidats de la langue dominante, qu'une langue secondaire a pu chasser du classement commun.
     */
    private fun barWords(
        key: String,
        shown: List<Candidate>,
        scores: Collection<ScoredKey>,
        edits: Set<String>,
        dominantIndex: Int,
        dominantKeys: Set<String>,
        text: (ScoredKey) -> String,
    ): List<BarWord> {
        // Une correction d'espace n'appartient à aucune langue : elle ne compte pas comme étrangère.
        fun foreign(candidate: String) = candidate !in edits && candidate !in dominantKeys && !sets[dominantIndex].containsKey(candidate)
        val words = shown.filter { it.key != key }.map { BarWord(it.text, foreign(it.key)) }
        val kept = shown.mapTo(HashSet()) { it.key }
        val others = scores.filter { it.key != key && it.key in dominantKeys && it.key !in kept }
            .sortedWith(CandidateSource.SCORE_ORDER)
            .map { BarWord(text(it), false) }
        return words + others
    }

    /**
     * Variantes d'un mot tapé, proposées dans la barre sans jamais être insérées automatiquement :
     * la forme proposée d'une graphie admise dans la langue de la phrase (`armor` → `armour`), ses autres formes d'affichage (`a` → `à`), l'élision française qu'il peut cacher (`jaime` →
     * `j'aime`) et les mots obtenus en insérant une apostrophe ou un trait d'union (`its` → `it's`,
     * `well` → `we'll`).
     */
    private fun variants(raw: String, key: String, active: List<LexiconSet>, activeWeights: List<Double>, sentenceSet: LexiconSet): List<String> {
        val result = ArrayList<String>()
        preferredSpelling(raw, key, sentenceSet)?.let { result += it }
        for (set in active) {
            for (entry in set.displayForms(key)) {
                if (DisplayForms.isPlausibleCase(entry.form)) result += DisplayForms.applyTypedCase(entry.form, raw)
            }
        }
        if (frenchIndex >= 0 && sets[frenchIndex] in active) {
            for (elision in config.elisions.getValue(languages[frenchIndex])) {
                val rest = key.removePrefix(elision)
                if (rest.length == key.length || rest.isEmpty() || rest[0] !in config.elisionInitials) continue
                if (sets[frenchIndex].containsKey(rest) && sets[frenchIndex].containsKey("$elision'")) {
                    result += raw.take(elision.length) + "'" + display.forCandidate(raw.drop(elision.length).lowercase(Locale.ROOT), rest, active, sets[frenchIndex], activeWeights)
                }
            }
        }
        for (i in 1 until key.length) {
            for (separator in SEPARATORS) {
                val variant = key.substring(0, i) + separator + key.substring(i)
                val forms = active.flatMap { it.displayForms(variant) }
                forms.maxByOrNull { it.frequency }?.let { result += DisplayForms.applyTypedCase(it.form, raw) }
            }
        }
        return result
    }

    /** Forme proposée par [set] pour la graphie admise de clé [key], dans la casse de [raw] ; `null` sans elle. */
    private fun preferredSpelling(raw: String, key: String, set: LexiconSet): String? {
        val preferred = set.accepted.preferredOf(key) ?: return null
        val forms = set.displayForms(preferred)
        val form = forms.firstOrNull { it.form == preferred } ?: forms.maxByOrNull { it.frequency }
        return form?.let { DisplayForms.applyTypedCase(it.form, raw) }
    }

    private fun observedKeys(text: String): List<String> {
        // Une correction d'espace insère plusieurs mots (`je suis`) : chacun compte pour le score de langue.
        if (' ' in text) return text.split(' ').filter { it.isNotEmpty() }.flatMap(::observedKeys)
        val key = keyOf(text) ?: return emptyList()
        val apostrophe = key.indexOf('\'')
        if (frenchIndex >= 0 && apostrophe > 0 && key.length > apostrophe + 1) {
            val elision = key.substring(0, apostrophe)
            if (elision in config.elisions.getValue(languages[frenchIndex])) {
                return listOf(key.substring(0, apostrophe + 1), key.substring(apostrophe + 1))
            }
        }
        return listOf(key)
    }

    /** Nombre de textes tapés en cache, par langue (vide sans cache). */
    internal fun cachedTexts(): List<Int> = caches?.map { it.size }.orEmpty()

    /** Cache LRU : au-delà de [capacity] entrées, la moins récemment lue est retirée. */
    private class LruCache(private val capacity: Int) {
        private val map = LinkedHashMap<String, LanguageCandidates>(INITIAL_CAPACITY, LOAD_FACTOR, true)

        val size: Int get() = map.size

        fun getOrPut(key: String, compute: () -> LanguageCandidates): LanguageCandidates {
            map[key]?.let { return it }
            val value = compute()
            map[key] = value
            if (map.size > capacity) {
                val eldest = map.keys.iterator()
                eldest.next()
                eldest.remove()
            }
            return value
        }

        private companion object {
            const val INITIAL_CAPACITY = 16
            const val LOAD_FACTOR = 0.75f
        }
    }

    private companion object {
        /** Probabilité a posteriori à partir de laquelle un texte laissé tel quel est tenu pour une faute probable. */
        private const val HELD_POSTERIOR = 0.5

        /** Candidats soumis au second avis. */
        const val RANKER_POOL = 20

        const val BAR_SIZE = 3
        const val COMMA = ","

        /** Part des continuations à partir de laquelle la touche dynamique propose l'apostrophe ou le trait d'union. */
        const val SIGN_SHARE = 0.2
        val SEPARATORS = charArrayOf('\'', '-')
        const val JOINERS = "'’ʼ-‑"
        const val APOSTROPHES = "'’ʼ"

        /** Opérations qui remplacent [old] (juste avant le curseur) par [new], en gardant leur début commun. */
        fun replace(old: String, new: String): List<EditOperation> {
            val common = old.commonPrefixWith(new).length
            val ops = ArrayList<EditOperation>(2)
            if (old.length > common) ops += EditOperation.DeleteBeforeCursor(old.length - common)
            if (new.length > common) ops += EditOperation.InsertText(new.substring(common))
            return ops
        }
    }
}
