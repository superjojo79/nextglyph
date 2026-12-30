package nextglyph.tools.training

import nextglyph.engine.text.TextNormalizer
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.Tokenizer
import nextglyph.tools.wordlists.canonicalApostrophes
import java.util.Locale

/**
 * Règles de sélection des phrases d'entraînement (issue #107) : 4 à 9 mots, 20 à 60 caractères,
 * phrase complète (lettre initiale, ponctuation finale simple), ponctuation simple, ni chiffre ni
 * URL (liste blanche de caractères), pas de nom propre probable (majuscule hors début de phrase,
 * sauf « I » et ses contractions en anglais), mots présents dans la liste de la langue, et sujets
 * sensibles écartés par une liste de mots interdits.
 */
object PhraseRules {

    const val MIN_WORDS: Int = 4
    const val MAX_WORDS: Int = 9
    const val MIN_CHARS: Int = 20
    const val MAX_CHARS: Int = 60
    const val PHRASES_PER_LANGUAGE: Int = 200

    enum class Rejection(val label: String) {
        LENGTH("longueur hors de 20 à 60 caractères"),
        CHARACTER("caractère interdit : chiffre, URL ou ponctuation non simple"),
        FORM("phrase incomplète ou ponctuation mal placée"),
        WORD_COUNT("nombre de mots hors de 4 à 9"),
        PROPER_NOUN("nom propre probable"),
        BANNED_WORD("mot interdit : sujet sensible"),
        UNKNOWN_WORD("mot absent de la liste de mots de la langue"),
    }

    sealed interface Verdict {
        object Accepted : Verdict
        data class Rejected(val reason: Rejection) : Verdict
    }

    private val WHITESPACE = Regex("\\s+")

    /** Nettoyage : trim, espaces uniques, apostrophes droites. */
    fun clean(text: String): String = canonicalApostrophes(text.trim().replace(WHITESPACE, " "))

    /**
     * Verdict sans la liste de mots (structure, ponctuation, capitales, mots interdits) : sert à
     * relire les fichiers versionnés sans dépendre des données téléchargées.
     */
    fun structuralVerdict(text: String, language: Language): Verdict {
        val cleanText = clean(text)
        if (cleanText.length !in MIN_CHARS..MAX_CHARS) return Verdict.Rejected(Rejection.LENGTH)
        for (ch in cleanText) if (!isAllowed(ch)) return Verdict.Rejected(Rejection.CHARACTER)
        if (cleanText.last() !in ".!?") return Verdict.Rejected(Rejection.FORM)
        if (cleanText.dropLast(1).any { it == '!' || it == '?' }) return Verdict.Rejected(Rejection.FORM)
        if (!cleanText.first().isLetter()) return Verdict.Rejected(Rejection.FORM)
        if (cleanText.contains(" ,") || cleanText.contains(" .") || cleanText.contains("..")) {
            return Verdict.Rejected(Rejection.FORM)
        }
        val tokens = Tokenizer(language).tokens(cleanText)
        if (tokens.size !in MIN_WORDS..MAX_WORDS) return Verdict.Rejected(Rejection.WORD_COUNT)
        tokens.forEachIndexed { index, token ->
            if (token.any { it.isUpperCase() }) {
                if (index == 0) {
                    if (token.indexOfFirst { it.isUpperCase() } != 0) return Verdict.Rejected(Rejection.PROPER_NOUN)
                    val key = normalizeOrNull(token) ?: return Verdict.Rejected(Rejection.CHARACTER)
                    if (key in ProperNames.KEYS) return Verdict.Rejected(Rejection.PROPER_NOUN)
                } else if (!isEnglishFirstPerson(token, language)) {
                    return Verdict.Rejected(Rejection.PROPER_NOUN)
                }
            }
            val key = normalizeOrNull(token) ?: return Verdict.Rejected(Rejection.CHARACTER)
            if (key in BannedWords.of(language)) return Verdict.Rejected(Rejection.BANNED_WORD)
        }
        return Verdict.Accepted
    }

    /** Verdict complet, avec l'appartenance des mots à la liste de la langue. */
    fun check(text: String, language: Language, wordKeys: Set<String>): Verdict {
        val structural = structuralVerdict(text, language)
        if (structural is Verdict.Rejected) return structural
        val cleanText = clean(text)
        for (token in Tokenizer(language).tokens(cleanText)) {
            if (isEnglishFirstPerson(token, language)) continue
            val key = normalizeOrNull(token) ?: return Verdict.Rejected(Rejection.UNKNOWN_WORD)
            if (key !in wordKeys) return Verdict.Rejected(Rejection.UNKNOWN_WORD)
        }
        return Verdict.Accepted
    }

