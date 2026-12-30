#!/usr/bin/env bash
# Applique les seuils PIT d'un module (engine ou tools) à la somme de ses lots (build.gradle.kts, -PpitShard).
# Usage : check-pitest-shards.sh <journal du lot 1> <journal du lot 2>
# Les seuils sont ceux d'engine/build.gradle.kts et de tools/build.gradle.kts ; les pourcentages sont tronqués, jamais arrondis au-dessus.
set -euo pipefail

MUTATION_THRESHOLD=85
COVERAGE_THRESHOLD=90

if [ "$#" -ne 2 ]; then
  echo "Il faut exactement deux journaux PIT, reçu : $#." >&2
  exit 2
fi

killed=0 mutations=0 covered=0 lines=0
for log in "$@"; do
  m=$(sed -nE 's/^>> Generated ([0-9]+) mutations Killed ([0-9]+) .*/\2 \1/p' "$log")
  l=$(sed -nE 's/^>> Line Coverage[^:]*: ([0-9]+)\/([0-9]+) .*/\1 \2/p' "$log")
  if [ "$(grep -c . <<<"$m")" -ne 1 ] || [ "$(grep -c . <<<"$l")" -ne 1 ]; then
    echo "Résumé PIT absent ou ambigu dans « $log »." >&2
    exit 2
  fi
  read -r k n <<<"$m"
  read -r c t <<<"$l"
  echo "$log : $k/$n mutants détectés, $c/$t lignes couvertes"
  killed=$((killed + k)) mutations=$((mutations + n)) covered=$((covered + c)) lines=$((lines + t))
done

if [ "$mutations" -eq 0 ] || [ "$lines" -eq 0 ]; then
  echo "Aucun mutant ou aucune ligne : rien n'a été vérifié." >&2
  exit 2
fi

score=$((100 * killed / mutations))
coverage=$((100 * covered / lines))
echo "Total : $killed/$mutations mutants détectés ($score %, seuil $MUTATION_THRESHOLD %), $covered/$lines lignes ($coverage %, seuil $COVERAGE_THRESHOLD %)"
if [ "$score" -lt "$MUTATION_THRESHOLD" ] || [ "$coverage" -lt "$COVERAGE_THRESHOLD" ]; then
  echo "Seuil PIT non atteint." >&2
  exit 1
fi
