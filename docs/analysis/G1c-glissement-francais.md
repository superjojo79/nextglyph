# G1c : modèle de glissement entraîné avec du français

Issue #31, 23 décembre 2026. Suite de [G1](G1-glissement.md) et [G1b](G1b-glissement-appris.md). Code : `tools/glide`. Rien n'est changé dans le clavier.

## Question

G1b atteint le critère en anglais mais pas en français, sans doute parce que presque tous ses tracés d'entraînement sont anglais. Ajouter des tracés français simulés suffit-il ? Critère inchangé : premier choix juste dans au moins **85 %** des cas, trois premiers dans au moins **94 %**, avec le mot précédent.

## Verdict

**Critère atteint dans les trois groupes.**

| Groupe | Tracés | G1, sans modèle | G1b, anglais | G1c, avec français |
|---|---|---|---|---|
| Français, AZERTY | 2 456 | 77,0 / 88,0 % | 80,5 / 89,9 % | **87,3 %** [85,2 ; 89,3] / **94,8 %** [92,6 ; 96,3] |
| Français, QWERTY | 488 | 76,0 / 88,1 % | 84,2 / 93,4 % | **88,1 %** [83,4 ; 94,1] / **94,7 %** [92,1 ; 97,3] |
| Anglais, QWERTY | 46 645 | 83,6 / 92,6 % | 93,0 / 97,6 % | **92,7 %** [92,3 ; 93,2] / **97,7 %** [97,4 ; 97,9] |

Premier choix / trois premiers ; entre crochets, intervalle à 95 % par rééchantillonnage des sessions. Tracés, exclusions, lexiques et réglages du décodeur sont ceux de G1b.

**La marge est mince en français.** Les intervalles des trois premiers descendent sous 94 %, et les tracés ne viennent que de 25 sessions en AZERTY et 9 en QWERTY. En comptant les mots hors lexique comme des échecs, l'AZERTY fait 85,5 % / 92,8 %.

## Détail en français AZERTY

Premier choix selon le logarithme de la fréquence du mot, hors mots à apostrophe :

| Fréquence | Tracés | G1 | G1b | G1c |
|---|---|---|---|---|
| moins de 1 | 58 | 24,1 % | 63,8 % | 70,7 % |
| 1 à 5 | 205 | 44,4 % | 62,4 % | 77,1 % |
| 5 à 8 | 529 | 66,4 % | 73,9 % | 81,5 % |
| 8 à 11 | 420 | 73,8 % | 70,5 % | 80,2 % |
| 11 et plus (mots courants) | 1 105 | 95,5 % | 93,8 % | 97,1 % |

Le recul de G1b sur les mots courants disparaît. Restent plus faibles les mots de 4 à 6 lettres (77,6 % en premier choix) et les mots à apostrophe (74,1 %).

## Tracés simulés

`tools/glide/simulate.py` tire un mot, puis cherche parmi 256 vrais tracés anglais du jeu d'entraînement celui qui a le même nombre de touches et les trajets les plus proches. L'écart du doigt au chemin idéal est repris tel quel sur le nouveau mot : le geste est réel, seul le mot change.

- **Mots** : liste française du projet (`:tools:buildWordLists`), tirée selon la racine de la fréquence, avec une élision devant un quart des mots qui l'admettent. Les phrases du jeu FUTO ne sont pas lues, car elles contiennent les mots de la mesure.
- **Volume** : environ 893 000 tracés simulés. Les trois quarts sont en français (AZERTY surtout, mais aussi QWERTY, QWERTZ et Dvorak), le reste en anglais hors QWERTY.
- **Total** : 1 806 912 tracés avec les vrais.

**Contrôle de réalisme.** Sur un extrait, le modèle de G1b lit sans lexique 83,0 % des vrais tracés anglais et 80,5 % des mêmes mots simulés. L'écart médian aux touches est le même (0,25 et 0,24 touche). Les tracés simulés sont un peu plus lisses.

## Entraînement

Même architecture et même taille que G1b (417 122 paramètres, 441 Ko). 24 époques en 1 h 56 sur une RTX 5070 Laptop, bridée à environ 30 W ce jour-là. Aucun tracé français réel n'a servi, ni à l'entraînement ni au réglage.

## Témoin sans tracés simulés

Un second modèle a été entraîné sur les mêmes vrais tracés, sans les simulés (30 époques, 1 h 08). Part des mots lus lettre à lettre sans faute ni lexique, à la dernière époque :

| Validation | Témoin | Avec tracés simulés |
|---|---|---|
| Anglais | 79,9 % | 76,1 % |
| Allemand et espagnol (jamais vus) | 25,9 % | 32,0 % |

- Le témoin retrouve le niveau de G1b en anglais (79,9 %). Les données et la recette sont presque les mêmes : G1b sert donc de référence sans simulation, et l'écart entre G1b et G1c en français vient très probablement des tracés simulés. Le témoin lui-même n'a pas été mesuré sur le français.
- Sur les langues jamais vues, le témoin se dégrade au fil des époques (29,2 % à la 4e, 25,9 % à la 30e) alors que l'anglais progresse : il apprend bien des enchaînements anglais, comme G1b le supposait.
- Les tracés français simulés aident peu ces autres langues. **Une langue sans tracés simulés reste mal servie** : l'espagnol et le néerlandais demanderont les leurs.

## Réserves

- Les groupes français avaient déjà été mesurés avec G1 et G1b, et c'est leur faiblesse qui a motivé cet essai. La recette de simulation a été figée avant cette mesure, faite une seule fois.
- Les phrases du jeu viennent surtout de Wikipédia. Le français de tous les jours reste à mesurer.
- En anglais, le modèle lit un peu moins bien sans lexique (76,1 % au lieu de 79,9 %). Avec le lexique, l'écart n'est plus que de 0,3 point en premier choix.

## Coût

Médiane 36 ms, 95e centile 43 ms, sur un fil d'une machine de développement. Le S25 n'est pas mesuré ; la cible est de 50 ms après le lever du doigt.

## Refaire la mesure

Étapes d'entraînement dans [`tools/glide/README.md`](../../tools/glide/README.md), puis :

```sh
./gradlew :tools:analyzeGlide -PglideData=<dossier> -PglideModel=<chemin absolu de tools/glide/model/glide.nggm>
```
