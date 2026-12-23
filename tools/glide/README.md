# Entraînement du petit modèle de glissement (hors ligne)

Rien de ceci n'entre dans le clavier ni dans l'APK. Résultats : [`docs/analysis/G1b-glissement-appris.md`](../../docs/analysis/G1b-glissement-appris.md).

Prérequis : l'environnement Python de [`tools/lm`](../lm/README.md), une carte NVIDIA, environ 10 Go libres.

```sh
python tools/glide/fetch.py                            # jeu FUTO (MIT), environ 6 Go, empreintes vérifiées
tools/lm/.venv/Scripts/python tools/glide/prepare.py   # tracés rééchantillonnés, tracés de mesure exclus
tools/lm/.venv/Scripts/python tools/glide/train.py     # entraînement, export int8 dans tools/glide/data/model
```

Le jeu, les tableaux et les poids restent dans `tools/glide/data/`, ignoré par git. Les poids publiés par FUTO et leur bibliothèque ne sont ni utilisés ni téléchargés.
