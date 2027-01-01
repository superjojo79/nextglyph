# Convention de tests

## La règle

**Chaque classe de test couvre trois catégories de cas, regroupées dans trois classes `@Nested` :**

| Groupe | Contenu |
|---|---|
| `HappyPath` | Les usages nominaux : entrées valides et typiques, résultat attendu. |
| `ErrorCases` | Les entrées invalides ou les états erronés : exception levée, message, absence d'effet de bord. |
| `BoundaryValues` | Les valeurs limites : vide, un seul élément, maximum exact, maximum + 1, Unicode inhabituel, locale exotique, etc. |

Chaque groupe contient au moins un test (`@Test`, `@ParameterizedTest` ou tout autre test JUnit).

```kotlin
class TextNormalizerTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `retire les accents`() { … }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `rejette un mot vide`() { … }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `accepte un mot de exactement MAX_INPUT_LENGTH caractères`() { … }

        @Test
        fun `rejette un mot de MAX_INPUT_LENGTH plus un caractères`() { … }
    }
}
```

Si une unité n'a vraiment aucun cas d'erreur possible (fonction totale), le groupe `ErrorCases` le démontre : il teste par exemple qu'une entrée « bizarre » est acceptée sans exception. Le groupe n'est jamais omis.

## Contrôles automatiques

