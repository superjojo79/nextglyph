# Fréquences anglaises : plafond des occurrences Tatoeba

Mesure de `EnglishWordList.cappedOccurrences` (voir `docs/DATA.md`, section « Anglais »). Mêmes outils que M2 : `:tools:analyzeEngine -PanalysisSample=3`, échantillon de 3 %, utilisateur attentif, 2026-12-04. Seule la liste anglaise change ; le français est identique au centième.

## Effet sur la liste

| Forme | Rang avant | Rang après |
|---|---|---|
| `Tom` | 3 | 321 |
| `Mary` | 14 | 320 |
| `John` | 190 | 180 |
| `Boston` | 122 | 314 |
| `the`, `to`, `I`, `he`, `going` | 1 à 51 | inchangés (niveaux courants, pas de plafond) |

## Effet sur la prédiction (anglais, QWERTY, 47 237 mots, réglage Normale)

| Fautes | Complétés ou corrigés avant → après | Fausses validations avant → après | KSPC avant → après |
|---|---|---|---|
| 0 % | 20,74 → 20,40 % | 0,96 → 0,98 % | 0,939 → 0,940 |
| 2 % | 21,63 → 21,19 % | 1,04 → 1,06 % | 0,941 → 0,942 |
| 5 % | 22,29 → 21,76 % | 1,42 → 1,46 % | 0,945 → 0,945 |

Avec 2 et 5 % de fautes, les corrections de mots changent peu mais le taux de **fautes non corrigées** passe de 4,62 à 4,75 % (2 %) et de 11,63 à 11,90 % (5 %) ; les corrections fausses (colonne « dont corrections ») baissent de 2,64 à 2,52 % et de 5,71 à 5,46 %.

## Lecture

- Le corpus de test est lui-même du Tatoeba, donc plein de `Tom` et de `Mary` : la mesure **favorise la liste biaisée**. Que la perte reste à 0,3 à 0,5 point de mots complétés (sur 20 %) est donc un résultat prudent.
- Le gain est de moins de corrections fausses : `Tom` n'est plus le 3ᵉ mot de l'anglais, il ne vient plus remplacer `ton`, `tim` ou `tome` à la moindre faute.
- À confirmer en usage réel (anglais sur un téléphone) : si des noms courants manquent, relever `MAX_OCCURRENCES_PER_PRIOR` (100 aujourd'hui).
