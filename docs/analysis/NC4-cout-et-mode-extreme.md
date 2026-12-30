# NC4 : coût de la correction sûre et correction en mode extrême (#104)

Mesures du 30 décembre 2026, sur un PC (AMD Ryzen AI 9 365, Windows, JVM). **Aucun téléphone n'a été utilisé** : ni la latence ni la correction n'ont été vérifiées sur appareil.

## 1. Coût par frappe

### Mesure

```sh
./gradlew :tools:analyzeCost        # écrit tools/build/analysis/cost-results.md ; -PcostWords=<N> (défaut 500)
```

`Predictor.decide` (par `predict`) est chronométré frappe par frappe sur 500 mots français et 500 anglais des corpus de test, après échauffement (300 mots, 6 passes), graine 104, σ = 0,20, avec et sans le décodeur à canal bruité : 9 016 frappes, dont 2 609 après une faute.

### Résultats (ms)

p95, « sans décodeur » puis « avec » :

| frappes | avant | après, passe 1 | après, passe 2 |
|---|---|---|---|
| toutes | 3,17 / 7,12 | 0,32 / 0,92 | 0,34 / 1,11 |
| justes | 2,98 / 6,42 | 0,29 / 0,78 | 0,32 / 0,91 |
| après une faute | 3,50 / 7,75 | 0,37 / 1,06 | 0,38 / 1,25 |

Après une faute, avec décodeur : p50 de 4,57 à 0,21-0,25 ms, p99 de 9,26 à 1,5-1,6 ms, mémoire allouée par frappe de 1 537 à 337 Ko.

« Avant » est le code du commit `e25f421` avec le seul outil de mesure ajouté, remesuré en fin de session (charge CPU relevée : 24 %). La première mesure du même code, à une charge non relevée, donnait 8,45 ms sur toutes les frappes et 9,55 ms après une faute.

Les deux passes « après » portent sur le code final, sur une machine presque au repos (charge CPU relevée au début et à la fin : 1 et 1 %, puis 0 et 13 %), plus calme que pour « avant » (24 %) : le rapport entre les colonnes flatte donc « après ». La cible de 2 ms au p95 y est tenue. Sous charge, des passes sur des versions antérieures donnaient jusqu'à 2,16 ms sur toutes les frappes et 2,42 ms après une faute (charges de 12 à 73 %) : la cible n'y est pas garantie, et le chiffre d'un PC ne dit rien de celui d'un téléphone.

L'index des enfants du lexique est construit à la première descente : à la création du prédicteur pour le français, sinon par `Predictor.prepare()`, que la correction sûre soit activée ou non. Le clavier fait les deux hors du fil de saisie. Sur les vrais lexiques, par un chronométrage ponctuel non conservé : 3 à 6 ms par lexique en médiane, 28 ms au tout premier (JVM froide). Sa mémoire résidente n'est pas mesurée (ordre de grandeur calculé : 350 Ko par lexique).

### Ce qui a été fait

- **Lexique** : masses des nœuds précalculées dans une table (mêmes valeurs au bit près, `StrictMath.pow` était le premier coût) et index des enfants des nœuds très fournis. L'index est un ensemble fixe (les 2 048 blocs d'au moins 6 enfants les plus lourds), construit une fois par lexique d'après son seul contenu, puis seulement lu : il ne garde aucune trace de ce qui est tapé (§12).
- **Décodeur** (`EditDecoder`) : préfixes en arbre au lieu de chaînes et de `HashMap` par appel, couches de la recherche reprises d'une frappe à la suivante (et après ⌫), faisceau sans tri complet.
- **Seuils de prudence** : inchangés.

Résultats identiques : `EditDecoderEquivalenceTest` compare le décodeur à l'ancien (`ReferenceEditDecoder`), mêmes mots, même ordre, scores à 1e-9 près. Une comparaison ponctuelle sur les vrais lexiques (15 843 appels FR et EN, 437 330 hypothèses) a donné la même identité ; **elle a été faite hors des tests conservés** et ne se rejoue pas avec le dépôt. La mémoire résidente du décodeur (arbre des préfixes, au plus `cacheLimit` distributions entre deux appels) **n'est pas mesurée** ; seule l'allocation par frappe l'est.

### Ce qui reste coûteux

Au profil (JFR), après optimisation de la partie 1 : la lecture du lexique (`CandidateSource.lookup`, environ 56 %) puis `NoisyCorrector.judge` (environ 23 %).

