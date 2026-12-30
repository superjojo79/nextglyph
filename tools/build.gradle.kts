import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.pitest)
}

// Outils exécutés sur la JVM de développement ; même bytecode que le moteur par cohérence.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    implementation(libs.gson)
    // Décompression bzip2 (exports Tatoeba) et tar (SCOWL) ; le JDK ne lit pas bzip2.
    implementation(libs.commons.compress)
    implementation(project(":engine"))

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testImplementation(testFixtures(project(":engine")))
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Les tests marqués « lexicons » lisent les lexiques construits : ils ne tournent qu'après buildLexicons.
tasks.test {
    useJUnitPlatform { excludeTags("lexicons") }
}

val lexiconTest = tasks.register<Test>("lexiconTest") {
    group = "verification"
    description = "Tests du vrai moteur sur les lexiques construits."
    dependsOn("buildLexicons")
    inputs.dir(layout.buildDirectory.dir("lexicons"))
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("lexicons") }
}

tasks.check {
    dependsOn(lexiconTest)
}

// Télécharge les données linguistiques listées dans data/sources.json vers build/data/,
// en vérifiant leur SHA-256. Toute la logique est dans nextglyph.tools.data (testée).
tasks.register<JavaExec>("fetchData") {
    group = "data"
    description = "Télécharge et vérifie les données linguistiques (data/sources.json) dans build/data/."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.data.FetchDataMainKt")
    args(
        layout.projectDirectory.file("data/sources.json").asFile.path,
        layout.buildDirectory.dir("data").get().asFile.path,
    )
    // Toujours exécutée : elle est elle-même idempotente (ne retélécharge pas un fichier valide).
    outputs.upToDateWhen { false }
}

// Listes de mots (fréquences) et corpus d'évaluation, construits à partir de build/data/ :
// build/wordlists/<lang>.tsv, build/wordlists/<lang>-stats.txt, build/corpus/*.txt.
// Toute la logique est dans nextglyph.tools.wordlists (testée).
tasks.register<JavaExec>("buildWordLists") {
    group = "data"
    description = "Construit les listes de mots et les corpus d'évaluation (build/wordlists, build/corpus)."
    dependsOn("fetchData")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.wordlists.BuildWordListsMainKt")
    // Le corpus anglais (environ 2 millions de phrases) est tenu en mémoire.
    maxHeapSize = "3g"
    args(
        layout.projectDirectory.file("data/sources.json").asFile.path,
        layout.buildDirectory.dir("data").get().asFile.path,
        layout.buildDirectory.get().asFile.path,
    )
    outputs.upToDateWhen { false }
}

// Phrases d'entraînement (issue #107) : 200 phrases par langue (fr, en, es, nl) choisies dans le
// corpus Tatoeba pour couvrir les lettres rares et les paires voisines des grilles AZERTY, QWERTY
// et alphabétique du mode extrême (géométrie du moteur). Écrit les fichiers versionnés
// ime/src/main/assets/training/<langue>.tsv et imprime le rapport de couverture ; déterministe.
tasks.register<JavaExec>("buildTrainingPhrases") {
    group = "data"
    description = "Sélectionne 200 phrases d'entraînement par langue (ime/src/main/assets/training)."
    dependsOn("buildWordLists")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.training.BuildTrainingPhrasesMainKt")
    // Quatre corpus Tatoeba (dont l'anglais, environ 2 millions de phrases) passent en mémoire.
    maxHeapSize = "3g"
    args(
        layout.projectDirectory.file("data/sources.json").asFile.path,
        layout.buildDirectory.dir("data").get().asFile.path,
        layout.buildDirectory.dir("wordlists").get().asFile.path,
        layout.projectDirectory.dir("../ime/src/main/assets/training").asFile.path,
    )
    outputs.upToDateWhen { false }
}

pitest {
    pitestVersion.set(libs.versions.pitest.core)
    junit5PluginVersion.set(libs.versions.pitest.junit5)
    targetClasses.set(listOf("nextglyph.tools.*"))
    // Point d'entrée sans logique (délègue à FetchDataCli) et contrôle de convention.
    excludedClasses.set(
        listOf(
            "nextglyph.tools.data.FetchDataMainKt",
            "nextglyph.tools.wordlists.BuildWordListsMainKt",
            "nextglyph.tools.training.BuildTrainingPhrasesMainKt",
        ),
    )
    // BritishRealDataTest lit les lexiques construits, absents du job de mutation.
    excludedTestClasses.set(listOf("nextglyph.tools.TestConventionTest", "nextglyph.tools.wordlists.BritishRealDataTest*"))
    mutators.set(listOf("STRONGER"))
    // Évite les mutants inutiles sur les vérifications de nullité générées par Kotlin.
    avoidCallsTo.set(listOf("kotlin.jvm.internal"))
    mutationThreshold.set(85)
    coverageThreshold.set(90)
    outputFormats.set(listOf("HTML", "XML"))
    timestampedReports.set(false)
    threads.set(Runtime.getRuntime().availableProcessors())
}

