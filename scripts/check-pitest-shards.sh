#!/usr/bin/env bash
# Applique les seuils PIT d'un module (engine ou tools) à la somme de ses lots (build.gradle.kts, -PpitShard).
# Usage : check-pitest-shards.sh <index.html du lot 1> <index.html du lot 2>
# Lit le rapport HTML et non la sortie de Gradle, qui ne contient aucun résumé quand PIT est repris du cache de build.
# Les seuils sont ceux d'engine/build.gradle.kts et de tools/build.gradle.kts ; les pourcentages sont tronqués, jamais arrondis au-dessus.
set -euo pipefail

MUTATION_THRESHOLD=85
COVERAGE_THRESHOLD=90

if [ "$#" -ne 2 ]; then
  echo "Il faut exactement deux rapports PIT, reçu : $#." >&2
  exit 2
fi

killed=0 mutations=0 covered=0 lines=0
for report in "$@"; do
  # Première ligne du tableau « Project Summary » : lignes couvertes, puis mutants détectés, sous la forme n/total.
  summary=$(tr '\n' ' ' <"$report" | sed -nE 's/.*<h3>Project Summary<\/h3>(.*)<h3>Breakdown by Package<\/h3>.*/\1/p')
  legends=$(grep -oE 'coverage_legend">[0-9]+\/[0-9]+<' <<<"$summary" | sed -E 's/.*>([0-9]+)\/([0-9]+)</\1 \2/' || true)
  l=$(sed -n 1p <<<"$legends")
  m=$(sed -n 2p <<<"$legends")
  if [ "$(grep -c . <<<"$legends")" -ne 3 ]; then
    echo "Résumé PIT absent ou ambigu dans « $report »." >&2
    exit 2
  fi
  read -r k n <<<"$m"
  read -r c t <<<"$l"
  echo "$report : $k/$n mutants détectés, $c/$t lignes couvertes"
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
