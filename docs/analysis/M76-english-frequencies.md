# Fréquences anglaises : plafond des occurrences Tatoeba

Mesure de `EnglishWordList.cappedOccurrences` (voir `docs/DATA.md`, section « Anglais »). Mêmes outils que M2 : `:tools:analyzeEngine -PanalysisSample=3`, échantillon de 3 %, utilisateur attentif, 2026-12-04. Seule la liste anglaise change ; le français est identique au centième.

## Effet sur la liste

| Forme | Rang avant | Rang après |
|---|---|---|
| `Tom` | 3 | 321 |
| `Mary` | 14 | 320 |
| `John` | 190 | 180 |
| `Boston` | 122 | 314 |
| `the`, `to` | 1 et 2 | inchangés |
| `I`, `he`, `going` | 4, 19, 54 | 3, 17, 50 (remontent de la place laissée par `Tom` et `Mary`) |

## Effet sur la prédiction (anglais, QWERTY, 47 237 mots, réglage Normale)

| Fautes | Complétés ou corrigés avant → après | Fausses validations avant → après | KSPC avant → après |
|---|---|---|---|
| 0 % | 20,74 → 20,40 % | 0,96 → 0,98 % | 0,939 → 0,940 |
| 2 % | 21,63 → 21,19 % | 1,04 → 1,06 % | 0,941 → 0,942 |
| 5 % | 22,29 → 21,76 % | 1,42 → 1,46 % | 0,945 → 0,945 |

Le taux de fautes non corrigées monte un peu : 4,62 → 4,75 % (2 % de fautes) et 11,63 → 11,90 % (5 %). Les trois mesures reculent donc légèrement sur ce corpus, sans que les fausses validations (déjà sous les 3 % de l'objectif du §15.2) bougent de plus de 0,04 point.

## Lecture

- Le corpus de test est lui-même du Tatoeba, donc plein de `Tom` et de `Mary` : la mesure **favorise la liste biaisée**. Une perte de 0,3 à 0,5 point de mots complétés (sur environ 21 %) et de 0,3 point de fautes non corrigées est le prix attendu d'un changement qui vise l'usage réel, pas ce corpus : cette analyse ne peut pas prouver le gain.
- Le gain visé : `Tom` n'est plus le 3ᵉ mot de l'anglais, il ne devrait plus venir remplacer `ton`, `tim` ou `tome` à la moindre faute, ni apparaître dans la barre pour un début de mot courant. À confirmer en usage réel (anglais sur un téléphone) ; si des noms courants manquent, relever `MAX_OCCURRENCES_PER_PRIOR` (100 aujourd'hui).
