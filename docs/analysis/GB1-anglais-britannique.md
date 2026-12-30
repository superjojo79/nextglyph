# GB1 : variante britannique de l'anglais (issue #81)

Mesures du 2026-12-30, sur PC (JVM). Aucun essai sur téléphone.

Commande : `./gradlew :tools:analyzeBritish` (rapport brut, moitiés A et B : `tools/build/analysis/GB1-results.md`). Le prédicteur, le lexique et le modèle de mot suivant sont ceux de l'application ; sauf mention contraire les frappes n'ont **pas de position** (le décodeur à canal bruité et le juge neuronal n'interviennent pas). Les lignes « avec positions » placent chaque frappe au centre de la touche tapée : le décodeur à canal bruité intervient, le juge neuronal non.

## Protocole

- Phrases de test anglaises de Tatoeba (203 496, non utilisées pour les fréquences ni les modèles), dans un ordre mélangé déterministe, partagées en une moitié A (réglage) et une moitié B (évaluation). **Les chiffres ci-dessous sont ceux de la moitié B** ; ceux de la moitié A sont voisins.
- « Avant » : lexique et table reconstruits avec les seuls motifs généraux (`BritishVariant.GENERAL_RULES`) ; « après » : ce qui est livré.
- Mots d'au moins 4 lettres, sans apostrophe. Une faute par mot (voisine, lettre oubliée ou inversion), tirée avec une graine fixe.
- Toutes les formes propres au britannique de SCOWL sont mesurées, appariées ou non : 4 479, dont 3 873 en minuscules sans apostrophe.

**Ce que la moitié B ne garantit pas.** Le partage a été fait après l'écriture des règles. Les règles tardives (`WORD_RULES`, `CORPUS_RULES`) ont été choisies en lisant les formes restées sans équivalent, les faux couples (`EXCLUDED_BRITISH`) en relisant les listes et les essais de relecture sur tout le corpus. B n'est donc pas un jeu aveugle ; la colonne « avant » et la séparation des mots ci-dessous montrent ce que les règles tardives apportent.

## Formes propres au britannique (509 mots)

| Mesure | US | UK avant | UK après |
|---|---|---|---|
| Tapé juste, gardé tel quel à l'espace | 54,6 % | 100,0 % | 100,0 % |
| Tapé juste, remplacé par la graphie américaine | 36,0 % | 0,0 % | 0,0 % |
| Une faute : mot voulu rétabli | 0,4 % | 37,1 % | 37,3 % |
| Une faute : changée en la graphie américaine | 7,1 % | 0,0 % | 0,0 % |
| Une faute : laissée telle quelle | 83,7 % | 60,7 % | 60,5 % |
| Une faute : autre mot | 8,8 % | 2,2 % | 2,2 % |
| Une faute, avec positions : mot voulu rétabli | 0,6 % | 8,8 % | 8,8 % |
| Une faute, avec positions : autre mot | 2,2 % | 1,6 % | 1,6 % |
| Mot voulu dans la barre, 2 lettres manquantes | 0,0 % | 84,7 % | 84,7 % |
| Mot suivant dans les 3 premiers | 0,0 % | 5,1 % | 5,9 % |

Une faute qui produit la graphie américaine (`travelled` sans un `l`) est comptée « laissée telle quelle » : cette graphie est admise, elle n'est donc plus corrigée.

### Selon les règles en cause

| Mesure (moitié B) | Mots n'ayant servi à aucune règle tardive (468), avant → après | Mots appariés seulement par les règles tardives (41), avant → après |
|---|---|---|
| Tapé juste, gardé | 100,0 → 100,0 % | 100,0 → 100,0 % |
| Une faute : mot voulu rétabli | 41,2 → 41,2 % | 48,8 → 48,8 % |
| Mot voulu dans la barre | 86,1 → 85,8 % | 68,4 → 71,1 % |
| Mot suivant dans les 3 premiers | 5,6 → 5,6 % | 0,0 → 9,8 % |

Les règles tardives portent l'appariement de 3 922 à 4 051 formes. Leur effet se limite à la traduction du modèle de mot suivant et aux fréquences des mots visés ; l'essentiel vient du lexique.

## Noms propres (majuscule hors début de phrase, 1 965 mots)

| Mesure | US | UK |
|---|---|---|
| Tapé juste, gardé tel quel | 98,6 % | 98,6 % |
| Une faute : mot voulu rétabli | 24,2 % | 24,2 % |
| Une faute : autre mot | 1,2 % | 1,3 % |
| Une faute, avec positions : autre mot | 0,3 % | 0,4 % |
| Mot voulu dans la barre, 2 lettres manquantes | 78,4 % | 78,0 % |

## Graphies admises

| Mesure | `-ize` US (641) | `-ize` UK | Autres US (1 943) | Autres UK |
|---|---|---|---|---|
| Tapé juste, gardé tel quel | 100,0 % | 100,0 % | 99,6 % | 100,0 % |
| Une faute : mot voulu rétabli | 44,8 % | voir ci-dessous | 26,9 % | 3,0 % |
| Une faute : autre mot | 0,8 % | voir ci-dessous | 2,0 % | 9,8 % |
| dont la forme de la variante | 0,0 % | voir ci-dessous | 0,4 % | 2,5 % |
| Une faute, avec positions : mot voulu rétabli | 18,4 % | voir ci-dessous | 9,1 % | 2,0 % |
| Une faute, avec positions : autre mot | 0,8 % | voir ci-dessous | 1,3 % | 3,4 % |
| Mot voulu dans la barre, 2 lettres manquantes | 96,1 % | 0,0 % (la barre propose `-ise`) | 88,6 % | 42,6 % |

Faute sur un mot en `-ize` en variante UK : **44,9 % corrigés vers la forme en `-ise`**, 0,0 % vers `-ize`, 54,3 % laissés, 0,8 % vers un autre mot (sans positions). Avec positions, 42,9 % changent de mot, forme en `-ise` comprise.

Les « autres » graphies comprennent désormais toutes les formes américaines appariées (`color`, `armor`). Leur prix : elles ne sont pas proposées, une faute sur elles n'est presque jamais rétablie et va plus souvent ailleurs, avec (1,3 → 3,4 %) comme sans positions (2,0 → 9,8 %).

## Phrases neutres (1 500 phrases, 5 115 mots)

| Mesure | US | UK |
|---|---|---|
| Tapé juste, gardé tel quel | 99,9 % | 99,9 % |
| Une faute : mot voulu rétabli | 33,9 % | 33,8 % |
| Une faute : autre mot | 3,8 % | 3,8 % |
| Mot voulu dans la barre, 2 lettres manquantes | 89,0 % | 89,0 % |
| Mot suivant dans les 3 premiers | 24,8 % | 24,8 % |

Même décision à l'espace pour 5 109 mots sur 5 115 (99,9 %) ; même décision et même barre pour 5 043 (98,6 %).

## Fréquences

Sans report, `favourite` n'aurait presque que l'a priori de son niveau SCOWL face aux occurrences de `favorite`. Les occurrences de la graphie américaine appariée sont ajoutées à la forme britannique (`docs/DATA.md`).

## Taille et chargement

| Mesure | Valeur |
|---|---|
| `en-GB.nglx` dans l'APK (non compressé) | 1 373 914 octets |
| `en-GB.variants.tsv` et `en-GB.accepted.tsv` dans l'APK de publication (compressés) | 52 398 octets (209 586 bruts) |
| APK `fdroid` de publication | 23 423 718 octets, dont environ 1,43 Mo (6 %) pour la variante britannique |
| Chargement `en.nglx` / `en-GB.nglx` (JVM, médiane de 21, fichier en cache) | 0,26 ms / 0,42 ms |
| Lecture des deux tables (UK seulement) | 12,4 ms |

## Limites

- Appariement par réécriture de lettres : incomplet. Les couples des règles courtes ont été relus, pas tous les couples.
- Une graphie américaine sans variante britannique dans SCOWL (`mom`) est gardée telle quelle en UK, jamais changée en `mum`.
- Une graphie américaine appariée tapée juste en UK (`gray`, `honor`, `armor`, `airplane`) est gardée telle quelle : `armor` ne devient plus seul `armour`, seulement offert dans la barre.
- Un mot à majuscule connu de SCOWL comme nom ou abréviation n'est pas traduit, même en début de phrase (`Mold` reste `Mold`).
- Le juge et le second avis neuronaux en UK sont couverts par des tests avec un petit modèle ; leur effet n'est pas mesuré avec `en.nglm`.
- Lexique britannique absent des paquets de dictionnaires (§10.7).
- Sur des fautes de frappe en phrase française, français + anglais britannique peut insérer un autre mot que français + américain dans de rares cas : 11 sur 1 068 fautes d'un échantillon volontairement défavorable (par exemple `ambisnces` → « ambiences »). Mesure de la relecture, non reproduite ici.
- Temps de chargement et réglage à vérifier sur appareil.