## 2. Correction sûre en mode extrême

### Règle livrée

Le décodeur part du **point réel** et des cases de la disposition affichée, avec le modèle spatial extrême de cette disposition. Mêmes seuils de prudence, même juge neuronal, mêmes refus appris qu'en mode normal. En plus, il **ne corrige que vers le mot que le moteur classe lui aussi en tête, comme correction** ; il peut retenir une correction du moteur qu'il ne confirme pas. Activée sur les **deux dispositions** (classique et alphabétique).

Le mot libre `✦` n'est jamais corrigé par le décodeur ; `✦` verrouillé garde la validation normale. Les positions sont oubliées au changement de champ ou de disposition, au déplacement du curseur, à la suppression d'un mot et après un glissement. Au redémarrage du champ et à la suppression d'un mot, elles le sont aussi au clavier normal, qui change donc sur ces deux points. Un mot inconnu jugé fautif et laissé tel quel demande 5 validations avant d'être appris, comme en mode normal (§10.5). Rien de nouveau n'est enregistré.

### Mesure

```sh
./gradlew :tools:analyzeExtremeCorrection               # graine 104 ; écrit tools/build/analysis/NC4-mode-extreme.md
./gradlew :tools:analyzeExtremeCorrection -Pnc4Seed=7   # puis 2027
```

Chaque exécution remplace le fichier ; son en-tête donne la graine, le nombre de phrases et la règle mesurée.

La vraie `InputSession` et le vrai `ExtremeKeyboard` (lettres actives, redistribution) sont rejoués avec les lexiques et modèles de l'APK. Par langue, 250 phrases de test quelconques et 150 ayant un mot hors lexique ; un utilisateur simulé vise la case de chaque lettre voulue (écart gaussien σ = 0,25 ou 0,35 case) et fait des fautes de structure (1 % de lettres sautées, 1 % de frappes en trop, 0,5 % d'inversions). « Avant » : le mode extrême tel qu'il était (`NoisyConfig.extreme = false`).

**Critère de livraison** : à chaque réglage, pas plus de corrections fausses ni de mots hors lexique abîmés qu'avant.

### Résultats, graine 104 (6 017 mots par ligne)

« Justes » : fautes corrigées juste. « Hors lexique » : mots hors lexique tapés justes et changés à tort. Avant → après.

| disposition | prudence | σ | fautes (avant) | justes | corrections fausses | hors lexique |
|---|---|---|---:|---|---|---|
| classique | Prudente | 0,25 | 1 287 | 38 → 42 | 156 → 120 | 7/60 → 4/60 |
| classique | Normale | 0,25 | 1 280 | 50 → 49 | 201 → 156 | 13/61 → 7/61 |
| classique | Audacieuse | 0,25 | 1 292 | 51 → 56 | 253 → 202 | 12/41 → 7/42 |
| classique | Prudente | 0,35 | 2 405 | 39 → 38 | 281 → 190 | 4/36 → 4/36 |
| classique | Normale | 0,35 | 2 383 | 48 → 51 | 348 → 248 | 8/37 → 5/37 |
| classique | Audacieuse | 0,35 | 2 352 | 50 → 59 | 394 → 301 | 8/29 → 5/29 |
| alphabétique | Prudente | 0,25 | 1 311 | 34 → 33 | 169 → 120 | 6/61 → 4/61 |
| alphabétique | Normale | 0,25 | 1 302 | 39 → 36 | 199 → 147 | 9/61 → 5/61 |
| alphabétique | Audacieuse | 0,25 | 1 302 | 42 → 39 | 248 → 188 | 10/48 → 5/49 |
| alphabétique | Prudente | 0,35 | 2 540 | 21 → 24 | 297 → 215 | 4/36 → 4/35 |
| alphabétique | Normale | 0,35 | 2 522 | 27 → 27 | 366 → 267 | 8/36 → 5/36 |
| alphabétique | Audacieuse | 0,35 | 2 478 | 31 → 33 | 415 → 308 | 9/33 → 5/33 |

### Trois échantillons (sommes des 6 réglages d'une disposition)

