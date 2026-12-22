# LM3 — Le second avis neuronal en anglais et en espagnol

Même méthode, même réseau (8 000 sous-mots, LSTM 448, int8) et mêmes définitions que [LM1](LM1-modele-neuronal.md), avec `./gradlew :tools:analyzeLm -PlmLang=en` (ou `es`). Disposition QWERTY, 1 500 phrases mesurées par corpus.

## Conclusion

- Le gain du français se retrouve : avec les 20 candidats reclassés (le réglage du clavier), **+5,2 à +8,6 points de frappes économisées en anglais** et **+4,9 à +10,2 en espagnol**.
- Les deux modèles sont plus sûrs d'eux que le français : le seuil de validation après second avis monte à **0,995 en anglais** et **0,98 en espagnol** (français : 0,95). Les remplacements à tort restent alors au niveau du moteur seul, sauf anglais Tatoeba (0,39 % contre 0,31 %, mesuré à 0,95 : le seuil retenu, plus haut, est plus prudent).
- Non mesuré : mémoire et temps de calcul sur téléphone, mélange de langues. Les seuils sont réglés pour la prudence « Normale ».

## Résultats

Frappes économisées / mot suivant dans les 3 / fautes corrigées / remplacements à tort, en %. « Retenu » : reclassement neuronal au seuil choisi par l'analyse sur la première moitié de l'échantillon (entre parenthèses).

| Langue, corpus | Moteur seul | Neuronal sans seuil | Retenu |
|---|---|---|---|
| en, Tatoeba | 49,20 / 36,96 / 33,89 / 0,31 | 54,35 / 35,00 / 60,60 / 0,78 | 54,35 / 35,00 / 37,43 / 0,39 (0,95) |
| en, discussions Wikipédia | 39,79 / 18,95 / 32,37 / 0,69 | 48,20 / 26,19 / 58,47 / 1,75 | 48,20 / 26,19 / 29,63 / 0,65 (0,995) |
| en, articles Wikipédia | 36,44 / 17,38 / 31,26 / 1,01 | 45,08 / 26,02 / 58,45 / 2,19 | 45,08 / 26,02 / 30,37 / 0,84 (0,995) |
| es, Tatoeba | 41,72 / 27,98 / 36,57 / 0,82 | 46,63 / 26,68 / 54,46 / 1,46 | 46,63 / 26,68 / 33,67 / 0,77 (0,95) |
| es, discussions Wikipédia | 34,79 / 15,63 / 33,79 / 2,34 | 43,77 / 22,98 / 51,70 / 3,59 | 43,77 / 22,98 / 33,14 / 2,30 (0,95) |
| es, articles Wikipédia | 32,82 / 15,70 / 31,47 / 1,43 | 43,00 / 26,65 / 49,46 / 2,79 | 43,00 / 26,65 / 31,66 / 1,24 (0,98) |

En anglais, le seuil prudent corrige moins de fautes que le moteur seul sur les deux corpus Wikipédia (environ 30 % contre 31 à 32 %) : le gain y est sur les propositions, pas sur la correction.

## Modèles

| | Anglais | Espagnol |
|---|---|---|
| Corpus d'entraînement (Wikipédia du 2026-12-01, 15 parties, et Tatoeba) | 232 236 995 mots | 215 845 088 mots |
| Perte en fin d'entraînement | 4,073 | 3,551 |
| Durée d'entraînement (RTX 5070 Laptop) | 48 min | 43 min |
| Fichier `.nglm` | 2 619 758 octets | 2 623 898 octets |
| SHA-256 | `0e8e61f9680ea51bce6a87689d0793e1c61f941c568772e78b7e4708a0a19bcf` | `d54ed31174795208b04945d59e826cf741ca9b3cac111cf9356bd0900df915c8` |
| PyTorch / Kotlin (phrase témoin) | −28,851014 / −28,851022 | −35,353060 / −35,353065 |
| PC, 20 candidats, médiane / 95ᵉ | 1,57 / 9,48 ms | 1,57 / 8,00 ms |
