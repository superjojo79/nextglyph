# LM2 : validation par espace avec des frappes imprécises

Question : après les premiers essais sur téléphone, l'espace corrige-t-il mieux avec le modèle quand les doigts sont imprécis, et sans remplacer davantage de mots à tort ?

## Méthode

- Commande : `./gradlew :tools:analyzeLmSpaces` (code : `tools/src/main/kotlin/nextglyph/tools/lm/SpaceNoise.kt`, résultats bruts dans `tools/build/analysis/LM2-results.md`). Il faut le modèle dans `tools/lm/data/model/` et les pages de test de LM1.
- Corpus : 3 000 phrases Tatoeba de la partition de test et 3 000 phrases de discussions Wikipédia jamais vues par le modèle (les mêmes que LM1).
- Chaque mot est tapé en entier avec le modèle gaussien `GaussianTapModel` sur l'AZERTY au repos, d'écart type σ (en largeur de touche), puis le moteur décide comme à l'appui sur l'espace, avec les positions des frappes. Les mots précédents de la phrase sont supposés justes. Les tirages sont identiques entre les décisions comparées.
- « Rétablis » : part des mots mal tapés que l'espace remet en place. « Remplacés par un autre » : part des mots mal tapés remplacés par un mot faux. « Bien tapés abîmés » : part des mots sans faute que l'espace change à tort.
- L'avis du modèle est supposé arrivé avant l'espace. Sur le téléphone il est calculé à part : une espace tapée avant lui suit la décision du moteur seul. Le gain réel est donc au plus celui mesuré ici.
- Limites : les dispositions du mode extrême (touches de tailles inégales) ne sont pas simulées ; le texte est en minuscules et sans ponctuation ; les mots validés par un tap dans la barre ne sont pas comptés ; le modèle de frappe gaussien n'est pas calé sur des frappes réelles.

## Défaut trouvé par la mesure

Le moteur peut donner à ses candidats une masse totale légèrement supérieure à 1 (deux lectures d'un même mot). Quand le modèle était presque certain de son favori, celui-ci recevait alors une probabilité supérieure à 1, et le prédicteur rejetait tout l'avis : la décision retombait sur le moteur seul, avec son seuil habituel. La masse redistribuée est maintenant bornée à 1 (`NeuralReranker`, test ajouté). Les chiffres ci-dessous sont mesurés après correction.

## Résultats, prudence normale (seuil 0,95 avec le modèle)

### Tatoeba

| σ | Mots mal tapés | Rétablis : moteur → modèle | Mal tapés remplacés par un autre : moteur → modèle | Bien tapés abîmés : moteur → modèle |
|---|---|---|---|---|
| 0,2 | 7,51 % | 58,06 % → **64,80 %** | 2,97 % → 3,14 % | 0,12 % → 0,11 % |
| 0,25 | 24,70 % | 51,27 % → **56,12 %** | 4,01 % → 4,08 % | 0,09 % → 0,07 % |
| 0,3 | 43,27 % | 39,82 % → **42,28 %** | 4,72 % → 4,99 % | 0,08 % → 0,11 % |
| 0,35 | 58,50 % | 29,61 % → **30,72 %** | 6,22 % → 6,36 % | 0,01 % → 0,03 % |

### Discussions Wikipédia

| σ | Mots mal tapés | Rétablis : moteur → modèle | Mal tapés remplacés par un autre : moteur → modèle | Bien tapés abîmés : moteur → modèle |
|---|---|---|---|---|
| 0,2 | 8,28 % | 55,28 % → **61,59 %** | 3,45 % → 3,29 % | 1,48 % → 1,49 % |
| 0,25 | 27,22 % | 46,05 % → **51,34 %** | 4,08 % → 4,32 % | 1,34 % → 1,32 % |
| 0,3 | 46,95 % | 35,18 % → **38,49 %** | 4,87 % → 4,99 % | 1,18 % → 1,14 % |
| 0,35 | 61,96 % | 25,18 % → **27,14 %** | 5,44 % → 5,59 % | 0,91 % → 0,88 % |

Le modèle rétablit de 1 à 7 points de mots mal tapés en plus. Les remplacements à tort restent au niveau du moteur seul (au plus 0,3 point de plus). Le seuil de 0,95 est conservé.

Un seuil plus bas corrige davantage mais abîme nettement plus : à 0,70 et σ = 0,30 sur Tatoeba, 51,11 % de mots rétablis mais 9,17 % de remplacements à tort (4,72 % avec le moteur seul).

## Prudence « Prudente » : seuil relevé à 0,98

À 0,95, une personne ayant choisi la prudence aurait eu plus de remplacements à tort avec le modèle que sans (par exemple 4,92 % contre 3,91 % à σ = 0,30). À 0,98 :

### Tatoeba

| σ | Mots mal tapés | Rétablis : moteur → modèle | Mal tapés remplacés par un autre : moteur → modèle | Bien tapés abîmés : moteur → modèle |
|---|---|---|---|---|
| 0,2 | 7,51 % | 50,80 % → **59,37 %** | 2,63 % → 2,34 % | 0,10 % → 0,09 % |
| 0,25 | 24,70 % | 43,33 % → **50,54 %** | 3,39 % → 3,21 % | 0,07 % → 0,06 % |
| 0,3 | 43,27 % | 33,38 % → **37,15 %** | 3,91 % → 4,22 % | 0,07 % → 0,09 % |
| 0,35 | 58,50 % | 24,69 % → **26,45 %** | 4,77 % → 5,08 % | 0,01 % → 0,03 % |

### Discussions Wikipédia

| σ | Mots mal tapés | Rétablis : moteur → modèle | Mal tapés remplacés par un autre : moteur → modèle | Bien tapés abîmés : moteur → modèle |
|---|---|---|---|---|
| 0,2 | 8,28 % | 47,28 % → **57,69 %** | 2,87 % → 2,81 % | 1,28 % → 1,32 % |
| 0,25 | 27,22 % | 38,92 % → **46,52 %** | 3,18 % → 3,49 % | 1,16 % → 1,15 % |
| 0,3 | 46,95 % | 29,22 % → **33,99 %** | 3,79 % → 4,07 % | 0,98 % → 1,00 % |
| 0,35 | 61,96 % | 20,59 % → **23,26 %** | 4,21 % → 4,50 % | 0,76 % → 0,76 % |

Les remplacements à tort sont revenus au niveau du moteur prudent (au plus 0,4 point de plus), et le modèle rétablit encore 2 à 10 points de plus.

La prudence « Audacieuse » garde 0,95 : le modèle y remplace moins souvent à tort que le moteur seul, et rétablit entre 1,5 point de moins et 1,9 point de plus.
