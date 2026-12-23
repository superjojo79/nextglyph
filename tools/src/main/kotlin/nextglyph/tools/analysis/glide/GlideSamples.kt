package nextglyph.tools.analysis.glide

import nextglyph.engine.glide.GlideGeometry
import nextglyph.engine.glide.GlideLayout
import nextglyph.engine.glide.Point
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.tools.analysis.CorpusWords
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Tokenizer

/** Pourquoi une saisie du jeu n'est pas évaluée. */
enum class Exclusion(val label: String) {
    DUAL_FINGER("deux doigts"),
    NOT_A_WORD("cible qui n'est pas un mot"),
    SINGLE_KEY("moins de deux touches distinctes (un appui)"),
    OUT_OF_LEXICON("hors lexique"),
}

/**
 * Une saisie évaluée : [target] est la clé attendue, [previous] le mot précédent de la phrase (`null` en tête),
 * [trace] le tracé rééchantillonné.
 */
class GlideSample(
    val session: String,
    val target: String,
    val previous: String?,
    val trace: List<Point>,
    val plausible: Boolean,
) {
    /** Nombre de lettres du mot (apostrophes et traits d'union non comptés). */
    val length: Int get() = target.count { it in 'a'..'z' }
}

/** Un groupe d'évaluation : saisies retenues et saisies écartées par motif. */
class GlideGroup(val name: String, val language: Language) {
    val samples = ArrayList<GlideSample>()
    val excluded = java.util.EnumMap<Exclusion, Int>(Exclusion::class.java)

    val total: Int get() = samples.size + excluded.values.sum()

    /** Part des mots hors lexique parmi ceux qui auraient été évalués. */
    val outOfLexiconRate: Double
        get() {
            val unknown = excluded[Exclusion.OUT_OF_LEXICON] ?: 0
            return if (unknown == 0) 0.0 else unknown.toDouble() / (unknown + samples.size)
        }
}

/** Prépare les saisies d'un groupe à partir des enregistrements lus. */
class GlidePreparation(private val lexicons: LexiconSet, private val layout: GlideLayout, private val config: GlideConfig) {

    private val tokenizers = Language.entries.associateWith(::Tokenizer)
    private val elisions = config.engine.elisions[lexicons.language].orEmpty()

    fun add(group: GlideGroup, record: GlideRecord) {
        val target = targetKey(record.word)
        val exclusion = when {
            record.dualFinger -> Exclusion.DUAL_FINGER
            target == null -> Exclusion.NOT_A_WORD
            GlideLayout.keysOf(target).size < 2 -> Exclusion.SINGLE_KEY
            !known(target) -> Exclusion.OUT_OF_LEXICON
            else -> null
        }
        if (exclusion != null) {
            group.excluded.merge(exclusion, 1, Int::plus)
            return
        }
        val trace = GlideGeometry.resample(record.trace, config.points)
        val plausible = GlideGeometry.deviation(trace, layout.path(target!!)) <= config.plausibleDistance
        group.samples += GlideSample(record.session, target, previous(record, group.language), trace, plausible)
    }

    /** Clé du mot attendu : la ponctuation autour est retirée ; `null` s'il n'en reste pas un mot. */
    fun targetKey(word: String): String? =
        CorpusWords.keyOf(word.trim { !it.isLetterOrDigit() })?.takeIf { key -> key.any { it in 'a'..'z' } }

    /** Vrai si [key] est un mot du lexique, ou une élision suivie d'un mot du lexique à initiale admise. */
    fun known(key: String): Boolean {
        if (lexicons.containsKey(key)) return true
        val head = key.substringBefore('\'', "")
        val rest = key.substringAfter('\'', "")
        return head in elisions && rest.isNotEmpty() && rest[0] in config.engine.elisionInitials && lexicons.containsKey(rest)
    }

    /** Dernier mot (clé) avant celui de la saisie ; `null` en début de phrase ou après une ponctuation de fin. */
    fun previous(record: GlideRecord, language: Language): String? {
        val words = record.sentence.split(SPACES).filter { it.isNotEmpty() }
        val before = words.getOrNull(record.wordIndex - 1) ?: return null
        if (before.trimEnd { it in CLOSING }.lastOrNull()?.let { it in SENTENCE_END } == true) return null
        return tokenizers.getValue(language).tokens(before).lastOrNull()?.let(CorpusWords::keyOf)
    }

    private companion object {
        val SPACES = Regex("\\s+")
        const val CLOSING = "\"'»”’)]"
        const val SENTENCE_END = ".!?…"
    }
}
