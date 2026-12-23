# Évaluation d'un modèle de langage neuronal (hors ligne)

Rien de ceci n'entre dans le clavier ni dans l'APK. Résultats et explications : [`docs/analysis/LM1-modele-neuronal.md`](../../docs/analysis/LM1-modele-neuronal.md).

Prérequis : Python 3.14, une carte NVIDIA (8 Go), environ 25 Go libres.

```sh
python -m venv tools/lm/.venv
tools/lm/.venv/Scripts/python -m pip install torch==2.15.0+cu132 --index-url https://download.pytorch.org/whl/cu132
tools/lm/.venv/Scripts/python -m pip install numpy
python tools/lm/fetch.py                          # dump Wikipédia FR daté, empreintes vérifiées
./gradlew :tools:buildWordLists                   # corpus Tatoeba (partie entraînement)
tools/lm/.venv/Scripts/python tools/lm/prepare.py # phrases d'entraînement et de test
tools/lm/.venv/Scripts/python tools/lm/train.py   # entraînement, export int8 dans tools/lm/data/model
./gradlew :tools:analyzeLm                        # comparaison avec le moteur actuel
./gradlew :tools:analyzeLmJudge                   # juge de la correction automatique (#105, rapport LM4)
```

Autres langues (`en`, `es`) : les mêmes trois commandes Python prennent `--lang en` ou `--lang es` ; les fichiers vont dans `tools/lm/data/<langue>/` et le modèle dans `tools/lm/data/<langue>/model/<langue>.nglm`. Une partie seulement du dump est téléchargée (15 fichiers répartis sur tout le wiki).

Mesure de qualité d'une autre langue : `./gradlew :tools:analyzeLm -PlmLang=en` (ou `es`), résultat dans `tools/build/analysis/LM1-results-<langue>.md`.

Données : Wikipédia en français (CC BY-SA 4.0, contributeurs de Wikipédia) et Tatoeba (CC BY 2.0 FR). Le dump, les phrases extraites et les poids restent dans `tools/lm/data/`, ignoré par git.

Wikimedia ne conserve les dumps que quelques mois et ne sert plus les parties `meta-current` (404) : `fetch.py` les télécharge depuis le miroir `dumps.wikimedia.your.org` et les vérifie avec les empreintes SHA-1 publiées par Wikimedia. Les dumps XML doivent s'arrêter en janvier 2027 au profit des « MediaWiki Content File Exports ».

## Micro-benchmark sur téléphone (sans application)

Rejoue une trace de saisie (100 phrases Tatoeba, candidats déjà calculés par le moteur) avec le seul modèle neuronal, à l'identique sur PC et sur Android. Il faut un téléphone en USB avec le débogage USB activé et le SDK Android (`adb`, `d8`).

```sh
powershell -ExecutionPolicy Bypass -File tools/lm/bench-android.ps1
```

Mesures : mots proposés avant la première lettre, reclassement à chaque lettre et à l'espace, ajout du mot validé au contexte, et surtout le **total par mot tapé** (à répartir sur un fil d'arrière-plan). Sur PC : `java -cp tools/build/lm-benchmark/lm-benchmark-classes.jar nextglyph.tools.lm.LmBenchmarkKt tools/lm/data/model/fr.nglm tools/lm/data/bench/trace.txt`.
