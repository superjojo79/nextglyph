# LM1 — Un petit modèle de langage neuronal améliore-t-il la prédiction ? (français)

Évaluation hors ligne (l'intégration, faite ensuite, est décrite au §5.5 de la spécification). Code : `tools/lm/` (Python, entraînement) et `nextglyph.tools.lm` (Kotlin, inférence et mesures). Reproduire : [`tools/lm/README.md`](../../tools/lm/README.md).

## Conclusion

- **Oui, le gain est net** : en reclassant tous les candidats, +5,5 à +10,3 points de frappes économisées, au-delà du seuil fixé (+3 points). En le limitant aux 8 meilleurs candidats à chaque lettre (réglage retenu pour la vitesse), +3,3 à +7,5 points.
- Un n-gramme construit sur le même Wikipédia fait moins bien (4 à 6,6 points de moins), pour un fichier 5,7 fois plus gros : le gain ne vient pas seulement du corpus.
- **Pour la correction automatique, il faut être prudent.** Tel quel, le reclassement double à peu près les remplacements à tort. Avec un seuil de validation de 0,95, ils restent au niveau actuel (écart de −0,02 à +0,09 point) et les fautes corrigées montent de 2 à 6 points.
- **Temps de calcul** (voir « Coût ») : sur un Samsung Galaxy S25 Ultra, le reclassement d'un mot tapé coûte **10,8 ms en médiane et 20,9 ms au 95ᵉ centile**, en Kotlin pur et sans optimisation poussée. À la lettre, la médiane est quasi nulle et le cas lent 4 ms. C'est à faire sur un fil d'arrière-plan.

Recommandation : **intégrer**, derrière un réglage et hors du fil d'affichage, après avoir vérifié la consommation sur une journée de frappe et la licence applicable aux poids (voir `DATA.md`).

## Résultats

Trois jeux de test, français, AZERTY. Chacun : 3 000 phrases, la première moitié sert à régler le poids du modèle (et le seuil de correction), la seconde à mesurer.

| Jeu de test | Classement | Frappes économisées | Mot suivant dans les 3 | Fautes corrigées | Remplacements à tort |
|---|---|---|---|---|---|
| Tatoeba (11 769 mots) | moteur actuel | 44,68 % | 33,38 % | 40,16 % | 0,73 % |
| | n-gramme embarqué | 45,49 % | 33,38 % | 48,19 % | 0,97 % |
| | n-gramme Wikipédia | 43,59 % | 23,13 % | 47,82 % | 0,99 % |
| | neuronal | **50,17 %** | 33,02 % | 58,52 % | 1,64 % |
| | neuronal, seuil 0,95 | **50,17 %** | 33,02 % | 42,25 % | 0,82 % |
| | idem, 8 candidats à la frappe | 48,00 % | 33,02 % | 42,25 % | 0,82 % |
| Discussions Wikipédia (19 097 mots) | moteur actuel | 36,91 % | 16,44 % | 38,27 % | 1,97 % |
| | n-gramme embarqué | 37,15 % | 16,44 % | 40,90 % | 2,03 % |
| | n-gramme Wikipédia | 41,56 % | 21,14 % | 47,98 % | 2,37 % |
| | neuronal | **45,51 %** | 23,11 % | 57,36 % | 3,36 % |
| | neuronal, seuil 0,95 | **45,51 %** | 23,11 % | 42,39 % | 1,95 % |
| | idem, 8 candidats à la frappe | 43,28 % | 23,11 % | 42,39 % | 1,95 % |
| Articles Wikipédia (23 932 mots) | moteur actuel | 32,55 % | 13,79 % | 36,63 % | 1,83 % |
| | n-gramme embarqué | 32,75 % | 13,79 % | 38,71 % | 1,95 % |
| | n-gramme Wikipédia | 37,95 % | 21,91 % | 44,65 % | 2,20 % |
| | neuronal | **42,80 %** | 23,66 % | 55,83 % | 3,70 % |
| | neuronal, seuil 0,95 | **42,80 %** | 23,66 % | 42,49 % | 1,91 % |
| | idem, 8 candidats à la frappe | 40,09 % | 23,66 % | 42,49 % | 1,91 % |

Les « n-gramme » et « neuronal » sont des **reclassements** des 20 candidats du moteur ; « 8 candidats à la frappe » ne reclasse que les 8 premiers à chaque lettre et garde 20 à l'espace (validation). Le n-gramme embarqué est `fr.ngrm` (Tatoeba). Le n-gramme Wikipédia est construit pour la comparaison sur 60 millions de mots du même corpus (14,8 Mo).

### Définitions

- **Frappes économisées** : l'utilisateur simulé choisit le mot dès qu'il est parmi les trois premiers candidats (un appui), sinon il le tape en entier puis une espace. C'est un maximum théorique : un utilisateur réel ne regarde pas la barre à chaque lettre.
- **Mot suivant dans les 3** : avant la première lettre. Le reclassement neuronal choisit parmi les 30 suivants du n-gramme et les 150 mots les plus fréquents.
- **Fautes** : chaque lettre est remplacée par une voisine avec une probabilité de 5 %. « Corrigées » : mots mal tapés que l'espace rétablit. « Remplacements à tort » : mots remplacés par autre chose que le mot voulu, en part de tous les mots.

### Coût

Mesure sur PC, un seul fil, Kotlin pur, en rejouant 100 phrases de Tatoeba avec les vrais candidats du moteur (hors mesure) ; les calculs d'une lettre servent aux suivantes dans le mot, comme le ferait une application.

| Étape | Médiane | 95ᵉ centile |
|---|---|---|
| Ajout d'un mot validé au contexte (une fois par mot) | 0,69 ms | 2,06 ms |
| Mots proposés avant la première lettre (une fois par mot) | 2,24 ms | 4,83 ms |
| Reclassement à chaque lettre, 8 candidats | 0,04 ms | 3,54 ms |
| Reclassement à chaque lettre ou à l'espace, 20 candidats | 1,39 ms | 7,25 ms |

Mesure complète par mot tapé (micro-benchmark `LmBenchmark`, trace de 100 phrases, 5 passes) : **total par mot 8,4 ms en médiane, 17,2 ms au 95ᵉ centile** sur PC (mots proposés 2,2 ms, lettres 0,01 ms, espace 2,1 ms, ajout au contexte 0,7 ms). Ce total est à répartir sur un fil d'arrière-plan pendant que l'utilisateur tape, mais il montre l'ordre de grandeur à multiplier sur téléphone. Le même code tourne sur Android sans application (`tools/lm/bench-android.ps1`).

La médiane très basse à la lettre vient du partage des calculs : la première lettre d'un mot coûte quelques millisecondes, les suivantes presque rien. Ce qui compte pour la fluidité est le pire cas, donc le 95ᵉ centile.

Optimisations faites, par rapport à la première version (12,6 ms de médiane pour 20 candidats sans réutilisation) : boucle de multiplication à quatre cumuls indépendants, découpage en sous-mots mis en cache, reclassement limité aux 8 meilleurs candidats à chaque lettre, liste de début de mot réduite. Fichier du modèle : 2 624 179 octets.

**Mesure sur téléphone** (Samsung Galaxy S25 Ultra, 2026-12-06, `app_process` lancé par `adb`, mêmes 100 phrases, 5 passes) :

| Étape | PC (médiane / 95ᵉ) | S25 (médiane / 95ᵉ) |
|---|---|---|
| Mots proposés avant la première lettre | 2,19 / 4,94 ms | 3,12 / 5,13 ms |
| Reclassement à chaque lettre | 0,01 / 3,41 ms | 0,00 / 4,06 ms |
| Reclassement à l'espace | 2,06 / 8,01 ms | 2,85 / 10,81 ms |
| Ajout du mot au contexte | 0,70 / 2,07 ms | 1,02 / 2,42 ms |
| **Total par mot tapé** | 8,35 / 17,17 ms | **10,80 / 20,90 ms** |

Le S25 est donc à peine plus lent que le PC de développement (qui faisait tourner d'autres charges pendant la mesure). Réserves : processus `shell` sans concurrence d'un vrai clavier, JIT chauffée par les passes précédentes (les premiers mots après un démarrage à froid seront plus lents), téléphone au repos et non sous contrainte thermique, appareil haut de gamme. Un téléphone d'entrée de gamme peut être plusieurs fois plus lent. La consommation n'est pas mesurée ; à raison d'environ 11 ms par mot, une journée de frappe représente quelques secondes de calcul.

Pistes restantes, non faites : calcul sur un fil d'arrière-plan avec affichage du classement du moteur en attendant, arithmétique entière, réduction de la couche cachée ou de la sortie à une liste restreinte.

## Limites

- Français seul ; mélange de langues non évalué.
- Pas de texte de messagerie réel : Tatoeba (phrases d'apprentissage) et Wikipédia en tiennent lieu. Les jeux Wikipédia avantagent les modèles entraînés sur Wikipédia ; Tatoeba avantage le n-gramme embarqué. Le gain de +5,5 points sur Tatoeba est l'estimation la plus prudente.
- Les phrases de test Wikipédia partageant 6 mots d'affilée avec l'entraînement ont été écartées (environ la moitié) : les messages types recopiés d'une page à l'autre donnaient au n-gramme Wikipédia 63 % de frappes économisées, un résultat de mémoire et non de prédiction.
- La simulation ne reproduit pas tout le clavier : trois premiers candidats au lieu de la barre, pas de position des doigts, pas de découpage des espaces, contexte du moteur limité au mot précédent.
- Le meilleur poids du reclassement est au bord de la grille essayée (1,3) ; le gain plafonne déjà entre 1,0 et 1,3.
- Un seul modèle de téléphone mesuré, haut de gamme.
- Les 8 candidats retenus à la frappe coûtent 2,2 à 2,7 points de frappes économisées par rapport aux 20 ; 5 candidats en coûtent 4 à 5 et dégradent la correction.
- La perte due à la quantification int8 n'a pas été mesurée séparément (toutes les mesures utilisent le modèle int8).

## Comment le modèle est entraîné

### 1. Le corpus

- `fetch.py` télécharge le dump `frwiki` du 1ᵉʳ décembre 2026 (articles et discussions, 15 fichiers, 10 Go compressés) et vérifie les empreintes SHA-1 publiées par Wikimedia.
- `prepare.py` lit le XML en flux, garde les articles (espace de noms 0) et les discussions (1, 3, 4, 5), puis retire le balisage : modèles `{{…}}`, tableaux, références, liens (le texte affiché reste), signatures datées.
- Le texte est découpé en phrases puis en mots en minuscules, comme le clavier : `j'ai` donne `j'` et `ai`, les nombres deviennent `<num>`.
- 1 % des pages, choisies par une empreinte de leur identifiant, sont réservées au test et jamais lues par l'entraînement.
- On ajoute la partie entraînement de Tatoeba, comptée deux fois. Total : environ 220 millions de mots.

### 2. Le découpage en sous-mots (BPE)

Un vocabulaire de mots entiers serait énorme et ignorerait les mots rares. Le BPE (*byte pair encoding*) part des lettres, puis fusionne sans cesse la paire de symboles voisins la plus fréquente, jusqu'à 8 000 symboles. Les mots courants deviennent un seul symbole, les rares s'écrivent en deux ou trois morceaux. La marque `_` signale la fin d'un mot. Les 220 millions de mots donnent 295 millions de symboles. L'algorithme est rejoué à l'identique en Kotlin (`BpeEncoder`).

### 3. Le réseau

| Couche | Rôle | Paramètres |
|---|---|---|
| Plongement (8 000 × 160) | transforme un symbole en vecteur de 160 nombres | 1 280 000 |
| LSTM (160 → 448) | mémoire qui résume la phrase lue jusque-là | environ 1 093 000 |
| Projection (448 → 160) | ramène la mémoire à la taille d'un plongement | 72 000 |
| Sortie (8 000 biais) | un score par symbole suivant | 8 000 |

Soit 2 452 960 paramètres. La sortie **réutilise la table des plongements** (poids partagés) : le score d'un symbole est le produit scalaire entre la projection et son vecteur. Cela économise 1,28 million de paramètres.

Une cellule LSTM tient deux vecteurs, la mémoire et la sortie. À chaque symbole, trois « portes » décident ce qu'on oublie, ce qu'on ajoute et ce qu'on expose.

### 4. La perte : ce que le réseau cherche à minimiser

À chaque position, le réseau donne une probabilité à chacun des 8 000 symboles. La **perte** (entropie croisée) vaut `-ln(probabilité du symbole réellement écrit)`. Un réseau qui n'a rien appris aurait `ln(8000) ≈ 9,0` ; il finit à environ 3,52, comme s'il hésitait en moyenne entre `e^3,52 ≈ 34` symboles.

### 5. L'optimisation

- Le texte est coupé en 384 flux parallèles, lus par tranches de 64 symboles (la mémoire du LSTM passe d'une tranche à la suivante).
- Après chaque tranche, la rétropropagation calcule comment chaque paramètre devrait bouger pour réduire la perte ; AdamW applique la correction (12 000 pas par époque).
- Le taux d'apprentissage monte puis redescend (*one cycle*, maximum 0,004) ; le gradient est borné à 1 pour éviter les à-coups ; 10 % des valeurs sont masquées au hasard (*dropout*) contre le sur-apprentissage.
- Calculs en précision réduite (`bfloat16`) sur la carte graphique.
- 4 passages sur le corpus (époques) : 39 minutes sur une RTX 5070 Laptop de 8 Go, dont 5,5 de préparation en mémoire.

La graine aléatoire et le corpus sont figés, mais les calculs sur GPU ne sont pas garantis identiques au bit près d'une exécution à l'autre.

### 6. La quantification int8

Chaque poids passe d'un flottant à un octet : pour chaque ligne d'une matrice, une échelle `max/127` puis `round(poids / échelle)`. Le fichier tombe de 9,8 Mo à 2,6 Mo. Une phrase témoin (`check.txt`) vérifie que le code Kotlin retrouve le résultat de PyTorch (−51,43156 contre −51,431551).

### 7. Le reclassement des candidats

Le modèle ne génère pas de texte. Le moteur propose ses candidats avec une probabilité `p` (fréquence, correction) ; le modèle donne `P(mot | début de la phrase)`. Le score combiné est :

```
score = ln p + λ × ln P(mot | contexte)
```

`λ` (1,3 ici) dose l'importance du contexte. Pour la correction à l'espace, le premier candidat n'est inséré que si sa probabilité reclassée atteint le seuil (0,95) et domine assez le deuxième.