1. **`TestConventionTest`** (un par module, exécuté par `./gradlew build` ; le contrôle `TestConvention` est partagé via les test fixtures d'`engine`) : échoue si une classe de test `*Test` n'a pas ses trois groupes `@Nested` non vides.
2. **PIT** (`./gradlew pitest`, exécuté en CI) : tests de mutation. Le build échoue si :
   - moins de **85 %** des mutants sont tués ;
   - moins de **90 %** des lignes sont couvertes.

   Le rapport HTML est dans `engine/build/reports/pitest/index.html`, et en CI dans les artefacts `rapport-pitest-engine-prediction`, `rapport-pitest-engine-reste`, `rapport-pitest-tools-analyses` et `rapport-pitest-tools-reste`. En CI, `engine` et `tools` sont chacun découpés en deux lots parallèles (`-PpitShard`) : les seuils s'appliquent à la somme des deux (`scripts/check-pitest-shards.sh`, jobs « Tests de mutation (PIT, engine) » et « (PIT, tools) »). Chaque lot garde tous les tests du module comme candidats. Le lot `prediction` d'`engine` mute `adapt`, `glide`, `predict` et `training` ; `reste` mute tout le reste, paquets nouveaux compris. En local, sans la propriété, PIT traite tout le module d'un coup.

## Tests d'écrans (Activities)

Les activités Android des écrans d'entraînement et de jeux (`ime/src/test/kotlin/nextglyph/ime/settings/*ActivityTest.kt`) sont éprouvées sur la JVM avec [Robolectric](https://robolectric.org/) (Apache-2.0, dépendance de test seulement) : les vues, le cycle de vie et les préférences sont réels, sans émulateur. La logique pure reste dans `nextglyph.engine.training.screen`, testée sans Android.

- Version `4.19-beta-1` : première version publiée avec l'extension JUnit Platform (`org.robolectric:junit-platform`, `@ExtendWith(RobolectricExtension::class)`), nécessaire puisque le projet est en JUnit 6 (`junit-bom` 6.1.3). À remplacer par la 4.19 stable dès sa sortie.
- Les ressources Android sont incluses dans les tests (`unitTests.isIncludeAndroidResources = true` dans `ime/build.gradle.kts`). `ScreenTestSupport` lance les activités (`Robolectric.buildActivity(…).setup()`), remet `AppServices` à zéro entre deux tests et simule le clavier courant (`Settings.Secure.DEFAULT_INPUT_METHOD`), le champ servi (`AppServices.trainingField`), TalkBack, les animations coupées et le paysage (`@Config(qualifiers = "fr-rFR-land")`).
- Robolectric télécharge au premier lancement l'image Android instrumentée (`org.robolectric:android-all-instrumented`, API 37) depuis Maven Central dans `~/.m2/repository` : prévoir l'accès réseau ou un cache pré-rempli.
- Les tests instrumentés (`androidTest`, émulateur) ne tournent pas en CI ; ils restent pour les vérifications de terrain (`docs/FIELD-TESTS.md`).

## Tests de fuzzing

Les décodeurs qui lisent des octets ou des chaînes potentiellement corrompus (lexiques `.nglx`, modèle de mot suivant, fichier d'état appris, primitives de `ByteCodec`, carte de chaleur, compteurs de saisie, résultats d'entraînement, records et meilleurs scores des jeux) sont éprouvés par du **fuzzing** avec [Jazzer](https://github.com/CodeIntelligence/jazzer) (Apache-2.0). Un fuzzer génère des entrées en boucle, guidé par la couverture du code, et signale celles qui violent une propriété : seule l'exception documentée de l'API est permise (`LexiconFormatException`, `NgramFormatException`, `IllegalArgumentException`) ; la lecture tolérante de `LearnedDataFile` et des états texte ne doit jamais lever d'exception ; jamais de `OutOfMemoryError`, de boucle infinie ni d'accès hors bornes non maîtrisé.

- Les tests sont en Java (`engine/src/test/java/nextglyph/engine/fuzz/`, `*FuzzTest`), car Jazzer s'appuie sur `FuzzedDataProvider`. Ils suivent la convention : `HappyPath`, `ErrorCases` (qui porte les `@FuzzTest`) et `BoundaryValues` contiennent aussi des `@Test` ordinaires.
- Les entrées sont soit des octets bruts, soit un fichier valide altéré (`FuzzInputs`) : les contrôles profonds sont ainsi atteints vite.
- Dans `./gradlew build` (mode régression), Jazzer ne rejoue que les entrées de départ et celles sauvegardées dans les dossiers `…Inputs` des ressources de test : c'est rapide et déterministe. PIT ignore ces classes.
- Pour chercher vraiment, `scripts/fuzz.sh` lance chaque cible dans sa propre JVM (Jazzer n'en exécute qu'une à la fois) pendant le `maxDuration` de son `@FuzzTest` (30 à 60 s). Un fragment suffit : `scripts/fuzz.sh Lexicon`. Équivalent manuel : `JAZZER_FUZZ=1 ./gradlew :engine:test --tests 'nextglyph.engine.fuzz.LexiconFuzzTest*.arbitraryBytesOnlyRaiseFormatException'`.
- La CI fait tourner les mêmes cibles avec [ClusterFuzzLite](https://google.github.io/clusterfuzzlite/) (job « Fuzzing », dossier `.clusterfuzzlite/`) : `build.sh` compile le moteur dans l'image OSS-Fuzz JVM et crée un lanceur Jazzer par classe imbriquée de `ClusterFuzzTargets`, qui délègue au `@FuzzTest` correspondant ; les 10 minutes de fuzzing sont réparties entre les cibles. C'est aussi ce qui permet au contrôle « Fuzzing » d'OpenSSF Scorecard de reconnaître le fuzzing (il ignore Jazzer seul). Une nouvelle cible s'ajoute dans `ClusterFuzzTargets`, `.clusterfuzzlite/build.sh` et `scripts/fuzz.sh`. Pour reproduire localement : `docker build -f .clusterfuzzlite/Dockerfile -t nextglyph-cfl .` puis `docker run --rm -v "$PWD/out:/out" -e FUZZING_LANGUAGE=jvm -e SANITIZER=address nextglyph-cfl compile`.
- Une entrée fautive est écrite dans un fichier `crash-…` (en CI, dans l'artefact du job) : la corriger dans le code, puis copier l'entrée dans `src/test/resources/nextglyph/engine/fuzz/<Classe>$<Groupe>Inputs/<méthode>/` et ajouter un test unitaire de régression.

## Bonnes pratiques

- Noms de tests en français, entre backticks, décrivant le comportement attendu.
- Structure Arrange / Act / Assert, séparée par des lignes vides.
- Assertions avec AssertJ ; tests paramétrés (`@ParameterizedTest`) pour les familles de cas.
- Pour les valeurs limites numériques, tester systématiquement `limite − 1`, `limite` et `limite + 1` quand ils ont un sens.
- Un test qui modifie un état global (locale, fuseau horaire) le restaure dans un `finally`.
- Un mutant qui survit dans PIT signale un test manquant : ajouter le test plutôt que baisser le seuil.
