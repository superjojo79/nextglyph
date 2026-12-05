# Résultats bruts de `:tools:analyzeExtreme` (X1)

Configuration : ExtremeConfig(epsilons=[0.001, 0.002, 0.005, 0.01], normalEpsilon=0.002, sigmas=[0.2, 0.25, 0.3, 0.35], samplePercent=30, mixedSamplePercent=30, prudence=NORMAL, zone=ZoneConfig(sigma=0.35, lambda=0.6, minPrior=0.05, coreFraction=0.5, resolution=8), speed=SpeedCoefficients(a=0.12, b=0.1, novice=0.06, trained=0.0, escapePenalty=0.5), cacheSize=400000, seed=20261204)

Lexiques : fr 2 fichier(s) ; en 1 fichier(s)

## Verdict du go/no-go 1 (§11.2), ε Normale (0,2 %)

| Critère | Seuil | fr | en | mixte |
|---|---|---|---|---|
| Gain de vitesse « entraîné » sur Calme renforcé, frappes réellement tapées | ≥ 10,00 % | ✓ 14,09 % | ✓ 12,80 % | ✓ 12,91 % |
| Mots hors dictionnaire + mots bloqués (par occurrence) | ≤ 2,00 % | ✗ 2,52 % | ✓ 1,98 % | ✓ 1,30 % |
| Lettres décodées fausses (taps bruités, σ de 0,20 à 0,35) | ≤ Calme renforcé, à σ égal | ✓ écart max -0,09 pt | ✓ écart max -0,17 pt | ✓ écart max -0,09 pt |

