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
```

Données : Wikipédia en français (CC BY-SA 4.0, contributeurs de Wikipédia) et Tatoeba (CC BY 2.0 FR). Le dump, les phrases extraites et les poids restent dans `tools/lm/data/`, ignoré par git.

Wikimedia ne conserve les dumps que quelques mois : au-delà, `fetch.py` doit viser une copie ou un dump plus récent.