| graine | disposition | justes | corrections fausses | hors lexique abîmés |
|---|---|---|---|---|
| 104 | classique | 276 → 295 | 1 633 → 1 217 | 52 → 32 |
| 104 | alphabétique | 194 → 192 | 1 694 → 1 245 | 46 → 28 |
| 7 | classique | 270 → 262 | 1 571 → 1 145 | 53 → 12 |
| 7 | alphabétique | 207 → 184 | 1 623 → 1 210 | 62 → 23 |
| 2027 | classique | 304 → 308 | 1 560 → 1 181 | 48 → 20 |
| 2027 | alphabétique | 254 → 263 | 1 480 → 1 158 | 35 → 14 |

Le critère est respecté aux 12 réglages des trois échantillons. Réglage par réglage, les corrections fausses baissent de 17 à 32 %. **Les fautes corrigées, elles, n'augmentent pas vraiment** : de −11 à +9 selon le réglage (de −11 à −3 % au total d'une disposition pour la graine 7, de −1 à +7 % pour la 104, de +1 à +4 % pour la 2027). Le gain est en prudence. Les mots du lexique tapés justes ne sont pas changés plus qu'avant.

Selon l'auteur, la règle a été choisie en regardant les graines 104 et 7, et la graine 2027 n'a été mesurée qu'après, règle figée ; le dépôt ne permet pas de le vérifier.

### Règles écartées (graine 2027, sommes des 12 réglages)

| règle | justes | corrections fausses | réglages hors critère |
|---|---:|---:|---:|
| avant (moteur seul) | 558 | 3 040 | |
| décodeur seul, comme en mode normal (`extremeSoloThreshold = 0.0`) | 2 111 | 4 307 | 12 sur 12 |
| décodeur seul au-delà de 0,999999 | 767 | 2 978 | 4 sur 12 |
| **livrée : accord du moteur exigé** (`null`) | 571 | 2 339 | 0 sur 12 |

La règle du mode normal corrigerait près de quatre fois plus de fautes, mais avec 42 % de corrections fausses de plus qu'avant. Le seuil 0,999999 corrige 34 % de fautes en plus que la règle livrée et reste sous le total « avant », mais dépasse le critère à 4 réglages ; sur les graines 104 et 7, un essai temporaire non conservé n'en dépassait qu'un chacune. Changer d'avis tient en une ligne (`NoisyConfig.extremeSoloThreshold`). Les deux variantes se rejouent sans modifier le code :

```sh
./gradlew :tools:analyzeExtremeCorrection -Pnc4Seed=2027 -Pnc4SoloThreshold=0.0
./gradlew :tools:analyzeExtremeCorrection -Pnc4Seed=2027 -Pnc4SoloThreshold=0.999999
```

## Limites

- Utilisateur simulé : gaussien, sans apprentissage, sans relecture ni reprise de ses fautes. Les taux absolus ne sont pas ceux d'un usage réel.
- Sans juge neuronal ni dictionnaire personnel dans la mesure ; le modèle spatial extrême appris est vide.
- Les mots avec apostrophe, trait d'union ou chiffre ne sont pas tapés.
- Un mot libre `✦` rouvert par ⌫ peut encore être corrigé par le moteur, sans positions, comme avant.
- La latence du mode extrême n'est pas mesurée à part.

## Vérifications

- `.\gradlew.bat build --continue --max-workers=2` sous Windows : les seuls tests en échec sont 25 tests `engine.pack`, 5 `AssetLexiconsPackTest` par variante de `ime` et 9 tests de `tools` (10 à une exécution précédente), qui échouent aussi sans ces changements (`e25f421`).
- `:engine:pitest` sans les classes et tests `engine.pack` (réglage temporaire non commité, ces tests ne passant pas sous Windows) : 10336/12125 mutants tués (85,2 %), lignes 8484/8555. Mesuré **avant** la reprise des tests et le nouvel index ; non relancé en entier depuis.
- PIT ciblé sur le code final (réglage temporaire) : `predict.noisy` 652/711 (91,7 %, 81,9 % auparavant) ; lignes ajoutées à `InputSession` 43/50 (86 % : les 7 survivants touchent des positions déjà oubliées à la fin du mot précédent, l'absence de frappe lue comme une liste vide et des vérifications de nullité du choix du modèle appris) ; `Lexicon` 318/324 ; `tools.analysis.nc4` 346/392 (88 %), lignes 374/379 ; `tools.analysis.cost` 170/191 (89 %).
- Le PIT complet de `tools` n'a pas été lancé : il revient à la CI. Rien n'a été vérifié sur un téléphone.