// ---------------------------------------------------------------------------
// Lexiques binaires et export du prototype (package nextglyph.tools.lexicons).
// Bloc indépendant : n'altère pas les tâches ci-dessus.
// ---------------------------------------------------------------------------

// build/lexicons/<lang>.nglx (LexiconBuilder, politique SKIP) et build/lexicons/report.md
// (nombre de clés et de formes, taille, chargement, latence de `distribution`, budgets §11.3), puis
// build/lexicons/<lang>.ngrm et build/lexicons/ngram-report.md (modèles de mot suivant, issue #51 :
// phrases d'entraînement Tatoeba, taux de réussite sur le corpus de test, budget de 5 Mio par langue).
tasks.register<JavaExec>("buildLexicons") {
    group = "data"
    description = "Construit les lexiques binaires FR/EN (build/lexicons/*.nglx), les modèles de mot suivant (*.ngrm) et leurs rapports."
    dependsOn("buildWordLists")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.lexicons.BuildLexiconsMainKt")
    // Les occurrences de bigrammes et de trigrammes du corpus anglais (14 millions de mots) sont tenues en mémoire.
    maxHeapSize = "3g"
    args(
        layout.buildDirectory.dir("wordlists").get().asFile.path,
        layout.buildDirectory.dir("corpus").get().asFile.path,
        layout.buildDirectory.dir("lexicons").get().asFile.path,
    )
    // Entrées et sorties déclarées (au lieu de « toujours exécutée ») : le module ime consomme
    // build/lexicons/*.nglx comme assets, la tâche ne doit pas être refaite sans changement des listes.
    inputs.dir(layout.buildDirectory.dir("wordlists"))
    inputs.files(layout.buildDirectory.dir("corpus").map { it.asFileTree.matching { include("*-test.txt", "*-train.txt") } })
    outputs.dir(layout.buildDirectory.dir("lexicons"))
}

// build/language-lexicons/<lang>.nglx et <lang>.ngrm pour les langues de paquet (es, nl) dont la liste existe :
// jamais dans l'APK (la configuration « lexiconElements » ne les expose pas), seulement dans les paquets de langue.
tasks.register<JavaExec>("buildLanguageLexicons") {
    group = "data"
    description = "Construit les lexiques et modèles de mot suivant des langues de paquet (build/language-lexicons)."
    dependsOn("buildWordLists")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.lexicons.BuildLanguageLexiconsMainKt")
    maxHeapSize = "3g"
    args(
        layout.buildDirectory.dir("wordlists").get().asFile.path,
        layout.buildDirectory.dir("corpus").get().asFile.path,
        layout.buildDirectory.dir("language-lexicons").get().asFile.path,
    )
    inputs.dir(layout.buildDirectory.dir("wordlists"))
    inputs.files(layout.buildDirectory.dir("corpus").map { it.asFileTree.matching { include("*-test.txt", "*-train.txt") } })
    outputs.dir(layout.buildDirectory.dir("language-lexicons"))
}

// Lexiques binaires exposés aux autres modules (ime : assets de l'APK) sans copie manuelle :
// configuration sortante portant un attribut d'usage propre, construite par buildLexicons.
// Modèle neuronal publié en release (data/sources.json, SHA-256 vérifié par fetchData) : embarqué dans l'APK avec les lexiques.
tasks.register<Sync>("copyNeuralModel") {
    group = "data"
    description = "Copie le modèle neuronal téléchargé vers build/neural."
    dependsOn("fetchData")
    from(layout.buildDirectory.file("data/fr.nglm"))
    from(layout.buildDirectory.file("data/en.nglm"))
    into(layout.buildDirectory.dir("neural"))
}

// Modèles neuronaux livrés en paquets à la demande (espagnol) : à part, pour ne pas entrer dans l'APK.
tasks.register<Sync>("copyNeuralPackModels") {
    group = "data"
    description = "Copie les modèles neuronaux des paquets à la demande vers build/neural-packs."
    dependsOn("fetchData")
    from(layout.buildDirectory.file("data/es.nglm"))
    into(layout.buildDirectory.dir("neural-packs"))
}

