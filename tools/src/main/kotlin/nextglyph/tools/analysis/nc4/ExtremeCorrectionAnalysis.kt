package nextglyph.tools.analysis.nc4

import nextglyph.engine.adapt.DistributionSource
import nextglyph.engine.extreme.AlphabeticGrid
import nextglyph.engine.extreme.ExtremeCells
import nextglyph.engine.extreme.ExtremeDecoding
import nextglyph.engine.extreme.ExtremeKeyboard
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.extreme.ExtremeLayouts
import nextglyph.engine.extreme.ExtremeTapInfo
import nextglyph.engine.extreme.ProtectedLetters
import nextglyph.engine.input.EnterBehavior
import nextglyph.engine.layout.KeyKind
import nextglyph.engine.layout.KeyboardGeometry
import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.ngram.NgramModel
import nextglyph.engine.predict.PredictionConfig
import nextglyph.engine.predict.Prudence
import nextglyph.engine.predict.noisy.NoisyConfig
import nextglyph.engine.profile.AndroidInputConstants
import nextglyph.engine.profile.InputProfileResolver
import nextglyph.engine.session.InputSession
import nextglyph.engine.session.PredictionStack
import nextglyph.engine.session.SessionField
import nextglyph.engine.text.TextNormalizer
import nextglyph.tools.analysis.nc2.StructureRates
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Réglages de la mesure de la correction sûre en mode extrême (NC4, issue #104).
 *
 * @property sentences phrases de test tirées au hasard par langue.
 * @property unknownSentences phrases de plus, par langue, tirées parmi celles qui ont un mot hors lexique.
 * @property sigmas écarts-types des frappes simulées, en cases.
 * @property rates taux de fautes de structure (lettre sautée, frappe en trop, inversion).
 * @property threads rejeux menés de front.
 * @property noisy réglages du décodeur à canal bruité de l'état « après » ; l'état « avant » est le même, sans le mode extrême.
 */
data class Nc4Config(
    val sentences: Int = 250,
    val unknownSentences: Int = 150,
    val sigmas: List<Double> = listOf(0.25, 0.35),
    val rates: StructureRates = StructureRates(),
    val seed: Long = 104,
    val threads: Int = 2,
    val prudences: List<Prudence> = Prudence.entries,
    val noisy: NoisyConfig = NoisyConfig(),
) {
    init {
        require(sentences >= 1) { "Au moins une phrase est attendue ($sentences)." }
        require(unknownSentences >= 0) { "Le nombre de phrases ne peut pas être négatif ($unknownSentences)." }
        require(sigmas.isNotEmpty() && sigmas.all { it >= 0.0 && it.isFinite() }) { "Les écarts-types doivent être positifs ou nuls ($sigmas)." }
        require(threads >= 1) { "Au moins un fil est attendu ($threads)." }
        require(prudences.isNotEmpty()) { "Au moins une prudence est attendue." }
    }
}

/**
 * Un mot d'une phrase : [text] est le mot voulu, en lettres `a`–`z`, si [typed] ; sinon un mot écrit d'office, sans être
 * tapé (chiffre, apostrophe).
 */
data class Nc4Word(val text: String, val typed: Boolean = true)

/** Une phrase à taper en [language]. */
class Nc4Sentence(val language: String, val words: List<Nc4Word>)

/**
 * Décompte des mots tapés. Une **faute** est un mot dont les lettres à l'écran avant l'espace ne sont pas le mot voulu ;
 * une **correction fausse**, un texte que la validation change sans obtenir le mot voulu.
 */
data class Nc4Tally(
    val words: Int = 0,
    val faults: Int = 0,
    val fixed: Int = 0,
    val wrong: Int = 0,
    val knownRight: Int = 0,
    val knownRightChanged: Int = 0,
    val unknownRight: Int = 0,
    val unknownRightChanged: Int = 0,
) {
    operator fun plus(o: Nc4Tally): Nc4Tally = Nc4Tally(
        words + o.words, faults + o.faults, fixed + o.fixed, wrong + o.wrong, knownRight + o.knownRight,
        knownRightChanged + o.knownRightChanged, unknownRight + o.unknownRight, unknownRightChanged + o.unknownRightChanged,
    )

    companion object {
        /** Un mot voulu [intended] : [typed] à l'écran avant l'espace, [result] après (mots séparés par des espaces). */
        fun of(intended: String, typed: String, result: String, known: Boolean): Nc4Tally {
            val fault = typed != intended
            val changed = result != typed
            return Nc4Tally(
                words = 1,
                faults = if (fault) 1 else 0,
                fixed = if (fault && result == intended) 1 else 0,
                wrong = if (changed && result != intended) 1 else 0,
                knownRight = if (!fault && known) 1 else 0,
                knownRightChanged = if (!fault && known && changed) 1 else 0,
                unknownRight = if (!fault && !known) 1 else 0,
                unknownRightChanged = if (!fault && !known && changed) 1 else 0,
            )
        }
    }
}

/** Résultat d'un réglage : sans ([before]) et avec ([after]) la correction sûre en mode extrême. */
class Nc4Result(val kind: ExtremeLayoutKind, val prudence: Prudence, val sigma: Double, val before: Nc4Tally, val after: Nc4Tally) {
    /** Critère de livraison : ni plus de corrections fausses, ni plus de mots hors lexique abîmés qu'avant. */
    val accepted: Boolean get() = after.wrong <= before.wrong && after.unknownRightChanged <= before.unknownRightChanged
}

/**
 * Rejoue des phrases dans une vraie [InputSession] avec le vrai [ExtremeKeyboard] (lettres actives et redistribution) :
 * un utilisateur simulé vise la case de chaque lettre voulue avec un écart gaussien et fait des fautes de structure.
 * [lexicons] est appelé une fois par rejeu (les rejeux menés de front ne partagent pas leurs [LexiconSet]).
 */
class ExtremeCorrectionAnalysis(
    private val lexicons: () -> Map<String, LexiconSet>,
    private val models: () -> Map<String, NgramModel>,
    private val config: Nc4Config = Nc4Config(),
) {

    /** Une frappe simulée par lettre voulue, fautes de structure comprises. */
    internal fun intentions(word: String, random: Random): List<Char> {
        val result = ArrayList<Char>(word.length + 1)
        var i = 0
        while (i < word.length) {
            val draw = random.nextDouble()
            val rates = config.rates
            when {
                word.length < 2 -> result += word[i]
                draw < rates.omission -> Unit
                draw < rates.omission + rates.insertion -> {
                    result += word[i]
                    result += neighbour(word[i], random)
                }
                draw < rates.omission + rates.insertion + rates.transposition && i + 1 < word.length -> {
                    result += word[i + 1]
                    result += word[i]
                    i++
                }
                else -> result += word[i]
            }
            i++
        }
        return result
    }

    // Frappe en trop : une case voisine dans la grille alphabétique, la même lettre au bord.
    private fun neighbour(c: Char, random: Random): Char {
        val g = AlphabeticGrid.indexOf(c) + if (random.nextBoolean()) 1 else -1
        return AlphabeticGrid.CHARS.getOrNull(g)?.takeIf { it in 'a'..'z' } ?: c
    }

    /**
     * Rejoue [sentences] sur la disposition extrême [kind] ; [correction] : avec la correction sûre en mode extrême.
     * [observe] reçoit chaque mot tapé : les lettres à l'écran avant l'espace et le texte obtenu après.
     */
    fun replay(
        sentences: List<Nc4Sentence>,
        kind: ExtremeLayoutKind,
        prudence: Prudence,
        sigma: Double,
        correction: Boolean,
        observe: (typed: String, result: String) -> Unit = { _, _ -> },
    ): Nc4Tally {
        val sets = lexicons()
        val editor = MeasureEditor()
        val session = InputSession(editor)
        val prediction = PredictionConfig(noisy = config.noisy.copy(extreme = correction))
        session.setPredictors(PredictionStack.build(sets, KeyboardLayouts.AZERTY, config = prediction), sets.keys.first())
        session.setNextWordModels(models())
        val layout = ExtremeLayouts.of(kind, LayoutKind.AZERTY)
        val geometry = KeyboardGeometry.compute(layout, WIDTH, ROW_HEIGHT)
        val cells = ExtremeCells(geometry)
        val keyboard = ExtremeKeyboard(layout)
        keyboard.setPrudence(prudence, 0L)
        // Les mêmes sources que l'application : distribution de la frappe et lettres protégées de la session.
        val source = DistributionSource(session::typingDistribution)
        val protection = ProtectedLetters(session::protectedLetters)
        val field = SessionField(
            InputProfileResolver.resolve(AndroidInputConstants.TYPE_CLASS_TEXT, 0, null), EnterBehavior.EnterKey, prudence = prudence,
        )
        val decoding = ExtremeDecoding()
        var tally = Nc4Tally()
        for ((index, sentence) in sentences.withIndex()) {
            // Même graine par phrase avec et sans correction : les mêmes points sont visés.
            val random = Random(config.seed * 1_000_003 + index)
            editor.clear()
            session.setPredictors(session.predictors, sentence.language)
            session.onStartInput(field, 0, 0)
            keyboard.reset()
            for ((word, typedWord) in sentence.words) {
                if (!typedWord) {
                    editor.commitText("$word ")
                    session.onSelectionUpdate(editor.length, editor.length, -1, -1)
                    continue
                }
                val before = tokens(editor.text)
                keyboard.setSource(source, 0L)
                keyboard.setProtection(protection, 0L)
                for (intended in intentions(word, random)) {
                    keyboard.setFree(session.state.free, 0L)
                    keyboard.onPrefix(session.state.prefix, 0L)
                    val g = AlphabeticGrid.indexOf(intended)
                    val rect = geometry.rows.flatMap { it }.first { it.key.kind == KeyKind.LETTER && it.key.label[0] == AlphabeticGrid.CHARS[g] }
                    for (attempt in 1..ATTEMPTS) {
                        val x = rect.centerX + (gaussian(random) * sigma).toFloat() * rect.width
                        val y = rect.centerY + (gaussian(random) * sigma).toFloat() * rect.height
                        val key = if (keyboard.decode(x, y, geometry, decoding)) decoding.key else null
                        // Hors des lettres (espace, ⌫, ponctuation), l'utilisateur vise de nouveau.
                        if (key == null || key.kind != KeyKind.LETTER || key.label[0] !in 'a'..'z') continue
                        session.onExtremeTap(ExtremeTapInfo(cells, x, y, key.label[0], true))
                        session.onKey(key)
                        deliver(editor, session)
                        break
                    }
                }
                val typed = tokens(editor.composing).joinToString(" ")
                if (typed.isEmpty()) continue
                session.onSpace()
                deliver(editor, session)
                val after = tokens(editor.text)
                // Le mot précédent repris par la correction (espace en trop) compte dans le résultat.
                var same = 0
                while (same < before.size && same < after.size && before[same] == after[same]) same++
                val lost = before.subList(same, before.size)
                val result = after.subList(same, after.size).joinToString(" ")
                val known = sets.values.any { it.containsKey(word) }
                observe(typed, result)
                tally += Nc4Tally.of((lost + word).joinToString(" "), (lost + typed).joinToString(" "), result, known)
            }
        }
        return tally
    }

    /** Mesure les deux dispositions à chaque prudence et chaque σ, sans puis avec la correction. */
    fun run(sentences: List<Nc4Sentence>, progress: (String) -> Unit = {}): List<Nc4Result> {
        require(sentences.isNotEmpty()) { "Aucune phrase à taper." }
        val pool = Executors.newFixedThreadPool(config.threads)
        try {
            val jobs = ExtremeLayoutKind.entries.flatMap { kind ->
                config.sigmas.flatMap { sigma ->
                    config.prudences.map { prudence ->
                        val replays = listOf(false, true).map { correction ->
                            pool.submit(Callable { replay(sentences, kind, prudence, sigma, correction) })
                        }
                        Triple(kind, sigma, prudence) to replays
                    }
                }
            }
            return jobs.map { (setting, replays) ->
                val (kind, sigma, prudence) = setting
                val result = Nc4Result(kind, prudence, sigma, await(replays[0]), await(replays[1]))
                progress("NC4 ${kind.name} σ $sigma ${prudence.name}")
                result
            }
        } finally {
            pool.shutdown()
        }
    }

    private fun deliver(editor: MeasureEditor, session: InputSession) {
        editor.deliver { cursor, start, end -> session.onSelectionUpdate(cursor, cursor, start, end) }
    }

    // L'erreur d'un rejeu (modèle illisible, par exemple) est rendue telle quelle, pas enveloppée par le fil.
    private fun await(replay: Future<Nc4Tally>): Nc4Tally = try {
        replay.get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    private fun gaussian(random: Random): Double = sqrt(-2.0 * ln(1.0 - random.nextDouble())) * cos(2.0 * Math.PI * random.nextDouble())

    private fun tokens(text: String): List<String> = text.split(' ').filter { it.isNotEmpty() }.map {
        try {
            TextNormalizer.normalize(it)
        } catch (_: IllegalArgumentException) {
            it.lowercase(Locale.ROOT)
        }
    }

    companion object {
        /** Largeur et hauteur de rangée d'un téléphone courant, en dp. */
        private const val WIDTH = 360f
        private const val ROW_HEIGHT = 52f
        private const val ATTEMPTS = 20

        /** Rapport Markdown des [results], obtenus avec [config] : la graine et la règle mesurée sont en tête. */
        fun render(results: List<Nc4Result>, config: Nc4Config): String {
            val text = StringBuilder()
            text.append("## Correction sûre en mode extrême\n\n")
            text.append("Graine ${config.seed} ; par langue, ${config.sentences} phrases et ${config.unknownSentences} de plus à mot hors lexique.\n")
            val threshold = config.noisy.extremeSoloThreshold
            val rule = if (threshold == null) {
                "le décodeur ne corrige que vers le mot que le moteur propose aussi"
            } else {
                "le décodeur corrige aussi seul à partir d'une probabilité de $threshold"
            }
            text.append("Règle « après » : $rule (`extremeSoloThreshold = $threshold`).\n\n")
            text.append("| disposition | prudence | σ | état | mots | fautes | corrigées juste | corrections fausses | justes du lexique changés | justes hors lexique changés |\n")
            text.append("|---|---|---:|---|---:|---:|---:|---:|---:|---:|\n")
            for (r in results) {
                for ((state, t) in listOf("avant" to r.before, "après" to r.after)) {
                    text.append("| ${r.kind.name} | ${r.prudence.name} | ${String.format(Locale.ROOT, "%.2f", r.sigma)} | $state | ${t.words} | ${t.faults} | ")
                    text.append("${t.fixed} | ${t.wrong} | ${t.knownRightChanged}/${t.knownRight} | ${t.unknownRightChanged}/${t.unknownRight} |\n")
                }
            }
            text.append('\n')
            for (kind in results.map { it.kind }.distinct()) {
                val refused = results.filter { it.kind == kind && !it.accepted }
                val verdict = if (refused.isEmpty()) {
                    "critère respecté à tous les réglages"
                } else {
                    "critère non respecté (${refused.joinToString { "${it.prudence.name} σ ${String.format(Locale.ROOT, "%.2f", it.sigma)}" }})"
                }
                text.append("- ${kind.name} : $verdict.\n")
            }
            return text.toString()
        }
    }
}
