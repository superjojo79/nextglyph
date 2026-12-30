# GB1 : variante britannique de l'anglais (issue #81)

Mesures du 2026-12-30, sur PC (JVM). Aucun essai sur téléphone.

Commande : `./gradlew :tools:analyzeBritish` (rapport brut : `tools/build/analysis/GB1-results.md`). Le prédicteur, le lexique et le modèle de mot suivant sont ceux de l'application ; les frappes n'ont pas de position (le décodeur à canal bruité et le juge neuronal n'interviennent pas).

## Protocole

- Phrases de test anglaises de Tatoeba (203 496, non utilisées pour les fréquences ni les modèles), dans un ordre mélangé déterministe.
- « Graphie britannique » : les 787 phrases contenant une forme britannique appariée ; seuls ces mots sont mesurés.
- « Neutres » : 1 500 phrases sans aucune forme de la table des graphies ; tous les mots sont mesurés.
- Mots en minuscules, sans apostrophe, d'au moins 4 lettres. Une faute par mot (voisine, lettre oubliée ou inversion), tirée avec une graine fixe.

## Mots à graphie britannique (769)

| Mesure | US | UK |
|---|---|---|
| Tapé juste, gardé tel quel à l'espace | 46,3 % | 100,0 % |
| Tapé juste, remplacé par la graphie américaine | 49,5 % | 0,0 % |
| Une faute : mot voulu rétabli | 0,1 % | 48,2 % |
| Une faute : changée en la graphie américaine | 8,3 % | 0,0 % |
| Une faute : laissée telle quelle | 83,4 % | 51,0 % |
| Une faute : autre mot | 8,2 % | 0,8 % |
| Mot voulu dans la barre, 2 lettres manquantes | 0,0 % | 92,7 % |
| Mot suivant dans les 3 premiers | 0,0 % | 8,5 % |

Une faute qui produit la graphie américaine (`travelled` sans un `l`) est comptée « laissée telle quelle ».

## Phrases neutres (5 122 mots)

| Mesure | US | UK |
|---|---|---|
| Tapé juste, gardé tel quel | 99,9 % | 99,9 % |
| Une faute : mot voulu rétabli | 33,6 % | 33,6 % |
| Une faute : laissée telle quelle | 62,6 % | 62,7 % |
| Une faute : autre mot | 3,7 % | 3,7 % |
| Mot voulu dans la barre, 2 lettres manquantes | 88,2 % | 88,2 % |
| Mot suivant dans les 3 premiers | 23,1 % | 23,1 % |

Même décision à l'espace pour 5 112 mots sur 5 122 (99,8 %) ; même décision et même barre pour 5 043 (98,5 %).

## Fréquences

Sans report, `favourite` n'aurait presque que l'a priori de son niveau SCOWL face aux occurrences de `favorite`. Les occurrences de la graphie américaine appariée sont ajoutées à la forme britannique (`docs/DATA.md`) : `favourite` 3 896 (`favorite` en US : 3 316), `colour` 2 407 (`color` : 2 018), `centre` 1 897 (`center` : 1 560).

Table : 4 145 couples, 543 formes américaines sans équivalent. Les plus fréquentes dans le corpus : `mom` (2 053), `afterward` (1 045), `analog` (1 011), `advisor` (537), `analyzes` (512). L'équivalent britannique existe souvent dans les listes communes (`mum`, `afterwards`, `analogue`, `adviser`) mais ne reçoit pas leurs occurrences.

## Taille et chargement

| Mesure | Valeur |
|---|---|
| `en-GB.nglx` dans l'APK (non compressé) | 1 370 674 octets |
| `en-GB.variants.tsv` dans l'APK de publication (compressé) | 25 786 octets (103 056 bruts) |
| Ajout total | environ 1,40 Mo, soit 6 % de l'APK `fdroid` de publication (23,39 Mo) |
| Chargement `en.nglx` / `en-GB.nglx` (médiane de 21, fichier en cache) | 0,31 ms / 0,24 ms |
| Lecture de la table des graphies (UK seulement) | 4,5 ms |

## Limites

- Graphies en `-ize`, admises au Royaume-Uni (listes SCOWL `british_z`, non utilisées) : absentes du lexique UK, elles peuvent y être corrigées en `-ise`.
- Une forme américaine tapée en UK n'est plus un mot connu et peut être corrigée (`mom` compris).
- Appariement par réécriture de lettres : incomplet, et non relu couple par couple.
- Le juge et le second avis neuronaux en UK sont couverts par des tests avec un petit modèle ; leur effet n'est pas mesuré avec `en.nglm`.
- Lexique britannique absent des paquets de dictionnaires (§10.7).
- Temps de chargement et réglage à vérifier sur appareil.
