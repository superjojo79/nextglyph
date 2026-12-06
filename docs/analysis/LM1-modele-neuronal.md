# LM1 — Un petit modèle de langage neuronal améliore-t-il la prédiction ? (français)

Évaluation hors ligne : **rien n'est intégré au clavier ni à l'APK**. Code : `tools/lm/` (Python, entraînement) et `nextglyph.tools.lm` (Kotlin, inférence et mesures). Reproduire : [`tools/lm/README.md`](../../tools/lm/README.md).

## Conclusion

- **Oui, le gain est net** : +5,5 à +10,3 points de frappes économisées, au-delà du seuil fixé (+3 points).
- Un n-gramme construit sur le même Wikipédia fait moins bien (4 à 6,6 points de moins), pour un fichier 5,7 fois plus gros : le gain ne vient pas seulement du corpus.
- **Pour la correction automatique, il faut être prudent.** Tel quel, le reclassement double à peu près les remplacements à tort. Avec un seuil de validation de 0,95, ils restent au niveau actuel (écart de −0,02 à +0,09 point) et les fautes corrigées montent de 2 à 6 points.
- **Le point à régler est le temps de calcul** : 12,6 ms (médiane) pour reclasser 20 candidats sur PC, en Kotlin pur non optimisé. C'est trop pour le fil d'affichage d'un téléphone.

Recommandation : intégrer, sous condition que le temps de calcul sur téléphone soit d'abord ramené à un niveau acceptable (mesure sur appareil avant toute intégration).

## Résultats

Trois jeux de test, français, AZERTY. Chacun : 3 000 phrases, la première moitié sert à régler le poids du modèle (et le seuil de correction), la seconde à mesurer.

| Jeu de test | Classement | Frappes économisées | Mot suivant dans les 3 | Fautes corrigées | Remplacements à tort |
|---|---|---|---|---|---|
| Tatoeba (11 769 mots) | moteur actuel | 44,68 % | 33,38 % | 40,16 % | 0,73 % |
| | n-gramme embarqué | 45,49 % | 33,38 % | 48,19 % | 0,97 % |
| | n-gramme Wikipédia | 43,59 % | 23,13 % | 47,82 % | 0,99 % |
| | neuronal | **50,19 %** | 33,00 % | 58,52 % | 1,64 % |
| | neuronal, seuil 0,95 | **50,19 %** | 33,00 % | 42,25 % | 0,82 % |
| Discussions Wikipédia (19 097 mots) | moteur actuel | 36,91 % | 16,44 % | 38,27 % | 1,97 % |
| | n-gramme embarqué | 37,15 % | 16,44 % | 40,90 % | 2,03 % |
| | n-gramme Wikipédia | 41,56 % | 21,14 % | 47,98 % | 2,37 % |
| | neuronal | **45,55 %** | 23,30 % | 57,36 % | 3,36 % |
| | neuronal, seuil 0,95 | **45,55 %** | 23,30 % | 42,39 % | 1,95 % |
| Articles Wikipédia (23 932 mots) | moteur actuel | 32,55 % | 13,79 % | 36,63 % | 1,83 % |
| | n-gramme embarqué | 32,75 % | 13,79 % | 38,71 % | 1,95 % |
| | n-gramme Wikipédia | 37,95 % | 21,91 % | 44,65 % | 2,20 % |
| | neuronal | **42,86 %** | 23,95 % | 55,83 % | 3,70 % |
| | neuronal, seuil 0,95 | **42,86 %** | 23,95 % | 42,49 % | 1,91 % |

Les « n-gramme » et « neuronal » sont des **reclassements** des 20 candidats du moteur. Le n-gramme embarqué est `fr.ngrm` (Tatoeba). Le n-gramme Wikipédia est construit pour la comparaison sur 60 millions de mots du même corpus (14,8 Mo).

### Définitions

- **Frappes économisées** : l'utilisateur simulé choisit le mot dès qu'il est parmi les trois premiers candidats (un appui), sinon il le tape en entier puis une espace. C'est un maximum théorique : un utilisateur réel ne regarde pas la barre à chaque lettre.
- **Mot suivant dans les 3** : avant la première lettre. Le reclassement neuronal choisit parmi les 50 suivants du n-gramme et les 300 mots les plus fréquents.
- **Fautes** : chaque lettre est remplacée par une voisine avec une probabilité de 5 %. « Corrigées » : mots mal tapés que l'espace rétablit. « Remplacements à tort » : mots remplacés par autre chose que le mot voulu, en part de tous les mots.

### Coût

| Mesure (PC, un seul fil, Kotlin pur) | Médiane | 95ᵉ centile |
|---|---|---|
| Ajout d'un mot au contexte (une fois par mot) | 1,1 ms | 2,5 ms |
| Reclassement de 20 candidats (à chaque frappe) | 12,6 ms | 22,0 ms |

Fichier du modèle : 2 624 179 octets. Les 20 candidats de cette mesure sont tirés parmi les 20 000 mots les plus fréquents, sans réutiliser les calculs d'une frappe précédente : c'est plutôt pessimiste. Aucune mesure sur téléphone n'a été faite ; on peut s'attendre à plusieurs fois plus lent (estimation).

Pistes, non mesurées : calculer sur un fil d'arrière-plan et afficher le classement du moteur en attendant ; ne noter que le premier sous-mot pendant la frappe ; optimiser la multiplication matricielle (arithmétique entière, déroulage) ; réduire la couche cachée.

## Limites

- Français seul ; mélange de langues non évalué.
- Pas de texte de messagerie réel : Tatoeba (phrases d'apprentissage) et Wikipédia en tiennent lieu. Les jeux Wikipédia avantagent les modèles entraînés sur Wikipédia ; Tatoeba avantage le n-gramme embarqué. Le gain de +5,5 points sur Tatoeba est l'estimation la plus prudente.
- Les phrases de test Wikipédia partageant 6 mots d'affilée avec l'entraînement ont été écartées (environ la moitié) : les messages types recopiés d'une page à l'autre donnaient au n-gramme Wikipédia 63 % de frappes économisées, un résultat de mémoire et non de prédiction.
- La simulation ne reproduit pas tout le clavier : trois premiers candidats au lieu de la barre, pas de position des doigts, pas de découpage des espaces, contexte du moteur limité au mot précédent.
- Le meilleur poids du reclassement est au bord de la grille essayée (1,3) ; le gain plafonne déjà entre 1,0 et 1,3.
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
