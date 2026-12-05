# Contribuer à NextGlyph

Merci de votre intérêt pour le projet.

## Avant de commencer

- La [spécification](docs/SPEC.md) décrit le comportement attendu. Une modification de comportement commence par une modification de la spec.
- Les failles de sécurité se signalent en privé : voir [SECURITY.md](SECURITY.md).

## Où trouver quoi

| Dossier | Contenu | Prérequis |
|---|---|---|
| `engine/` | moteur en Kotlin pur (prédiction, session de saisie, apprentissage) | JDK seul |
| `tools/` | outils hors ligne : téléchargement des données, listes de mots, analyses | JDK seul, accès réseau pour les données |
| `ime/` | application Android (clavier, réglages) | SDK Android (`local.properties` avec `sdk.dir`) |
| `prototype/` | prototype web | Node.js |
| `docs/` | spécification, données, décisions, mesures | — |

Pour une première contribution, le moteur et les outils se construisent sans SDK Android. Les issues étiquetées [`good first issue`](https://github.com/superjojo79/nextglyph/labels/good%20first%20issue) sont choisies pour cela ; les retours d'usage sont étiquetés `retour-terrain`.

## Développement

Prérequis : JDK 21 ou plus récent.

```sh
./gradlew build     # compilation, tests, convention de tests
./gradlew pitest    # tests de mutation
```

Si les noms de tests accentués posent problème sous Linux, lancez Gradle avec `LANG=C.UTF-8`.

## Documentation et langue

Documentation, noms de tests et messages d'erreur sont en français ; les identifiants de code sont en anglais. Les textes de l'interface existent en français et en anglais (`ime/src/main/res/values` et `values-fr`) : un test vérifie que les deux fichiers restent alignés.

## Tests

Toute contribution respecte la [convention de tests](docs/TESTING.md) : chaque classe de test couvre le **chemin nominal**, les **cas d'erreur** et les **valeurs limites**. La CI le vérifie et applique des seuils de tests de mutation.

## Pull requests

- Une pull request = un sujet.
- La CI doit être verte : build, tests, PIT, CodeQL, revue des dépendances.
- Aucune dépendance sous licence GPL, LGPL ou AGPL (incompatible avec la distribution sous Apache-2.0).
- Aucune dépendance propriétaire (Google Play Services, Firebase, SDK d'analyse) : condition pour F-Droid.
- Aucune permission réseau (la seule exception est INTERNET dans la variante `play`, pour la mise à jour facultative des dictionnaires).
- Données linguistiques : uniquement des sources de licence compatible, classées OK dans [docs/DATA.md](docs/DATA.md). Aucun fichier de données brut de plus de 1 Mo dans git.
- Un test de mutation qui survit se corrige par un test, jamais en baissant un seuil.

## Conduite

Voir le [code de conduite](CODE_OF_CONDUCT.md).

## Licence

En contribuant, vous acceptez que votre contribution soit publiée sous la licence [Apache-2.0](LICENSE).