    /** Caractères admis : lettres (accents compris), espace, apostrophe, trait d'union, `,` `.` `!` `?`. */
    private fun isAllowed(ch: Char): Boolean =
        ch.isLetter() || ch == ' ' || ch == '\'' || ch == '-' || ch == ',' || ch == '.' || ch == '!' || ch == '?'

    /** « I », « I'm », « I'd », « I'll », « I've » : majuscule admise hors début de phrase en anglais. */
    private fun isEnglishFirstPerson(token: String, language: Language): Boolean {
        if (language != Language.EN) return false
        if (token == "I") return true
        return token.length >= 2 && token[0] == 'I' && token[1] == '\'' && token.substring(2).none { it.isUpperCase() }
    }

    /** Clé normalisée du mot, ou `null` si `TextNormalizer` la refuse (mot non exploitable). */
    private fun normalizeOrNull(token: String): String? = try {
        TextNormalizer.normalize(token)
    } catch (e: IllegalArgumentException) {
        null
    }
}

/**
 * Noms propres fréquents de Tatoeba (personnages « Tom » et « Mary », villes, pays) : en tête de
 * phrase leur majuscule est légitime, donc la règle des capitales ne les écarte pas ; leur clé en
 * minuscules suffit à les reconnaître. La relecture manuelle complète cette liste.
 */
object ProperNames {
    val KEYS: Set<String> = setOf(
        "tom", "mary", "kenji", "alice", "bob", "john", "jane", "ann", "anna", "anne", "maria", "ken",
        "lucy", "nancy", "sarah", "emily", "david", "peter", "james", "henry", "harry",
        "boston", "tokyo", "kyoto", "osaka", "paris", "london", "berlin", "madrid", "rome",
        "amsterdam", "brussels", "japan", "france", "america", "germany", "china", "russia", "india",
    )
}

/**
 * Mots interdits par langue (clés sans accent) : sexe, violence, insultes, mort, religion,
 * politique. La liste est volontairement large ; la relecture manuelle des phrases retenues
 * complète ce premier filtre.
 */
object BannedWords {

    private val COMMON = setOf(
        // Sexe
        "sex", "sexe", "sexy", "sexual", "porn", "porno", "pornography", "nude", "naked",
        // Violence
        "kill", "kills", "killed", "killing", "murder", "murdered", "blood", "bloody", "gun", "guns",
        "knife", "knives", "shoot", "shot", "shooting", "war", "fight", "fighting", "bomb", "bombs",
        "bombing", "suicide", "wound", "wounded", "stab", "stabbed", "strangle", "hang", "hanged",
        "hangs", "beat", "beaten", "beating", "rape", "raped", "weapon", "weapons", "punch",
        "violent", "violence", "brutal",
        // Mort
        "death", "dead", "die", "dies", "died", "dying", "corpse", "coffin", "grave", "funeral",
        "bury", "buried", "graveyard", "tomb",
        // Religion
        "god", "gods", "jesus", "christ", "church", "churches", "pray", "prays", "prayed", "prayer",
        "prayers", "holy", "saint", "saints", "bible", "mosque", "islam", "muslim", "muslims",
        "jew", "jews", "jewish", "christian", "christians", "christianity", "catholic",
        "catholics", "buddha", "buddhist", "priest", "monk", "monks", "nun", "nuns", "angel",
        "angels", "devil", "satan", "heaven", "hell", "paradise", "soul", "souls", "sacred",
        // Politique
        "president", "election", "elections", "elect", "elected", "government", "governments",
        "politics", "political", "politician", "politicians", "vote", "votes", "voted", "parliament",
        "minister", "ministers", "democracy", "democratic", "communist", "communism", "nazi",
        "nazis", "fascist", "fascism", "racist", "racism", "nationalist", "nationalism",
        "socialist", "socialism", "capitalist", "capitalism", "anarchist", "terrorist", "terrorism",
        "kingdom", "empire", "dictator", "dictatorship", "regime", "war",
        // Dérivés sensibles (formes fléchies)
        "sexually", "deadly", "fatal", "condom", "abortion", "abortions",
        "battle", "battles", "crash", "crashes", "crashed", "crashing",
        // Personnages historiques et politiques
        "hitler", "stalin", "mussolini", "napoleon", "trump", "biden", "macron", "putin", "merkel",
        "sarkozy", "chirac", "hollande", "mitterrand", "melenchon", "fillon", "zemmour",
        "obama", "netanyahu", "erdogan",
        // Insultes
        "damn", "shit", "fuck", "fucking", "bitch", "asshole", "bastard", "cunt", "dick", "whore",
        "slut", "jerk", "suck", "sucks",
    )

