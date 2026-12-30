package nextglyph.engine.training.game

import nextglyph.engine.training.FoldedText
import nextglyph.engine.training.TrainingSentence
import java.util.Locale
import kotlin.random.Random

/**
 * Un mot à écrire sous la dictée (#110), pris dans une phrase du projet.
 *
 * @property sentence la phrase entière, lue à voix haute.
 * @property start place du mot dans [sentence].
 * @property word le mot tel qu'il y est écrit.
 * @property typed ses lettres sans accents, de `a` à `z`.
 */
data class DictationItem(val sentenceId: Long, val sentence: String, val start: Int, val word: String, val typed: String) {
    /** La phrase avant le mot masqué. */
    val before: String get() = sentence.substring(0, start)

    /** La phrase après le mot masqué. */
    val after: String get() = sentence.substring(start + word.length)

    /** Ce que la voix dit : le mot, la phrase qui le situe, puis le mot encore. */
    val spoken: List<String> get() = listOf(word, sentence, word)
}

/** Choix des mots d'une séance de dictée, avec une graine injectée. Seules les phrases du projet les fournissent. */
object DictationWords {
    const val SESSION_SIZE: Int = 10
    const val MIN_LETTERS: Int = 4
    const val MAX_LETTERS: Int = 12

    private val TOKEN = Regex("[\\p{L}\\p{M}\\p{N}'’ʼ\\-‐‑]+")
    private val SEPARATOR = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    /**
     * Les mots de [sentence] qu'on peut dicter : 4 à 12 lettres, ni premier mot de la phrase (souvent un nom propre),
     * ni majuscule, ni apostrophe ou trait d'union, présents une seule fois et sans homophone courant connu dans
     * [language] ([Homophones]), et dont la graphie ne reste pas indécise ([UNDECIDABLE_FORMS]).
     */
    fun candidates(sentence: TrainingSentence, language: String): List<DictationItem> {
        val text = sentence.text
        val parts = text.split(SEPARATOR).map(::folded)
        val homophones = Homophones.of(language)
        return TOKEN.findAll(text).drop(1).mapNotNull { match ->
            val word = match.value
            if (word.first().isUpperCase()) return@mapNotNull null
            val typed = folded(word)
            if (typed.length !in MIN_LETTERS..MAX_LETTERS) return@mapNotNull null
            // Un mot écrit ailleurs dans la phrase donnerait la réponse à l'écran.
            if (typed.any { it !in 'a'..'z' } || typed in homophones || parts.count { it == typed } != 1) return@mapNotNull null
            if (language == "fr" && (sentence.id to typed) in UNDECIDABLE_FORMS) return@mapNotNull null
            DictationItem(sentence.id, text, match.range.first, word, typed)
        }.toList()
    }

    /** Au plus [count] mots différents, de phrases différentes, tirés au hasard. */
    fun draw(sentences: List<TrainingSentence>, language: String, random: Random, count: Int = SESSION_SIZE): List<DictationItem> {
        val items = ArrayList<DictationItem>()
        val used = HashSet<String>()
        for (sentence in sentences.shuffled(random)) {
            if (items.size >= count) break
            val item = candidates(sentence, language).filter { it.typed !in used }.randomOrNull(random) ?: continue
            used += item.typed
            items += item
        }
        return items
    }

    /**
     * Mots dont ni la voix ni la phrase ne fixent la graphie : accord qui dépend de qui parle (« Tu m'as trouvée » :
     * « trouvé » est aussi juste), genre ou nombre libre (« sans elle », « sans explication »). Relevés à la main dans
     * les phrases françaises du projet, par numéro de phrase et forme sans accent : à relire quand le corpus change.
     */
    private val UNDECIDABLE_FORMS = setOf(
        3459L to "trouvee",
        3177L to "reveille",
        829656L to "cafte",
        3300L to "elle",
        12752851L to "explication",
    )

    private fun folded(word: String): String = word.lowercase(Locale.ROOT).map { FoldedText.plain(it) }.joinToString("")
}

