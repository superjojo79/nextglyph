# Entraînement du petit modèle de glissement (hors ligne)

Rien de ceci n'entre dans le clavier ni dans l'APK. Résultats : [`docs/analysis/G1b-glissement-appris.md`](../../docs/analysis/G1b-glissement-appris.md).

Prérequis : l'environnement Python de [`tools/lm`](../lm/README.md), une carte NVIDIA, environ 10 Go libres.

```sh
python tools/glide/fetch.py                            # jeu FUTO (MIT), environ 6 Go, empreintes vérifiées
./gradlew :tools:buildWordLists                        # liste de mots français
tools/lm/.venv/Scripts/python tools/glide/prepare.py   # tracés rééchantillonnés, tracés de mesure exclus
tools/lm/.venv/Scripts/python tools/glide/simulate.py tools/build/wordlists/fr.tsv  # tracés français simulés
tools/lm/.venv/Scripts/python tools/glide/train.py --synthetic                      # export int8 dans tools/glide/data/model
tools/lm/.venv/Scripts/python tools/glide/train.py --output control                 # témoin, sans tracés simulés
```

Le jeu et les tableaux restent dans `tools/glide/data/`, ignoré par git. Les poids mesurés sont dans `tools/glide/model/` (`glide.nggm`, SHA-256 `74ad342d5a98176e7d20417319963b147afdc39d862b40341e31b14275a9f6ba`, et le témoin `check.json`). Jeu d'entraînement : swipe.futo.org, licence MIT, Copyright (c) 2025 FUTO. Les poids publiés par FUTO et leur bibliothèque ne sont ni utilisés ni téléchargés.