    private val FRENCH = COMMON + setOf(
        "sexe", "sexa", "sexuellement", "pornographie", "voyeur", "nu", "nue", "nues",
        "tuer", "tue", "tues", "tuent", "mortel", "mortelle", "mortels", "mortelles",
        "tueur", "assassin", "assassiner", "assassine", "assassinee", "sang", "sanglante",
        "sanglant", "arme", "armes", "fusil", "fusils", "couteau", "couteaux", "guerre", "guerres",
        "bombe", "bombes", "suicide", "pendre", "pendu", "viol", "viols", "viole", "violee",
        "mourir", "meurt", "meurtre", "mort", "morte", "morts", "deces", "cadavre", "cercueil",
        "tombe", "tombeau", "funerailles", "enterrer", "enterre", "dieu", "dieux", "eglise",
        "eglises", "prier", "prie", "priere", "prieres", "saint", "sainte", "saints", "bible",
        "mosquee", "islam", "musulman", "musulmans", "juif", "juifs", "juive", "chretien",
        "chretiens", "catholique", "pretre", "ange", "anges", "diable", "satan", "paradis", "enfer",
        "ame", "ames", "sacre", "president", "presidents", "election", "elections", "elu", "elire",
        "gouvernement", "politique", "politiques", "vote", "voter", "ministre", "ministres",
        "democratie", "communisme", "communiste", "nazi", "fascisme", "fasciste", "racisme",
        "raciste", "royaume", "empire", "dictateur", "pute", "putes", "putain", "salope", "connard",
        "connards", "con", "conne", "merde", "bordel", "couilles", "bite", "chatte", "encule",
        "fdp", "hitler", "staline", "mussolini", "napoleon", "macron", "poutine", "pute",
        "bataille", "batailles", "peche", "pecher", "pecha", "battre", "battra", "battrai",
    )

    private val ENGLISH = COMMON + setOf(
        "darn", "screw", "skank", "fag", "faggot", "retard", "retarded", "spic", "chink", "kike",
        "coon", "dyke", "homo", "cripple", "moron", "idiot", "stupid", "douche",
    )

    private val SPANISH = COMMON + setOf(
        "sexo", "sexual", "sexualmente", "mortal", "pornografia", "desnudo", "desnuda", "matar", "mato", "mata", "matador",
        "asesino", "asesina", "asesinar", "sangre", "sangriento", "arma", "armas", "pistola",
        "cuchillo", "guerra", "bomba", "suicidio", "colgar", "colgado", "muerto", "muerta",
        "muerte", "morir", "muere", "asesinato", "cadaver", "ataud", "tumba", "entierro",
        "enterrar", "dios", "dioses", "iglesia", "iglesias", "rezar", "rezo", "santo", "santa",
        "biblia", "mezquita", "musulman", "judio", "judia", "judios", "cristiano", "catolico",
        "cura", "angel", "diablo", "satanas", "cielo", "infierno", "paraiso", "alma", "almas",
        "presidente", "eleccion", "elecciones", "elegir", "gobierno", "politica", "voto", "votar",
        "ministro", "democracia", "comunista", "fascista", "racista", "reino", "imperio",
        "dictador", "puta", "puto", "zorra", "mierda", "joder", "cabron", "coño", "gilipollas",
        "pendejo", "idiota", "estupido", "subnormal", "murio", "murieron", "mueren",
        "fallecio", "fallecer", "fallecida", "fallecido",
    )

    private val DUTCH = COMMON + setOf(
        "seks", "seksueel", "seksschandaal", "porno", "naakt", "naaktmodel", "dodelijk", "condoom",
        "vermoorden", "vermoord",
        "vermoordde", "dood", "dode", "doden", "sterven", "sterft", "stierf", "moord", "moordenaar",
        "bloed", "bloederig", "wapen", "wapens", "pistool", "mes", "oorlog", "bom", "bommen",
        "zelfmoord", "wonden", "gewond", "steken", "stak", "wurgen", "verhangen",
        "hangt", "slaan", "sloeg", "verkrachting", "verkracht", "lijk", "kist", "graf", "begrafenis",
        "begraven", "god", "goden", "jezus", "christus", "kerk", "kerken", "bidden", "bidt", "bad",
        "gebed", "heilige", "bijbel", "moskee", "moslim", "jood", "joodse", "christen",
        "katholiek", "priester", "engel", "duivel", "satan", "hemel", "hel", "paradijs", "ziel",
        "zielen", "heilig", "president", "verkiezing", "verkiezingen", "regering", "politiek",
        "stem", "stemmen", "minister", "democratie", "communist", "fascist", "racist", "koninkrijk",
        "keizerrijk", "dictator", "neuken", "kut", "lul", "klootzak", "verdomme", "gvd", "tyfus",
        "tering", "hoer", "slet", "eikel", "idioot", "stom", "afgebrand", "afbrandde",
        "afbranden", "brandde", "uitgebrand",
    )