configurations.consumable("lexiconElements") {
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named<Usage>("nextglyph-lexicons"))
    }
    outgoing.artifact(layout.buildDirectory.dir("lexicons")) {
        builtBy("buildLexicons")
    }
    outgoing.artifact(layout.buildDirectory.dir("neural")) {
        builtBy("copyNeuralModel")
    }
}

// prototype/data/fr.json et en.json (non versionnés), limités aux N formes les plus fréquentes.
// N : -PprototypeWords=<N> (défaut 100000).
tasks.register<JavaExec>("exportPrototypeData") {
    group = "data"
    description = "Exporte les N formes les plus fréquentes vers prototype/data/<lang>.json (-PprototypeWords=N)."
    dependsOn("buildWordLists")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.lexicons.ExportPrototypeDataMainKt")
    args(
        layout.buildDirectory.dir("wordlists").get().asFile.path,
        rootProject.layout.projectDirectory.dir("prototype/data").asFile.path,
        providers.gradleProperty("prototypeWords").orElse("100000").get(),
    )
    outputs.upToDateWhen { false }
}

// Points d'entrée sans logique, comme ceux des blocs précédents.
pitest {
    excludedClasses.addAll(
        "nextglyph.tools.lexicons.BuildLexiconsMainKt",
        "nextglyph.tools.lexicons.BuildLanguageLexiconsMainKt",
        "nextglyph.tools.lexicons.ExportPrototypeDataMainKt",
    )
}

// ---------------------------------------------------------------------------
// Analyse de corpus du §15.1 (package nextglyph.tools.analysis, testée).
// Bloc indépendant : n'altère pas les tâches ci-dessus.
// ---------------------------------------------------------------------------

