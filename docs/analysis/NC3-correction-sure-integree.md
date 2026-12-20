# NC3 : correction automatique sûre intégrée au moteur (#104)

Mesure du 20 décembre 2026, avec `./gradlew :tools:analyzeNc2 -Pnc2Sentences=1000` : les lignes « moteur actuel (Normale) » de NC2 passent par `Predictor.decide`, donc par le décodeur à canal bruité intégré (`predict.noisy`, spec §10.4). Mêmes utilisateurs simulés, mêmes phrases et mêmes σ réels (0,25 et 0,35) que NC2 ; les plages couvrent FR (AZERTY) et EN (QWERTY). Les mesures de NC2 « avant » sont dans `NC2-fautes-structure-modele-extreme.md`.

## Résultats (utilisateur avec fautes de structure, toutes les fautes corrigeables)

| Indicateur | Moteur avant #104 (NC2) | Moteur avec décodeur (NC3) |
|---|---|---|
| Bon mot en tête | 46-71 % | 53-79 % |
| Corrigé automatiquement (Normale) | 25-52 % | 25-41 % |
| … dont à tort | 2,3-6,2 % | 0,34-0,53 % |
| Mots hors lexique tapés justes changés à tort | 5-21 % | 0,2-2,2 % |

Le moteur ne corrige plus automatiquement que ce que le décodeur confirme : environ 10 fois moins de fausses corrections pour un taux de correction comparable à σ = 0,25 (41 % contre 39-52 %), un peu plus bas à σ = 0,35 (25 %), où les fautes sont plus nombreuses et plus ambiguës. Le bon mot en tête progresse moins que dans le décodeur seul de NC2 (78-93 %) : la barre garde les candidats du moteur quand le décodeur ne dépasse pas son seuil, la v1 ne reclasse pas la barre.

Les 0,2 à 2,2 % de mots hors lexique changés à tort viennent surtout des coupures d'espace et des complétions, que le décodeur ne juge pas (issue #52) ; le décodeur seul de NC2 en change 0 à 0,4 %.

## Coût

Sur PC (JVM, 14 887 textes : fautes et préfixes de mots fréquents, positions de frappe aléatoires) : `Predictor.decide` prend 0,33 ms en médiane, 0,73 ms au 95e centile sans décodeur ; avec (faisceau de 60) 0,47 ms et 1,8 ms. Faisceau de 200 : p95 2,5 ms ; de 30 : 1,4 ms. À mesurer sur le S25 avant de livrer (§11.3 : décision de validation et suggestions sous 2 ms).

## Limites

- Utilisateur simulé (gaussien, σ supposé 0,30) : plafond optimiste.
- Le harnais NC2 passe `previous` sans `context` : le bigramme n'est pas utilisé pour les fautes dans cette mesure ; en usage, le mot précédent est lu par `predict`.
- Un seul réglage de prudence mesuré (Normale).