    fun of(language: Language): Set<String> = when (language) {
        Language.FR -> FRENCH
        Language.EN -> ENGLISH
        Language.ES -> SPANISH
        Language.NL -> DUTCH
    }
}

/**
 * Phrases exclues après relecture manuelle, par identifiant Tatoeba et par langue : gênantes
 * (sujet sensible passé entre les mailles des listes) ou fautives (erreur, texte tronqué).
 * L'exclusion est dans le code pour garder la sélection déterministe.
 */
object ExcludedSentences {

    private val IDS: Map<Language, Set<Long>> = mapOf(
        // 8671275 : guerre (conflit afghan) ; 799204 et 1215772 : personnage politique ; 3590 : religion ;
        // 3157 : « descendre » quelqu'un (tuer) ; 3175 : suicide ; 3499 : envie de frapper ;
        // 3542 : fuite devant la police ; 3347 : mise à mort ; 786593 : blagues « salaces » ;
        // 3216 : balles (armes à feu) ; 5469536 : voyeurisme ; 3695 : maladie sexuellement transmissible ;
        // 3164 et 1301106 : stéréotype de genre, veuves (mort) ; 460785 : étouffement ;
        // 795892 : villes « meurtries » ; 3586 : accident de voiture ; 2009325 : sigle propre à la France ;
        // 8753147 : nationalité (Abkhazes) ; 3701 : bataille ; 3839 : « il ne me battra pas » (violence) ;
        // 3967 : cliché sur le corps des femmes ; 4208 : « péché » (religion).
        Language.FR to setOf(
            8671275L, 799204L, 1215772L, 3590L, 3157L, 3175L, 3499L, 3542L, 3347L, 786593L, 3216L, 5469536L, 3695L,
            3164L, 1301106L, 460785L, 795892L, 3586L, 2009325L, 8753147L, 3701L, 3839L, 3967L, 4208L,
        ),
        // 32871 : attaque militaire ; 1400 : balles ; 1613 : préservatif ; 6439972 : menotté ;
        // 1348 : stéréotype de genre ; 1366344 : vocabulaire archaïque (« marquis », « pageboys ») ;
        // 1766 : accident de voiture ; 1837 : avortement ; 2228 : cliché de genre.
        Language.EN to setOf(32871L, 1400L, 1613L, 6439972L, 1348L, 1366344L, 1766L, 1837L, 2228L),
        // 10331703 : baptême ; 2547 : coup de feu ; 2565 : suicide ; 2606 : balles ;
        // 2888 : fuite devant la police ; 2945 : maladie sexuellement transmissible ;
        // 2985 : cliché sur le corps des femmes ; 2554 : stéréotype de genre ; 2730 : mort ;
        // 3297100 : cliché sur les femmes ; 2749 : cliché régional ; 13812116 : insulte (« subnormal ») ;
        // 3043 : cliché de genre ; 329785 : morts dans une explosion ; 329894 : décès de la mère ;
        // 329726 : accident de voiture.
        Language.ES to setOf(
            10331703L, 2547L, 2565L, 2606L, 2888L, 2945L, 2985L,
            2554L, 2730L, 3297100L, 2749L, 13812116L, 3043L, 329785L, 329894L, 329726L,
        ),
        // 10622560 et 10622561 : complot meurtrier ; 348583 : attaque ; 377328 et 377329 : bombardement ;
        // 377274 : décès (cancer) ; 377475 : décès ; 8500547 : chaîne de télévision (CBS) ;
        // 377454 : « partijleider » (politique) ; 377428 : jugement de valeur sur une personne ;
        // 378005 : école incendiée.
        Language.NL to setOf(
            10622560L, 10622561L, 348583L, 377328L, 377329L, 377274L, 377475L,
            8500547L, 377454L, 377428L, 378005L,
        ),
    )

    fun ids(language: Language): Set<Long> = IDS[language].orEmpty()

    fun isExcluded(language: Language, id: Long): Boolean = id in ids(language)
}
