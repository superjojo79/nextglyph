#!/usr/bin/env bash
# Monte la vidéo promo (1080 × 1920, 30 i/s, H.264, sans son) à partir de l'enregistrement brut de l'émulateur.
# Usage : scripts/store-visuals/make-video.sh <dossier-brut> <locale> <fichier-sortie.mp4>
#   <dossier-brut>/<locale>/ : promo.mp4, chapters.tsv, record-start.txt (branche store-media-raw).
# Plan : intro (logo) 2,5 s → un chapitre légendé par fonction (adaptation, raccourcis, tiroir, presse-papiers,
# navigation et touches PC, mode extrême classique puis alphabétique), recadrés sur la conversation et le clavier
# → fin (logo et arguments) 4 s. Cartons rendus par cards.js (Playwright). Aucune musique : rien à créditer.
set -euo pipefail
raw="$1"; locale="$2"; out="$3"
here="$(cd "$(dirname "$0")" && pwd)"
cards="$(mktemp -d)"
trap 'rm -rf -- "$cards"' EXIT
node "$here/cards.js" "$locale" "$cards" > /dev/null
python3 "$here/montage.py" "$raw/$locale" "$cards" "$out"
