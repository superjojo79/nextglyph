package nextglyph.engine.predict

import nextglyph.engine.lexicon.Lexicon
import nextglyph.engine.lexicon.LexiconBuilder
import nextglyph.engine.lexicon.LexiconSet
import nextglyph.engine.text.TextNormalizer
import java.util.Locale

/** Inversion à deux traits d'union : tapée collée ([typed], `atil`), elle désigne [key], de fréquence [frequency]. */
class GluedForm(val typed: String, val key: String, val frequency: Double)

/**
 * Inversions verbe-pronom du français (`est-ce`, `peut-on`, `a-t-il`), absentes des lexiques qui découpent les mots au
 * trait d'union (§5.5, §5.15). La liste des verbes est fermée et écrite à la main ; seules les inversions d'un verbe que
 * le lexique connaît sont ajoutées, avec une fréquence tirée de celle du verbe.
 */
internal object Inversions {

    /** Part de la fréquence du verbe donnée à chacune de ses inversions. */
    private const val SHARE = 50L

    private val FIRST = listOf("suis", "puis", "ai", "dois")
    private val SECOND = listOf("es", "as", "vas", "peux", "veux", "fais", "sais", "dois", "viens", "avais", "pourrais", "voudrais", "aimerais")
    private val THIRD = listOf(
        "est", "était", "serait", "peut", "doit", "faut", "fait", "veut", "sait", "vient", "dit", "voit", "prend",
        "avait", "aurait", "pourrait", "devrait", "faudrait", "vaut",
    )

    /** Troisième personne terminée par une voyelle : un `t` s'intercale (`a-t-il`). */
    private val THIRD_WITH_T = listOf("a", "va", "aura", "sera", "ira", "fera", "pourra", "voudra", "devra", "pense", "parle", "reste", "existe", "aime", "manque", "marche", "passe", "arrive")
    private val FIRST_PLURAL = listOf("avons", "sommes", "allons", "pouvons", "devons")
    private val SECOND_PLURAL = listOf("avez", "êtes", "allez", "pouvez", "voulez", "savez", "faites", "pourriez", "voudriez", "devez", "venez", "pensez", "connaissez")
    private val THIRD_PLURAL = listOf("sont", "ont", "vont", "peuvent", "doivent", "veulent", "font")

    private val SINGULAR = listOf("il", "elle", "on")
    private val WITH_CE = setOf("est", "était", "serait", "sont")

    /** Verbe et inversion écrite, pour toute la liste. */
    private val ALL: List<Pair<String, String>> = buildList {
        for (verb in FIRST) add(verb to "$verb-je")
        for (verb in SECOND) add(verb to "$verb-tu")
        for (verb in THIRD) {
            // « Il faut » est impersonnel : « faut-elle » n'existe pas.
            val pronouns = if (verb.startsWith("fau")) listOf("il") else SINGULAR
            for (pronoun in pronouns) add(verb to "$verb-$pronoun")
        }
        for (verb in THIRD_WITH_T) for (pronoun in SINGULAR) add(verb to "$verb-t-$pronoun")
        for (verb in FIRST_PLURAL) add(verb to "$verb-nous")
        for (verb in SECOND_PLURAL) add(verb to "$verb-vous")
        for (verb in THIRD_PLURAL) for (pronoun in listOf("ils", "elles")) add(verb to "$verb-$pronoun")
        for (verb in WITH_CE) add(verb to "$verb-ce")
    }

    /** Clés de toutes les inversions de la liste. */
    private val KEYS: Set<String> = ALL.mapTo(HashSet()) { TextNormalizer.normalize(it.second) }

    /** Vrai si [key] (clé normalisée) est une inversion de la liste. */
    fun isInversion(key: String): Boolean = key in KEYS

    /** Les inversions des verbes connus de [set] : le lexique à ajouter, et celles tapées collées (`atil`). */
    class Extension(val lexicon: Lexicon, val glued: List<GluedForm>)

    /** `null` si [set] ne connaît aucun des verbes. */
    fun extension(set: LexiconSet): Extension? {
        val builder = LexiconBuilder(set.languageTag)
        val glued = ArrayList<GluedForm>()
        var any = false
        val frequencies = HashMap<String, Long>()
        for ((verb, written) in ALL) {
            val frequency = frequencies.getOrPut(verb) {
                set.displayForms(TextNormalizer.normalize(verb)).filter { it.form.lowercase(Locale.ROOT) == verb }.sumOf { it.frequency }
            }
            // Un verbe trop rare pour que ses inversions pèsent est laissé de côté.
            val added = frequency / SHARE
            if (added <= 0L) continue
            builder.add(written, added)
            any = true
            if (written.count { it == '-' } > 1) {
                val key = TextNormalizer.normalize(written)
                glued += GluedForm(key.replace("-", ""), key, added.toDouble())
            }
        }
        return if (any) Extension(builder.build(), glued) else null
    }
}