/**
 * Mots qui se prononcent comme un autre et que la phrase ne suffit pas toujours à départager : ils ne sont pas dictés.
 * Formes sans accents. Liste courte et volontairement large, **non exhaustive** ; les accords muets (« chante » et
 * « chantent ») relèvent de l'orthographe, que la phrase affichée permet de trancher.
 */
object Homophones {
    private val FRENCH = words(
        """
        vers verre vert verts vair mere meres maire mers pere peres paire pair perd perds sang sans cent cents sent sens
        sain sains sein seins saint saints ceint compte comptes conte contes comte chant chants champ champs coup coups
        cout couts cour cours court foie fois pain pains pins peint poids pois poix faire fere mais mets tant temps tend
        tends voie voies voix vois voit dent dents dans lait laid laids seau seaux saut sauts sceau sots tante tente
        tentes balade ballade chaine chene date dates datte dattes faim fins feint cher chers chere chair chaire conter
        compter leur leurs maitre maitres metre metres mettre pause pose poses port ports porc porcs pore pores reine
        reines renne rennes ancre encre quel quels quelle quelles tout tous toux celle selle selles sont cette sept pris
        prix puis puits plan plans plant plants salle sale sales signe signes cygne cygnes toit toits trait traits vain
        vains vingt vins ville villes mots maux peau peaux plaine pleine voile voiles amande amende butte chaud chaux
        lire lyre male malle noix noie appas appat fete fetes faite faites fais fait faits coeur coeurs choeur poil poils
        poele mure mures peux peut sais sait eaux haut hauts haute hautes hotte autel hotel aire aires noms fond fonds
        font mont monts pond pont rang rangs rend rends banc bancs vent vents vend vends lent lents camp camps quand
        quant point points poing poings laque laques rock corps balle balles bals colle colles mille tire tires quart
        quarts part parts pars sole vint tribu tribus tribut crie cries cris houx
        """,
    )
    private val ENGLISH = words(
        """
        there their theyre your youre hear here knew write right rite week weak wood would whole hole wear where ware
        weather whether allowed aloud bare bear blew blue brake break cell sell cent sent scent dear deer fair fare
        flour flower heal heel hour made maid mail male meat meet pail pale pair pear plain plane poor pour pore rain
        reign rein road rode role roll sail sale seam seem sole soul stair stare steal steel tail tale threw through
        waist waste wait weight which witch night knight sight site cite heard herd missed mist peace piece board bored
        dessert desert mind mined morning mourning passed past principal principle root route some none nose knows
        flew flue hair hare
        """,
    )
    private val SPANISH = words(
        """
        hola vaya valla baya haya halla hecho echo ojear hojear tubo tuvo bello vello baca vaca sabia savia bienes
        vienes rebelar revelar votar botar grabar gravar callo cayo rallar rayar pollo poyo arrollo arroyo hierba
        hierva honda onda hasta asta casa caza coser cocer sierra cierra siento ciento masa maza abrazar abrasar asar
        azar cima sima ablando hablando bota vota baron varon basto vasto cabo cavo ciervo siervo errar herrar rehusar
        reusar
        """,
    )
    private val DUTCH = words(
        """
        hard hart leiden lijden pijl peil rijst reist wijs weis nauw rauw rouw gauw douw dauw licht ligt wordt word
        hoort hoord wand want raad raat tijd teit vlijt vleit stijl steil wijd weid zijl zeil mijt meid mijd reizen
        rijzen meiden mijden pleit plijt kauw bloot noot nood boot bood lood loot moed moet bied biet
        """,
    )

    fun of(language: String): Set<String> = when (language) {
        "fr" -> FRENCH
        "en" -> ENGLISH
        "es" -> SPANISH
        "nl" -> DUTCH
        else -> emptySet()
    }

    private fun words(text: String): Set<String> = text.split(Regex("\\s+")).filterTo(HashSet()) { it.isNotEmpty() }
}