// Lit build/wordlists/<lang>.tsv et les corpus de TEST de build/corpus/ (jamais l'entraînement),
// construit les lexiques en mémoire et écrit build/analysis/M0-corpus-results.md.
// Échantillon déterministe facultatif : -PanalysisSample=<1..100> (pour cent des phrases monolingues).
tasks.register<JavaExec>("analyzeCorpus") {
    group = "data"
    description = "Analyse de corpus du §15.1 (adaptation, validation par espace, bilinguisme)."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.AnalyzeCorpusMainKt")
    maxHeapSize = "4g"
    val sample = providers.gradleProperty("analysisSample")
    args(
        listOfNotNull(
            layout.buildDirectory.dir("wordlists").get().asFile.path,
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.file("analysis/M0-corpus-results.md").get().asFile.path,
            sample.orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

// Point d'entrée sans logique (délègue à AnalyzeCorpusCli), exclu de PIT comme les autres.
pitest {
    excludedClasses.add("nextglyph.tools.analysis.AnalyzeCorpusMainKt")
}

// Analyse M2 : validation par espace, séparateurs, accents et corpus mixte rejoués avec le moteur
// (nextglyph.engine.predict) ; écrit build/analysis/M2-engine-results.md. Échantillon déterministe
// (défaut 5 %) : -PanalysisSample=<1..100>. Même point d'entrée que analyzeCorpus (option --engine).
tasks.register<JavaExec>("analyzeEngine") {
    group = "data"
    description = "Analyse M2 : validation par espace et bilinguisme avec le moteur de prédiction."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.AnalyzeCorpusMainKt")
    maxHeapSize = "4g"
    val sample = providers.gradleProperty("analysisSample")
    // -PanalysisCombined : liste française unique fr.tsv au lieu des fichiers séparés par licence.
    val combined = providers.gradleProperty("analysisCombined").isPresent
    args(
        listOfNotNull(
            if (combined) "--engine-combined" else "--engine",
            layout.buildDirectory.dir("wordlists").get().asFile.path,
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.file(if (combined) "analysis/M2-engine-combined-results.md" else "analysis/M2-engine-results.md").get().asFile.path,
            sample.orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

// Analyse M52 : corrections des erreurs d'espace (issue #52) rejouées avec le moteur sur le corpus de test, avec les
// modèles de bigrammes de buildLexicons ; écrit build/analysis/M52-spaces-results.md.
// Phrases par langue (défaut 20 000) : -PspaceSentences=<N>.
tasks.register<JavaExec>("analyzeSpaces") {
    group = "data"
    description = "Analyse M52 : fausses corrections et taux de correction des erreurs d'espace."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.AnalyzeSpacesMainKt")
    maxHeapSize = "4g"
    args(
        listOfNotNull(
            layout.buildDirectory.dir("wordlists").get().asFile.path,
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.dir("lexicons").get().asFile.path,
            layout.buildDirectory.file("analysis/M52-spaces-results.md").get().asFile.path,
            providers.gradleProperty("spaceSentences").orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

// Analyse NC1 : canal bruité (a priori du contexte × proximité des frappes) à distance 1, 2 et 3, avec les coupures ;
// écrit build/analysis/NC1-noisy-results.md. Phrases par langue et par σ (défaut 3 000) : -PnoisySentences=<N>.
tasks.register<JavaExec>("analyzeNoisy") {
    group = "data"
    description = "Analyse NC1 : correction des fautes de proximité par le contexte et la position des frappes."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.noisy.AnalyzeNoisyMainKt")
    maxHeapSize = "4g"
    args(
        listOfNotNull(
            layout.buildDirectory.dir("wordlists").get().asFile.path,
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.dir("lexicons").get().asFile.path,
            layout.buildDirectory.file("analysis/NC1-noisy-results.md").get().asFile.path,
            providers.gradleProperty("noisySentences").orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

// Analyse NC2 : fautes de structure, modèle spatial propre au mode extrême, entraînement guidé ;
// écrit build/analysis/NC2-results.md. Phrases par langue et par σ (défaut 3 000) : -Pnc2Sentences=<N>.
tasks.register<JavaExec>("analyzeNc2") {
    group = "data"
    description = "Analyse NC2 : fautes de structure, modèle spatial du mode extrême, entraînement guidé."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.nc2.AnalyzeNc2MainKt")
    maxHeapSize = "4g"
    args(
        listOfNotNull(
            layout.buildDirectory.dir("wordlists").get().asFile.path,
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.dir("lexicons").get().asFile.path,
            layout.buildDirectory.file("analysis/NC2-results.md").get().asFile.path,
            providers.gradleProperty("nc2Sentences").orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

pitest {
    excludedClasses.add("nextglyph.tools.analysis.noisy.AnalyzeNoisyMainKt")
    excludedClasses.add("nextglyph.tools.analysis.nc2.AnalyzeNc2MainKt")
}

// Coût par frappe du prédicteur, sans et avec la correction automatique sûre (issue #104) ;
// écrit build/analysis/cost-results.md. Mots mesurés par langue (défaut 500) : -PcostWords=<N>.
tasks.register<JavaExec>("analyzeCost") {
    group = "data"
    description = "Coût par frappe du prédicteur, sans et avec le décodeur à canal bruité."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.cost.AnalyzeCostMainKt")
    args(
        listOfNotNull(
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.dir("lexicons").get().asFile.path,
            layout.buildDirectory.file("analysis/cost-results.md").get().asFile.path,
            providers.gradleProperty("costWords").orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

pitest {
    excludedClasses.add("nextglyph.tools.analysis.cost.AnalyzeCostMainKt")
}

// Correction sûre en mode extrême, avant et après (issue #104, NC4) ; écrit build/analysis/NC4-mode-extreme.md.
// Phrases par langue : -Pnc4Sentences=<N> (défaut 250), phrases à mot hors lexique en plus : -Pnc4Unknown=<N> (150),
// graine du tirage des phrases et des frappes : -Pnc4Seed=<N> (104). Règles écartées : -Pnc4SoloThreshold=<0..1>,
// seuil à partir duquel le décodeur corrige seul (par défaut « accord » : le moteur doit proposer le même mot).
tasks.register<JavaExec>("analyzeExtremeCorrection") {
    group = "data"
    description = "Correction sûre en mode extrême : fautes corrigées, corrections fausses, mots abîmés, avant et après."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.nc4.AnalyzeNc4MainKt")
    maxHeapSize = "2g"
    val sentences = providers.gradleProperty("nc4Sentences")
    val unknown = providers.gradleProperty("nc4Unknown")
    val seed = providers.gradleProperty("nc4Seed")
    val threshold = providers.gradleProperty("nc4SoloThreshold")
    args(
        listOfNotNull(
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.dir("lexicons").get().asFile.path,
            layout.buildDirectory.file("analysis/NC4-mode-extreme.md").get().asFile.path,
            sentences.orNull ?: (unknown.orNull ?: seed.orNull ?: threshold.orNull)?.let { "250" },
            unknown.orNull ?: (seed.orNull ?: threshold.orNull)?.let { "150" },
            seed.orNull ?: threshold.orNull?.let { "104" },
            threshold.orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

pitest {
    excludedClasses.add("nextglyph.tools.analysis.nc4.AnalyzeNc4MainKt")
}

// Analyse M55 : contexte de la correction (issue #55), formes confondues décidées par le mot précédent ; écrit
// build/analysis/M55-context-results.md. Phrases par langue (défaut 20 000) : -PcontextSentences=<N>.
tasks.register<JavaExec>("analyzeContext") {
    group = "data"
    description = "Analyse M55 : fausses corrections et taux de correction des confusions a/à, ou/où, ces/ses..."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.AnalyzeContextMainKt")
    maxHeapSize = "4g"
    args(
        listOfNotNull(
            layout.buildDirectory.dir("wordlists").get().asFile.path,
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.dir("lexicons").get().asFile.path,
            layout.buildDirectory.file("analysis/M55-context-results.md").get().asFile.path,
            providers.gradleProperty("contextSentences").orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

pitest {
    excludedClasses.add("nextglyph.tools.analysis.AnalyzeSpacesMainKt")
    excludedClasses.add("nextglyph.tools.analysis.AnalyzeContextMainKt")
}

// ---------------------------------------------------------------------------
// Émojis (issue #26, package nextglyph.tools.emoji, testé).
// ---------------------------------------------------------------------------

// Régénère ime/src/main/assets/emoji.txt à partir de data-by-group.json du paquet npm
// unicode-emoji-json (source, version et SHA-256 : docs/DATA.md) : -PemojiJson=<chemin>.
tasks.register<JavaExec>("buildEmoji") {
    group = "data"
    description = "Régénère l'asset des émojis (-PemojiJson=<data-by-group.json>)."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.emoji.BuildEmojiMainKt")
    val json = providers.gradleProperty("emojiJson")
    args(
        listOfNotNull(
            json.orNull,
            rootProject.layout.projectDirectory.file("ime/src/main/assets/emoji.txt").asFile.path,
        ),
    )
    outputs.upToDateWhen { false }
}

pitest {
    excludedClasses.add("nextglyph.tools.emoji.BuildEmojiMainKt")
}

// ---------------------------------------------------------------------------
// Paquet de dictionnaires signé (package nextglyph.tools.pack, testé ; docs/PUBLISHING.md).
// ---------------------------------------------------------------------------

// build/dictionary-pack/nextglyph-dictionnaires.ngpk, manifest.txt et manifest.sig, à partir de build/lexicons
// (buildLexicons) et du NOTICE du dépôt. La clé privée (PEM PKCS#8) vient de NEXTGLYPH_PACK_KEY ; sans elle la
// tâche échoue. Version (yyyyMMddHHmm UTC) : -PpackVersion=<version>, par défaut l'heure courante.
tasks.register<JavaExec>("buildDictionaryPack") {
    group = "data"
    description = "Construit le paquet de dictionnaires signé (build/dictionary-pack ; clé dans NEXTGLYPH_PACK_KEY)."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.pack.BuildDictionaryPackMainKt")
    val version = providers.gradleProperty("packVersion")
    args(
        listOfNotNull(
            "--lexicons", layout.buildDirectory.dir("lexicons").get().asFile.path,
            "--notice", rootProject.layout.projectDirectory.file("NOTICE").asFile.path,
            "--out", layout.buildDirectory.dir("dictionary-pack").get().asFile.path,
            version.orNull?.let { "--version" },
            version.orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

// build/dictionary-pack/nextglyph-<lang>.ngpk, <lang>-manifest.txt et <lang>-manifest.sig : paquets de langue signés
// (es, nl), à partir de build/language-lexicons. Même clé et même NOTICE que le paquet de base.
for (language in listOf("es", "nl")) {
    tasks.register<JavaExec>("buildLanguagePack${language.replaceFirstChar { it.uppercase() }}") {
        group = "data"
        description = "Construit le paquet de langue signé « $language » (build/dictionary-pack ; clé dans NEXTGLYPH_PACK_KEY)."
        dependsOn("buildLanguageLexicons")
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("nextglyph.tools.pack.BuildDictionaryPackMainKt")
        val version = providers.gradleProperty("packVersion")
        args(
            listOfNotNull(
                "--lexicons", layout.buildDirectory.dir("language-lexicons").get().asFile.path,
                "--notice", rootProject.layout.projectDirectory.file("NOTICE").asFile.path,
                "--out", layout.buildDirectory.dir("dictionary-pack").get().asFile.path,
                "--language", language,
                version.orNull?.let { "--version" },
                version.orNull,
            ),
        )
        outputs.upToDateWhen { false }
    }
}

// build/dictionary-pack/nextglyph-es-lm.ngpk : paquet signé du modèle neuronal espagnol, même clé et même NOTICE.
tasks.register<JavaExec>("buildNeuralPackEs") {
    group = "data"
    description = "Construit le paquet signé du modèle neuronal espagnol (build/dictionary-pack)."
    dependsOn("copyNeuralPackModels")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.pack.BuildDictionaryPackMainKt")
    val version = providers.gradleProperty("packVersion")
    args(
        listOfNotNull(
            "--lexicons", layout.buildDirectory.dir("neural-packs").get().asFile.path,
            "--notice", rootProject.layout.projectDirectory.file("NOTICE").asFile.path,
            "--out", layout.buildDirectory.dir("dictionary-pack").get().asFile.path,
            "--language", "es-lm",
            version.orNull?.let { "--version" },
            version.orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

// Point d'entrée sans logique (délègue à BuildDictionaryPackCli), exclu de PIT comme les autres.
pitest {
    excludedClasses.add("nextglyph.tools.pack.BuildDictionaryPackMainKt")
}

// ---------------------------------------------------------------------------
// Simulation X1 du mode extrême (cadrage mode-extreme §11.2, package nextglyph.tools.analysis.extreme, testée).
// ---------------------------------------------------------------------------

// Rejoue le corpus de TEST (build/corpus) avec les listes de mots de buildWordLists (lues comme l'application) et le
// Predictor réel : lettres actives, mots bloqués ou hors dictionnaire, zones de frappe, modèle de vitesse, taps
// bruités, frappes réellement tapées, verdict du go/no-go 1 ; écrit build/analysis/X1-mode-extreme.md.
// Échantillon déterministe (défaut 5 %) : -PanalysisSample=<1..100>, comme analyzeEngine.
tasks.register<JavaExec>("analyzeExtreme") {
    group = "data"
    description = "Simulation X1 du mode extrême : grille alphabétique, zones de frappe, vitesse, go/no-go 1."
    dependsOn("buildWordLists")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.extreme.AnalyzeExtremeMainKt")
    maxHeapSize = "4g"
    val sample = providers.gradleProperty("analysisSample")
    args(
        listOfNotNull(
            layout.buildDirectory.dir("wordlists").get().asFile.path,
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.file("analysis/X1-mode-extreme.md").get().asFile.path,
            sample.orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

// Point d'entrée sans logique (délègue à AnalyzeExtremeCli), exclu de PIT comme les autres.
pitest {
    excludedClasses.add("nextglyph.tools.analysis.extreme.AnalyzeExtremeMainKt")
}

// ---------------------------------------------------------------------------
// Évaluation d'un modèle de langage neuronal (package nextglyph.tools.lm), hors ligne.
// ---------------------------------------------------------------------------

// Le modèle est entraîné au préalable par tools/lm (voir tools/lm/README.md).
tasks.register<JavaExec>("analyzeLm") {
    group = "data"
    description = "Compare le moteur actuel à son reclassement par n-gramme et par modèle neuronal."
    // -PlmLang=en|es : autre langue que le français (données et modèle dans lm/data/<langue>/).
    val lang = providers.gradleProperty("lmLang").getOrElse("fr")
    val data = if (lang == "fr") "lm/data" else "lm/data/$lang"
    // Les n-grammes des langues en paquet (es) sont construits à part.
    val optional = lang == "es"
    dependsOn(if (optional) "buildLanguageLexicons" else "buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.lm.AnalyzeLmMainKt")
    maxHeapSize = "14g"
    args(
        layout.buildDirectory.dir("wordlists").get().asFile.path,
        layout.buildDirectory.dir("corpus").get().asFile.path,
        layout.buildDirectory.dir(if (optional) "language-lexicons" else "lexicons").get().asFile.path,
        layout.projectDirectory.dir(data).asFile.path,
        layout.buildDirectory.file(if (lang == "fr") "analysis/LM1-results.md" else "analysis/LM1-results-$lang.md").get().asFile.path,
        lang,
    )
    outputs.upToDateWhen { false }
}

pitest {
    excludedClasses.add("nextglyph.tools.lm.AnalyzeLmMainKt")
    excludedClasses.add("nextglyph.tools.lm.LmBenchmarkKt")
    // Outils de mesure hors ligne (rapport LM1) : ils ne ship pas ; le calcul du modèle (NeuralLm) reste muté.
    excludedClasses.addAll(
        "nextglyph.tools.lm.RerankAnalysis*",
        "nextglyph.tools.lm.Ranker*",
        "nextglyph.tools.lm.LmBenchmark*",
        "nextglyph.tools.lm.AnalyzeLmMainKt*",
        "nextglyph.tools.lm.SpaceNoise*",
        "nextglyph.tools.lm.SpaceMeasure*",
        "nextglyph.tools.lm.Tally*",
        "nextglyph.tools.lm.Spy*",
    )
}

tasks.register<JavaExec>("analyzeLmSpaces") {
    group = "data"
    description = "Mesure la validation par espace avec des frappes imprécises, avec et sans modèle neuronal."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.lm.SpaceNoiseKt")
    maxHeapSize = "14g"
    args(
        layout.buildDirectory.dir("wordlists").get().asFile.path,
        layout.buildDirectory.dir("corpus").get().asFile.path,
        layout.buildDirectory.dir("lexicons").get().asFile.path,
        layout.projectDirectory.dir("lm/data").asFile.path,
        layout.buildDirectory.file("analysis/LM2-results.md").get().asFile.path,
    )
    outputs.upToDateWhen { false }
}

// Trace de saisie (candidats du moteur) pour le micro-benchmark : tools/lm/data/bench/trace.txt.
tasks.register<JavaExec>("exportLmTrace") {
    group = "data"
    description = "Écrit la trace de saisie rejouée par le micro-benchmark du modèle neuronal (PC ou Android)."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.lm.AnalyzeLmMainKt")
    maxHeapSize = "4g"
    args(
        layout.buildDirectory.dir("wordlists").get().asFile.path,
        layout.buildDirectory.dir("corpus").get().asFile.path,
        layout.buildDirectory.dir("lexicons").get().asFile.path,
        layout.projectDirectory.dir("lm/data").asFile.path,
        layout.buildDirectory.file("analysis/unused.md").get().asFile.path,
        "fr",
        layout.projectDirectory.file("lm/data/bench/trace.txt").asFile.path,
    )
    outputs.upToDateWhen { false }
}

// Classes du micro-benchmark seules, avec la bibliothèque Kotlin : à convertir en dex pour Android (tools/lm/bench-android.ps1).
tasks.register<Jar>("lmBenchmarkJar") {
    group = "data"
    description = "Jar du micro-benchmark du modèle neuronal, sans dépendance au moteur."
    dependsOn("classes")
    archiveFileName.set("lm-benchmark-classes.jar")
    destinationDirectory.set(layout.buildDirectory.dir("lm-benchmark"))
    from(sourceSets.main.get().output) {
        include("nextglyph/tools/lm/LmBenchmark*")
        include("nextglyph/tools/wordlists/Tokenizer*", "nextglyph/tools/wordlists/Language*")
    }
    // Le modèle vit dans le moteur : on n'en prend que le paquet nextglyph.engine.lm.
    dependsOn(":engine:jar")
    from({ zipTree(project(":engine").tasks.named<Jar>("jar").get().archiveFile) }) {
        include("nextglyph/engine/lm/**")
    }
    from({ configurations.runtimeClasspath.get().filter { it.name.startsWith("kotlin-stdlib") }.map { zipTree(it) } }) {
        exclude("META-INF/**", "module-info.class")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

// ---------------------------------------------------------------------------
// Mesure G1 du glissement (issue #31, package nextglyph.tools.analysis.glide, testée).
// ---------------------------------------------------------------------------

// Décode des tracés réels du jeu FUTO, à télécharger à la main (jamais par la construction, jamais dans git : voir
// docs/analysis/G1-glissement.md) : -PglideData=<dossier>, lexiques et bigrammes -PglideLexicons=<dossier> (par défaut
// ceux de buildLexicons). Écrit build/analysis/G1-glissement-results.md. -PglideGrid : grille sur le jeu de développement.
// -PglideModel=<glide.nggm> : avec l'encodeur appris de tools/glide (docs/analysis/G1b-glissement-appris.md).
tasks.register<JavaExec>("analyzeGlide") {
    group = "data"
    description = "Mesure G1 : décodeur de glissement sur des tracés réels (-PglideData=<dossier>)."
    val data = providers.gradleProperty("glideData")
    val lexicons = providers.gradleProperty("glideLexicons")
    if (!lexicons.isPresent) dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.glide.AnalyzeGlideMainKt")
    maxHeapSize = "8g"
    val grid = providers.gradleProperty("glideGrid").isPresent
    val model = providers.gradleProperty("glideModel").orNull
    val name = if (model == null) "G1-glissement" else "G1b-glissement-appris"
    args(
        listOfNotNull(
            data.orNull,
            lexicons.orNull ?: layout.buildDirectory.dir("lexicons").get().asFile.path,
            layout.buildDirectory.file("analysis/$name-${if (grid) "grid" else "results"}.md").get().asFile.path,
            model?.let { "--modele" },
            model,
            if (grid) "--grille" else null,
        ),
    )
    outputs.upToDateWhen { false }
}

pitest {
    excludedClasses.add("nextglyph.tools.analysis.glide.AnalyzeGlideMainKt")
}

// Juge neuronal de la correction automatique (issue #105) : -PjudgeSentences=<N> (défaut 3 000).
tasks.register<JavaExec>("analyzeLmJudge") {
    group = "data"
    description = "Mesure le juge neuronal sur les hypothèses du décodeur à canal bruité."
    dependsOn("buildLexicons", "buildLanguageLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.lm.JudgeAnalysisKt")
    maxHeapSize = "8g"
    args(
        layout.buildDirectory.dir("wordlists").get().asFile.path,
        layout.buildDirectory.dir("corpus").get().asFile.path,
        layout.buildDirectory.dir("lexicons").get().asFile.path,
        layout.buildDirectory.dir("language-lexicons").get().asFile.path,
        layout.buildDirectory.file("analysis/LM4-results.md").get().asFile.path,
        providers.gradleProperty("judgeSentences").getOrElse("3000"),
    )
    outputs.upToDateWhen { false }
}

pitest {
    // Outil de mesure hors ligne (rapport LM4), non livré.
    excludedClasses.addAll("nextglyph.tools.lm.JudgeAnalysis*", "nextglyph.tools.lm.Counts*", "nextglyph.tools.lm.Measures*")
}

// Mesure GB1 (issue #81) : variante britannique contre américaine, -PbritishSentences=<N> par groupe (défaut 1 500).
tasks.register<JavaExec>("analyzeBritish") {
    group = "data"
    description = "Mesure GB1 : effet de la variante britannique de l'anglais."
    dependsOn("buildLexicons")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nextglyph.tools.analysis.AnalyzeBritishMainKt")
    maxHeapSize = "2g"
    args(
        listOfNotNull(
            layout.buildDirectory.dir("wordlists").get().asFile.path,
            layout.buildDirectory.dir("corpus").get().asFile.path,
            layout.buildDirectory.dir("lexicons").get().asFile.path,
            layout.buildDirectory.file("data/scowl-2020.12.07.tar.gz").get().asFile.path,
            layout.buildDirectory.file("analysis/GB1-results.md").get().asFile.path,
            providers.gradleProperty("britishSentences").orNull,
        ),
    )
    outputs.upToDateWhen { false }
}

pitest {
    // Outil de mesure hors ligne (rapport GB1), non livré.
    excludedClasses.addAll("nextglyph.tools.analysis.AnalyzeBritishMainKt*", "nextglyph.tools.analysis.Tally")
}
// ---------------------------------------------------------------------------
// Découpage de PIT en deux lots pour la CI (-PpitShard=analyses|reste), chacun sur sa machine. Sans la propriété,
// PIT mute tout le module et applique ses seuils. Avec elle, les seuils ne sont pas vérifiés par lot : la CI les
// applique à la somme des deux lots (scripts/check-pitest-shards.sh).
// ---------------------------------------------------------------------------
val pitShard: String? = providers.gradleProperty("pitShard").orNull
// -P vaut pour tous les modules : « prediction » est le lot propre à engine, ignoré ici.
if (pitShard != null && pitShard != "prediction") {
    require(pitShard == "analyses" || pitShard == "reste") { "pitShard doit valoir « analyses » ou « reste » : « $pitShard »." }
    val shardPackages = listOf(
        "nextglyph.tools.analysis.extreme.*",
        "nextglyph.tools.analysis.nc2.*",
        "nextglyph.tools.analysis.noisy.*",
    )
    pitest {
        // Sans cela, PIT ne lancerait que les tests des paquets du lot.
        targetTests.set(listOf("nextglyph.tools.*"))
        if (pitShard == "analyses") targetClasses.set(shardPackages) else excludedClasses.addAll(shardPackages)
        mutationThreshold.set(0)
        coverageThreshold.set(0)
    }
}

// Le résumé des mutants (tués, seuils) n'est écrit que dans la sortie de PIT, pas dans ses fichiers : une tâche
// restaurée depuis le cache Gradle n'écrit rien, et le job agrégé de la CI ne retrouve plus ce résumé
// (scripts/check-pitest-shards.sh). PIT doit donc toujours s'exécuter.
tasks.named("pitest") {
    outputs.doNotCacheIf("Le résumé des mutants n'est écrit que dans la sortie de PIT") { true }
}