**Verdict : NO-GO** (au moins un critère n'est pas satisfait : voir les cases ✗).

Le gain de vitesse dépend de coefficients provisoires (section « Modèle de vitesse »). Gain « entraîné » sur l'AZERTY compact au repos : fr 15,59 %, en 14,05 %, mixte 14,37 %.

## 1. Lettres actives |V(p)| par position

Moyenne (médiane) du nombre de lettres actives sur les 27 cases, sur toutes les lettres des mots dont le préfixe est connu (mot entier, sans arrêt de complétion). Position 1 : jamais filtrée (27).

### fr

| Position | Lettres | ε 0,1 % | ε 0,2 % (Normale) | ε 0,5 % | ε 1,0 % |
|---|---|---|---|---|---|
| 1 | 169005 | 27,0 (27) | 27,0 (27) | 27,0 (27) | 27,0 (27) |
| 2 | 162550 | 9,8 (9) | 9,2 (8) | 8,6 (8) | 8,0 (7) |
| 3 | 114382 | 11,5 (12) | 10,8 (11) | 9,5 (10) | 8,4 (8) |
| 4 | 86650 | 7,0 (6) | 6,5 (6) | 5,8 (5) | 5,2 (5) |
| 5 | 62666 | 3,9 (4) | 3,7 (3) | 3,3 (3) | 3,0 (3) |
| 6 | 45744 | 3,1 (2) | 2,8 (2) | 2,6 (2) | 2,4 (2) |
| 7 | 31109 | 2,6 (2) | 2,5 (2) | 2,3 (2) | 2,2 (2) |
| 8+ | 44157 | 2,2 (1) | 2,1 (1) | 2,0 (1) | 1,9 (1) |
| dès la 2e | 547258 | 7,5 (7) | 7,0 (6) | 6,4 (6) | 5,8 (5) |
| toutes | 716263 | 12,1 (9) | 11,7 (8) | 11,3 (7) | 10,9 (7) |

### en

| Position | Lettres | ε 0,1 % | ε 0,2 % (Normale) | ε 0,5 % | ε 1,0 % |
|---|---|---|---|---|---|
| 1 | 469901 | 27,0 (27) | 27,0 (27) | 27,0 (27) | 27,0 (27) |
| 2 | 446713 | 14,0 (13) | 11,7 (9) | 10,3 (9) | 9,3 (8) |
| 3 | 368917 | 15,2 (17) | 14,3 (16) | 13,0 (14) | 11,8 (13) |
| 4 | 263985 | 8,9 (8) | 8,2 (7) | 7,4 (6) | 6,6 (6) |
| 5 | 159261 | 4,3 (4) | 4,1 (3) | 3,8 (3) | 3,6 (3) |
| 6 | 103933 | 2,7 (2) | 2,7 (2) | 2,6 (2) | 2,5 (2) |
| 7 | 65355 | 2,1 (1) | 2,1 (1) | 2,0 (1) | 1,9 (1) |
| 8+ | 74505 | 1,7 (1) | 1,7 (1) | 1,7 (1) | 1,7 (1) |
| dès la 2e | 1482669 | 10,4 (10) | 9,4 (8) | 8,4 (7) | 7,7 (6) |
| toutes | 1952570 | 14,4 (14) | 13,6 (11) | 12,9 (9) | 12,3 (8) |

### mixte

| Position | Lettres | ε 0,1 % | ε 0,2 % (Normale) | ε 0,5 % | ε 1,0 % |
|---|---|---|---|---|---|
| 1 | 354201 | 27,0 (27) | 27,0 (27) | 27,0 (27) | 27,0 (27) |
| 2 | 338700 | 12,6 (11) | 11,2 (10) | 10,0 (9) | 9,2 (8) |
| 3 | 254113 | 15,1 (16) | 14,1 (15) | 12,6 (14) | 11,4 (12) |
| 4 | 187003 | 9,3 (9) | 8,7 (8) | 7,8 (7) | 7,0 (6) |
| 5 | 126087 | 5,0 (4) | 4,7 (4) | 4,3 (4) | 3,9 (3) |
| 6 | 87725 | 3,3 (3) | 3,2 (2) | 3,0 (2) | 2,7 (2) |
| 7 | 58328 | 2,7 (2) | 2,6 (2) | 2,5 (2) | 2,3 (2) |
| 8+ | 74806 | 2,3 (2) | 2,2 (2) | 2,1 (2) | 2,0 (1) |
| dès la 2e | 1126762 | 9,8 (9) | 9,0 (7) | 8,1 (7) | 7,4 (6) |
| toutes | 1480963 | 13,9 (12) | 13,3 (10) | 12,7 (9) | 12,1 (9) |

## 2. Mots hors dictionnaire et mots bloqués

Un mot est **hors dictionnaire** si sa clé n'est pas un mot des lexiques actifs (ou s'il sort de l'alphabet, ou contient un chiffre ou un symbole) ; il est **bloqué** s'il est dans le dictionnaire mais qu'une de ses lettres est sous ε (inactive : il faut `✦`). Les segments à chiffre ou symbole, ignorés par le découpage des autres analyses, sont comptés ici comme des mots hors dictionnaire. Taux par occurrence (sur tous les mots du corpus) et par type (sur les formes distinctes).

### fr : 169231 mots, 15872 types

| Hors dictionnaire | Occurrences | % occurrences | Types | % types |
|---|---|---|---|---|
| initiale majuscule en milieu de phrase | 522 | 0,31 % | 351 | 2,21 % |
| contient chiffre ou symbole | 193 | 0,11 % | 112 | 0,71 % |
| autres | 2771 | 1,64 % | 1003 | 6,32 % |
| **hors dictionnaire (total)** | 3486 | 2,06 % | 1435 | 9,04 % |

| Bloqués (mot entier) | ε 0,1 % | ε 0,2 % (Normale) | ε 0,5 % | ε 1,0 % |
|---|---|---|---|---|
| initiale majuscule en milieu de phrase | 0,13 % (227) | 0,17 % (282) | 0,23 % (394) | 0,32 % (541) |
| contient chiffre ou symbole | 0,00 % (0) | 0,00 % (0) | 0,00 % (0) | 0,00 % (0) |
| autres | 0,15 % (253) | 0,29 % (497) | 0,70 % (1185) | 1,62 % (2749) |
| **bloqués (total), occurrences** | 0,28 % (480) | 0,46 % (779) | 0,93 % (1579) | 1,94 % (3290) |
| **bloqués (total), types** | 1,66 % (264) | 2,86 % (454) | 5,87 % (932) | 11,16 % (1771) |
| bloqués avant l'arrêt de la complétion | 0,28 % | 0,46 % | 0,93 % | 1,94 % |
| **hors dictionnaire + bloqués (critère §5.4 : ≤ 2 %)** | 2,34 % | 2,52 % | 2,99 % | 4,00 % |
| mots où `✦` est réellement appuyé (bloqués ou hors dictionnaire) | 1,07 % | 1,25 % | 1,74 % | 2,77 % |

### en : 470811 mots, 20696 types

| Hors dictionnaire | Occurrences | % occurrences | Types | % types |
|---|---|---|---|---|
| initiale majuscule en milieu de phrase | 2034 | 0,43 % | 734 | 3,55 % |
| contient chiffre ou symbole | 888 | 0,19 % | 487 | 2,35 % |
| autres | 6175 | 1,31 % | 1487 | 7,18 % |
| **hors dictionnaire (total)** | 9097 | 1,93 % | 2636 | 12,74 % |

| Bloqués (mot entier) | ε 0,1 % | ε 0,2 % (Normale) | ε 0,5 % | ε 1,0 % |
|---|---|---|---|---|
| initiale majuscule en milieu de phrase | 0,01 % (29) | 0,03 % (164) | 0,06 % (290) | 0,10 % (478) |
| contient chiffre ou symbole | 0,00 % (0) | 0,00 % (0) | 0,00 % (0) | 0,00 % (0) |
| autres | 0,01 % (30) | 0,02 % (71) | 0,05 % (242) | 0,18 % (871) |
| **bloqués (total), occurrences** | 0,01 % (59) | 0,05 % (235) | 0,11 % (532) | 0,29 % (1349) |
| **bloqués (total), types** | 0,24 % (50) | 0,53 % (109) | 1,21 % (250) | 2,56 % (529) |
| bloqués avant l'arrêt de la complétion | 0,01 % | 0,05 % | 0,11 % | 0,29 % |
| **hors dictionnaire + bloqués (critère §5.4 : ≤ 2 %)** | 1,94 % | 1,98 % | 2,05 % | 2,22 % |
| mots où `✦` est réellement appuyé (bloqués ou hors dictionnaire) | 1,12 % | 1,17 % | 1,23 % | 1,42 % |

### mixte : 354897 mots, 25895 types

| Hors dictionnaire | Occurrences | % occurrences | Types | % types |
|---|---|---|---|---|
| initiale majuscule en milieu de phrase | 465 | 0,13 % | 365 | 1,41 % |
| contient chiffre ou symbole | 693 | 0,20 % | 374 | 1,44 % |
| autres | 2846 | 0,80 % | 1201 | 4,64 % |
| **hors dictionnaire (total)** | 4004 | 1,13 % | 1905 | 7,36 % |

| Bloqués (mot entier) | ε 0,1 % | ε 0,2 % (Normale) | ε 0,5 % | ε 1,0 % |
|---|---|---|---|---|
| initiale majuscule en milieu de phrase | 0,03 % (107) | 0,07 % (252) | 0,10 % (360) | 0,17 % (594) |
| contient chiffre ou symbole | 0,00 % (0) | 0,00 % (0) | 0,00 % (0) | 0,00 % (0) |
| autres | 0,04 % (152) | 0,10 % (340) | 0,25 % (881) | 0,66 % (2334) |
| **bloqués (total), occurrences** | 0,07 % (259) | 0,17 % (592) | 0,35 % (1241) | 0,83 % (2928) |
| **bloqués (total), types** | 0,69 % (179) | 1,34 % (346) | 2,85 % (737) | 5,67 % (1468) |
| bloqués avant l'arrêt de la complétion | 0,07 % | 0,17 % | 0,35 % | 0,83 % |
| **hors dictionnaire + bloqués (critère §5.4 : ≤ 2 %)** | 1,20 % | 1,30 % | 1,48 % | 1,95 % |
| mots où `✦` est réellement appuyé (bloqués ou hors dictionnaire) | 0,41 % | 0,51 % | 0,70 % | 1,18 % |

## 3. Zone de frappe, largeur effective et difficulté de Fitts

Lettres réellement tapées (jusqu'à l'arrêt de la complétion) dont la lettre voulue est active. Zone en cases de 40 × 38 dp (diagramme de Voronoï pondéré avec noyau). Largeur effective W = √(aire) en dp. ID = log2(D/W + 1), D = distance entre la cible précédente (l'espace pour la première lettre) et le centre de la case visée. Références : AZERTY ou QWERTY compact au repos, et Calme renforcé au régime établi (mêmes lettres).

### fr, ε 0,2 % (Normale)

| Position | Lettres | Zone moyenne (cases) | médiane | 10e centile | W moyen (dp) | ID extrême | ID compact | ID Calme renforcé |
|---|---|---|---|---|---|---|---|---|
| 1 | 169005 | 1,14 | 1,1 | 0,9 | 41,5 | 2,00 | 2,16 | 2,13 |
| 2 | 162265 | 4,56 | 3,6 | 1,6 | 77,8 | 1,45 | 2,13 | 2,06 |
| 3 | 113567 | 3,39 | 2,6 | 1,4 | 68,7 | 1,48 | 1,88 | 1,81 |
| 4 | 78693 | 5,78 | 4,2 | 1,8 | 87,5 | 1,36 | 1,93 | 1,85 |
| 5 | 53402 | 10,37 | 7,1 | 3,5 | 117,7 | 1,15 | 1,95 | 1,85 |
| 6 | 36391 | 13,41 | 9,4 | 3,9 | 134,2 | 1,08 | 1,92 | 1,81 |
| 7 | 23328 | 14,38 | 11,7 | 4,2 | 139,2 | 1,04 | 1,87 | 1,77 |
| 8+ | 27457 | 15,50 | 13,5 | 4,5 | 145,2 | 0,99 | 1,86 | 1,75 |
| dès la 2e | 495103 | 6,83 | 4,3 | 1,7 | 92,3 | 1,34 | 1,98 | 1,90 |
| toutes | 664108 | 5,38 | 3,0 | 1,1 | 79,4 | 1,51 | 2,02 | 1,96 |

Selon ε, dès la 2e position :

| ε | Lettres | Zone moyenne (cases) | médiane | 10e centile | W moyen (dp) | ID extrême | ID compact | ID Calme renforcé |
|---|---|---|---|---|---|---|---|---|
| ε 0,1 % | 496273 | 6,57 | 4,3 | 1,6 | 90,4 | 1,35 | 1,98 | 1,90 |
| ε 0,2 % (Normale) | 495103 | 6,83 | 4,3 | 1,7 | 92,3 | 1,34 | 1,98 | 1,90 |
| ε 0,5 % | 492024 | 7,30 | 4,3 | 1,8 | 95,6 | 1,31 | 1,98 | 1,90 |
| ε 1,0 % | 484818 | 7,83 | 4,5 | 1,9 | 99,4 | 1,28 | 1,98 | 1,90 |

### en, ε 0,2 % (Normale)

| Position | Lettres | Zone moyenne (cases) | médiane | 10e centile | W moyen (dp) | ID extrême | ID compact | ID Calme renforcé |
|---|---|---|---|---|---|---|---|---|
| 1 | 469901 | 1,12 | 1,1 | 1,0 | 41,2 | 2,01 | 2,27 | 2,25 |
| 2 | 446455 | 3,06 | 2,6 | 1,5 | 66,5 | 1,62 | 2,04 | 1,97 |
| 3 | 368663 | 2,78 | 2,2 | 1,2 | 62,7 | 1,56 | 1,94 | 1,88 |
| 4 | 227003 | 4,96 | 3,9 | 1,7 | 81,4 | 1,31 | 1,82 | 1,75 |
| 5 | 124808 | 9,56 | 6,5 | 2,7 | 111,9 | 1,14 | 1,83 | 1,74 |
| 6 | 72113 | 14,48 | 12,0 | 3,5 | 139,4 | 1,02 | 1,89 | 1,79 |
| 7 | 41387 | 16,31 | 13,7 | 4,5 | 150,2 | 0,91 | 1,82 | 1,71 |
| 8+ | 46782 | 18,34 | 19,5 | 6,0 | 160,9 | 0,86 | 1,87 | 1,76 |
| dès la 2e | 1327211 | 5,49 | 3,2 | 1,5 | 82,1 | 1,42 | 1,93 | 1,86 |
| toutes | 1797112 | 4,35 | 2,3 | 1,0 | 71,4 | 1,58 | 2,02 | 1,96 |

Selon ε, dès la 2e position :

| ε | Lettres | Zone moyenne (cases) | médiane | 10e centile | W moyen (dp) | ID extrême | ID compact | ID Calme renforcé |
|---|---|---|---|---|---|---|---|---|
| ε 0,1 % | 1327651 | 5,24 | 2,8 | 1,4 | 79,7 | 1,45 | 1,93 | 1,86 |
| ε 0,2 % (Normale) | 1327211 | 5,49 | 3,2 | 1,5 | 82,1 | 1,42 | 1,93 | 1,86 |
| ε 0,5 % | 1326175 | 5,84 | 3,5 | 1,6 | 85,1 | 1,39 | 1,93 | 1,86 |
| ε 1,0 % | 1323512 | 6,35 | 4,0 | 1,6 | 89,1 | 1,36 | 1,93 | 1,86 |

### mixte, ε 0,2 % (Normale)

| Position | Lettres | Zone moyenne (cases) | médiane | 10e centile | W moyen (dp) | ID extrême | ID compact | ID Calme renforcé |
|---|---|---|---|---|---|---|---|---|
| 1 | 354201 | 1,13 | 1,1 | 0,9 | 41,3 | 2,02 | 2,13 | 2,11 |
| 2 | 338433 | 3,54 | 2,8 | 1,6 | 69,8 | 1,56 | 2,11 | 2,03 |
| 3 | 253731 | 2,76 | 2,1 | 1,2 | 62,3 | 1,54 | 1,91 | 1,84 |
| 4 | 175112 | 4,49 | 3,4 | 1,6 | 77,8 | 1,39 | 1,90 | 1,82 |
| 5 | 110389 | 8,56 | 6,0 | 2,6 | 106,1 | 1,21 | 1,92 | 1,82 |
| 6 | 70083 | 12,59 | 8,2 | 3,4 | 129,3 | 1,10 | 1,90 | 1,80 |
| 7 | 43378 | 13,94 | 11,2 | 3,7 | 136,8 | 1,03 | 1,85 | 1,75 |
| 8+ | 49095 | 15,22 | 12,5 | 4,4 | 143,9 | 0,98 | 1,87 | 1,76 |
| dès la 2e | 1040221 | 5,63 | 3,4 | 1,5 | 83,5 | 1,41 | 1,97 | 1,89 |
| toutes | 1394422 | 4,49 | 2,5 | 1,0 | 72,8 | 1,56 | 2,01 | 1,94 |

Selon ε, dès la 2e position :

| ε | Lettres | Zone moyenne (cases) | médiane | 10e centile | W moyen (dp) | ID extrême | ID compact | ID Calme renforcé |
|---|---|---|---|---|---|---|---|---|
| ε 0,1 % | 1041181 | 5,37 | 3,1 | 1,5 | 81,2 | 1,43 | 1,97 | 1,89 |
| ε 0,2 % (Normale) | 1040221 | 5,63 | 3,4 | 1,5 | 83,5 | 1,41 | 1,97 | 1,89 |
| ε 0,5 % | 1038042 | 6,03 | 3,8 | 1,6 | 86,6 | 1,38 | 1,97 | 1,89 |
| ε 1,0 % | 1032618 | 6,41 | 4,0 | 1,6 | 89,6 | 1,35 | 1,97 | 1,89 |

## 4. Modèle de vitesse

Temps par frappe `t = a + b · ID + c · H`, `H = log2(n + 1)`, n = lettres actives parmi lesquelles chercher (27 pour la grille au repos après `✦`, 26 pour la disposition compacte et pour Calme renforcé, sans réduction de la recherche). Coefficients **provisoires** (ordres de grandeur de la littérature sur la frappe au pouce, de mémoire, à recaler sur le prototype X2) : a = 0,12 s, b = 0,10 s/bit, c novice = 0,06 s/bit, c entraîné = 0,00, pénalité d'une lettre bloquée = 0,50 s en plus de l'appui sur `✦`. Trois lectures : **entraîné** (c = 0 partout), **novice** (même c partout : l'utilisateur cherche aussi sur l'AZERTY) et **grille non apprise** (c = 0 sur les dispositions habituelles, c novice pour la grille alphabétique : cas défavorable). Le temps du mot compte les frappes réellement tapées (arrêt à la complétion) et l'espace. L'apostrophe est comptée à ID = 2,0 sur la disposition compacte (elle n'y est pas sur la couche des lettres), sans surcoût de changement de couche.

### fr

| Disposition | Frappes/mot | Entraîné (mots/min) | Novice (mots/min) | Grille non apprise (mots/min) |
|---|---|---|---|---|
| AZERTY/QWERTY compact au repos | 5,00 | 37,3 | 21,8 | 37,3 |
| Calme renforcé | 5,00 | 37,9 | 22,0 | 37,9 |
| Extrême, ε 0,1 % | 5,01 | 44,1 | 27,5 | 27,5 |
| Extrême, ε 0,2 % (Normale) | 5,02 | 44,2 | 27,7 | 27,7 |
| Extrême, ε 0,5 % | 5,02 | 44,3 | 27,9 | 27,9 |
| Extrême, ε 1,0 % | 5,03 | 44,2 | 28,0 | 28,0 |

Gain de temps par mot de l'extrême (positif : plus rapide) :

| ε | sur compact, entraîné | novice | grille non apprise | sur Calme renforcé, entraîné | novice | grille non apprise |
|---|---|---|---|---|---|---|
| ε 0,1 % | 15,42 % | 20,67 % | -35,63 % | 13,93 % | 19,86 % | -38,02 % |
| ε 0,2 % (Normale) | 15,59 % | 21,21 % | -34,71 % | 14,09 % | 20,40 % | -37,09 % |
| ε 0,5 % | 15,77 % | 21,91 % | -33,51 % | 14,28 % | 21,11 % | -35,87 % |
| ε 1,0 % | 15,54 % | 22,23 % | -32,97 % | 14,05 % | 21,43 % | -35,32 % |

### en

| Disposition | Frappes/mot | Entraîné (mots/min) | Novice (mots/min) | Grille non apprise (mots/min) |
|---|---|---|---|---|
| AZERTY/QWERTY compact au repos | 4,86 | 38,5 | 22,6 | 38,5 |
| Calme renforcé | 4,86 | 39,0 | 22,7 | 39,0 |
| Extrême, ε 0,1 % | 4,87 | 44,5 | 27,1 | 27,1 |
| Extrême, ε 0,2 % (Normale) | 4,87 | 44,8 | 27,5 | 27,5 |
| Extrême, ε 0,5 % | 4,87 | 45,0 | 27,8 | 27,8 |
| Extrême, ε 1,0 % | 4,87 | 45,3 | 28,2 | 28,2 |

Gain de temps par mot de l'extrême (positif : plus rapide) :

| ε | sur compact, entraîné | novice | grille non apprise | sur Calme renforcé, entraîné | novice | grille non apprise |
|---|---|---|---|---|---|---|
| ε 0,1 % | 13,54 % | 16,74 % | -42,08 % | 12,28 % | 16,03 % | -44,15 % |
| ε 0,2 % (Normale) | 14,05 % | 17,89 % | -40,12 % | 12,80 % | 17,19 % | -42,16 % |
| ε 0,5 % | 14,54 % | 19,01 % | -38,20 % | 13,30 % | 18,32 % | -40,21 % |
| ε 1,0 % | 15,10 % | 20,05 % | -36,42 % | 13,87 % | 19,38 % | -38,41 % |

### mixte

| Disposition | Frappes/mot | Entraîné (mots/min) | Novice (mots/min) | Grille non apprise (mots/min) |
|---|---|---|---|---|
| AZERTY/QWERTY compact au repos | 4,97 | 37,8 | 22,0 | 37,8 |
| Calme renforcé | 4,97 | 38,4 | 22,3 | 38,4 |
| Extrême, ε 0,1 % | 4,98 | 43,9 | 26,8 | 26,8 |
| Extrême, ε 0,2 % (Normale) | 4,98 | 44,1 | 27,1 | 27,1 |
| Extrême, ε 0,5 % | 4,98 | 44,3 | 27,5 | 27,5 |
| Extrême, ε 1,0 % | 4,98 | 44,4 | 27,7 | 27,7 |

Gain de temps par mot de l'extrême (positif : plus rapide) :

| ε | sur compact, entraîné | novice | grille non apprise | sur Calme renforcé, entraîné | novice | grille non apprise |
|---|---|---|---|---|---|---|
| ε 0,1 % | 14,01 % | 17,83 % | -40,74 % | 12,55 % | 17,02 % | -43,14 % |
| ε 0,2 % (Normale) | 14,37 % | 18,70 % | -39,25 % | 12,91 % | 17,90 % | -41,62 % |
| ε 0,5 % | 14,81 % | 19,75 % | -37,46 % | 13,36 % | 18,96 % | -39,80 % |
| ε 1,0 % | 14,98 % | 20,45 % | -36,25 % | 13,53 % | 19,67 % | -38,57 % |

## 5. Taps bruités

Chaque lettre active réellement tapée l'est en un point tiré selon `N(centre de la touche voulue, σ · largeur, σ · hauteur)`, avec le même tirage pour les trois dispositions. Compact : touche qui contient le point. Calme renforcé : décodeur réel (`TapDecoder`, poids du préfixe). Extrême : zone de frappe du point (noyau puis Voronoï pondéré sur les lettres actives). Lettres a–z uniquement ; une lettre décodée fausse est une autre lettre, éventuellement valide.

### fr, ε 0,2 % (Normale)

| σ (case) | Taps | Compact au repos | Calme renforcé | Extrême | Extrême − Calme renforcé |
|---|---|---|---|---|---|
| 0,20 | 653029 | 1,89 % | 0,72 % | 0,63 % | ✓ -0,09 pt |
| 0,25 | 653029 | 6,90 % | 2,84 % | 2,16 % | ✓ -0,68 pt |
| 0,30 | 653029 | 14,27 % | 6,84 % | 4,64 % | ✓ -2,20 pt |
| 0,35 | 653029 | 22,26 % | 12,14 % | 7,67 % | ✓ -4,47 pt |

Lettres décodées fausses de l'extrême selon ε :

| ε | σ 0,20 | σ 0,25 | σ 0,30 | σ 0,35 |
|---|---|---|---|---|
| ε 0,1 % | 0,64 % | 2,18 % | 4,68 % | 7,77 % |
| ε 0,2 % (Normale) | 0,63 % | 2,16 % | 4,64 % | 7,67 % |
| ε 0,5 % | 0,63 % | 2,13 % | 4,57 % | 7,52 % |
| ε 1,0 % | 0,62 % | 2,12 % | 4,52 % | 7,43 % |

### en, ε 0,2 % (Normale)

| σ (case) | Taps | Compact au repos | Calme renforcé | Extrême | Extrême − Calme renforcé |
|---|---|---|---|---|---|
| 0,20 | 1781852 | 1,99 % | 0,76 % | 0,59 % | ✓ -0,17 pt |
| 0,25 | 1781852 | 7,23 % | 3,03 % | 2,14 % | ✓ -0,90 pt |
| 0,30 | 1781852 | 14,89 % | 7,24 % | 4,72 % | ✓ -2,52 pt |
| 0,35 | 1781852 | 23,25 % | 12,99 % | 8,09 % | ✓ -4,90 pt |

Lettres décodées fausses de l'extrême selon ε :

| ε | σ 0,20 | σ 0,25 | σ 0,30 | σ 0,35 |
|---|---|---|---|---|
| ε 0,1 % | 0,60 % | 2,17 % | 4,85 % | 8,33 % |
| ε 0,2 % (Normale) | 0,59 % | 2,14 % | 4,72 % | 8,09 % |
| ε 0,5 % | 0,59 % | 2,11 % | 4,63 % | 7,88 % |
| ε 1,0 % | 0,58 % | 2,08 % | 4,54 % | 7,70 % |

### mixte, ε 0,2 % (Normale)

| σ (case) | Taps | Compact au repos | Calme renforcé | Extrême | Extrême − Calme renforcé |
|---|---|---|---|---|---|
| 0,20 | 1379150 | 1,93 % | 0,73 % | 0,64 % | ✓ -0,09 pt |
| 0,25 | 1379150 | 6,97 % | 2,91 % | 2,22 % | ✓ -0,69 pt |
| 0,30 | 1379150 | 14,40 % | 6,97 % | 4,92 % | ✓ -2,05 pt |
| 0,35 | 1379150 | 22,51 % | 12,44 % | 8,26 % | ✓ -4,18 pt |

Lettres décodées fausses de l'extrême selon ε :

| ε | σ 0,20 | σ 0,25 | σ 0,30 | σ 0,35 |
|---|---|---|---|---|
| ε 0,1 % | 0,65 % | 2,25 % | 5,01 % | 8,45 % |
| ε 0,2 % (Normale) | 0,64 % | 2,22 % | 4,92 % | 8,26 % |
| ε 0,5 % | 0,64 % | 2,19 % | 4,82 % | 8,06 % |
| ε 1,0 % | 0,63 % | 2,17 % | 4,74 % | 7,91 % |

## 6. Frappes réellement tapées

L'utilisateur s'arrête dès que la barre d'espace propose le bon mot (`Predictor.decide`, prudence NORMAL) ; le gain du mode se mesure au-delà de cette complétion, déjà offerte par le mode normal.

| Scénario | Mots tapés | Caractères | Tapés | Part tapée | Mots complétés avant la fin | Frappes/mot (espace comprise) |
|---|---|---|---|---|---|---|
| fr | 169005 | 729591 | 680137 | 93,22 % | 17,13 % | 5,00 |
| en | 469901 | 1964651 | 1814877 | 92,38 % | 20,94 % | 4,86 |
| mixte | 354201 | 1494537 | 1410228 | 94,36 % | 14,52 % | 4,97 |

Appuis sur `✦` par mot tapé :

| Scénario | ε 0,1 % | ε 0,2 % (Normale) | ε 0,5 % | ε 1,0 % |
|---|---|---|---|---|
| fr | 0,011 | 0,013 | 0,017 | 0,028 |
| en | 0,011 | 0,012 | 0,012 | 0,014 |
| mixte | 0,004 | 0,005 | 0,007 | 0,012 |

## Limites

- Corpus de test Tatoeba (phrases courtes) : les fréquences anglaises viennent aussi de Tatoeba, ce qui sous-estime les mots hors dictionnaire (cadrage §5.2). Second corpus d'évaluation à classer dans `docs/DATA.md` (non fait ici).
- Le modèle de vitesse est linéaire avec des coefficients provisoires ; il ignore l'apprentissage, la fatigue, le temps de lecture des suggestions et la prise en main à un ou deux pouces. Les chiffres de vitesse sont des ordres de grandeur, pas des mesures.
- Les zones et les IDs supposent que le doigt vise le centre de la case voulue (grille fixe, mémoire spatiale) ; la largeur effective est √aire, sans tenir compte de la forme de la zone.
- Calme renforcé : largeurs et décodeur réels au régime établi (sans animation, sans gel), mais sans réduction de la recherche visuelle (H = log2(27)) ; ne modélise pas le mode « Élastique ».
- Taps bruités : une seule lettre à la fois sur le préfixe exact (pas de propagation des erreurs d'un tap au suivant), pas de mots valides erronés après validation, pas d'évaluation des accents (EngineAnalysis.accents reste à rejouer avec l'affichage accentué en composition).
- Pas de modèle de mot suivant ni de contexte (`previous`, `context`) dans `Predictor.decide` ; pas de dictionnaire personnel ni de lettres protégées (§3.7), qui réduiraient les mots bloqués.
- Les mots à trait d'union gardent le trait d'union dans le préfixe, sans frappe (couche `?123` identique dans les deux modes) ; les segments à chiffre ou symbole ne sont pas tapés dans le modèle de vitesse.
- Après `✦`, le reste du mot est tapé sur la grille au repos (27 cases actives), sans complétion plus tôt que dans le mode normal.
- Mixte : le score de langue évolue mot après mot (`Predictor.observe`) ; l'ensemble actif et les zones sont mis en cache avec le score arrondi à 1 %.
Durée de l'analyse : 543 s.
