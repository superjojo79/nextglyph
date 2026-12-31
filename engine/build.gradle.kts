import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.pitest)
    `java-test-fixtures`
}

// Le moteur est consommé par l'application Android : bytecode Java 17.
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
    // Contrôle de convention de tests partagé avec les autres modules (tools, ...).
    testFixturesImplementation(platform(libs.junit.bom))
    testFixturesImplementation(libs.junit.jupiter)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    // Lecture des sorties de référence du modèle de glissement (tiny.json).
    testImplementation(libs.gson)
    // Fuzzing (Apache-2.0) : en test normal, seules les entrées de départ sont rejouées ; JAZZER_FUZZ=1 lance la recherche.
    testImplementation(libs.jazzer.junit)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Tests de fuzzing en Java (Jazzer) : même cible bytecode que le module, avertissements bloquants.
tasks.compileTestJava {
    options.release.set(17)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

pitest {
    pitestVersion.set(libs.versions.pitest.core)
    junit5PluginVersion.set(libs.versions.pitest.junit5)
    targetClasses.set(listOf("nextglyph.engine.*"))
    // Les tests de fuzzing (Jazzer) ne servent pas à tuer des mutants : ils tournent en CI dans un job dédié.
    excludedTestClasses.set(listOf("nextglyph.engine.TestConventionTest", "nextglyph.engine.fuzz.*"))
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
// Découpage de PIT en deux lots pour la CI (-PpitShard=prediction|reste), chacun sur sa machine, comme dans tools.
// Sans la propriété, PIT mute tout le module et applique ses seuils. Avec elle, les seuils ne sont pas vérifiés par
// lot : la CI les applique à la somme des deux lots (scripts/check-pitest-shards.sh).
// Les lots sont équilibrés par temps d'analyse, pas par nombre de classes (« prediction » a moins de la moitié des
// mutants, mais ils lancent bien plus de tests). Un paquet nouveau tombe dans « reste ».
// ---------------------------------------------------------------------------
val pitShard: String? = providers.gradleProperty("pitShard").orNull
// -P vaut pour tous les modules : « analyses » est le lot propre à tools, ignoré ici.
if (pitShard != null && pitShard != "analyses") {
    require(pitShard == "prediction" || pitShard == "reste") { "pitShard doit valoir « prediction » ou « reste » : « $pitShard »." }
    val shardPackages = listOf(
        "nextglyph.engine.adapt.*",
        "nextglyph.engine.glide.*",
        "nextglyph.engine.predict.*",
        "nextglyph.engine.training.*",
    )
    pitest {
        // Sans cela, PIT ne lancerait que les tests des paquets du lot.
        targetTests.set(listOf("nextglyph.engine.*"))
        if (pitShard == "prediction") targetClasses.set(shardPackages) else excludedClasses.addAll(shardPackages)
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
