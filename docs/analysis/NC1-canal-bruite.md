# NC1 : corriger plus de fautes de frappe avec le contexte et la position des taps

Mesure hors ligne (`./gradlew :tools:analyzeNoisy`, 13 décembre 2026) de l'idée suivante : choisir le mot voulu d'après
sa probabilité dans le contexte **et** la proximité des taps avec ses lettres (`srmzib` → `demain`). Aucun changement du
moteur : seul `:tools` est touché. Résultats bruts : `build/analysis/NC1-noisy-results.md`.

## 1. Ce que le moteur fait déjà

`CandidateSource` est un canal bruité à **distance d'édition 1** : score = poids(édition) × fréquence(mot), le poids d'une
substitution venant de la position réelle du tap (`SpatialSubstitution`, #53). Le modèle neuronal ne fait que **reclasser**
au plus 20 candidats déjà trouvés. La distance 2 est prévue au §10.4 mais jamais implémentée (`M2-engine.md`).

## 2. Méthode

- Corpus de **test** FR (AZERTY) et EN (QWERTY), 3 000 phrases par langue et par σ ; frappes simulées par `GaussianTapModel`
  avec σ = 0,25 et 0,35 (fraction de touche ; 0,2 = mesures M52). Substitutions de proximité seulement.
- Décodeur NC1 (`nextglyph.tools.analysis.noisy`) : recherche en faisceau (200) dans le trie du lexique, mots de même longueur
  que le texte tapé, jusqu'à 3 lettres fausses ; score = ln P(mot | précédent) + Σ ln P(tap | lettre). A priori = 0,7 bigramme
  + 0,3 unigramme. Il **connaît le σ réel** (cas favorable). Probabilité a posteriori face à l'hypothèse « le texte tapé est
  déjà voulu, hors lexique » : `ln 0,03 − (longueur + 1) × h + Σ ln P(tap | lettre tapée)`, où `h` (≈ 1,5 nat par lettre) est le
  coût moyen d'une lettre d'un mot du lexique, mesuré sur le corpus (même échelle que `ln P(mot)`). Correction automatique si
  cette probabilité atteint un seuil τ.
- Référence : `Predictor.decide` du moteur actuel, mêmes frappes, mêmes mots précédents.
- Seuls les textes tapés **hors lexique** sont corrigeables (cas 1 du §5.5 : un mot valide n'est jamais corrigé). Cela exclut
  17 à 18 % des mots faussés (la faute produit un autre mot du lexique).
- Mots hors lexique **tapés justes** : tous ceux de 40 000 phrases (4 299 EN, 1 565 FR), pour mesurer les fausses corrections.
- Volet C (mode extrême, disposition classique) : 6 000 mots par langue et par σ, ensemble actif de la spec (1 − ε, ε = 0,2 %)
  contre un ensemble élargi aux continuations des préfixes voisins pondérés (κ = 0,1 ; 0,3 ; 1).

## 3. Résultats (bigramme, τ = 0,9 sauf mention)

| Cas | Moteur actuel (Normale) | Canal bruité d ≤ 2 ou 3 |
|---|---|---|
| 1 lettre fausse, bon mot en tête / dans les 3 | 91-94 % / 98-99,5 % | 98-99,8 % / 100 % |
| 1 lettre fausse, corrigé automatiquement (faux) | 48-71 % (0-0,9 %) | 58-64 % (0-0,1 %) ; à τ = 0,95 : 50-55 % (0 %) |
| 2 lettres fausses, bon mot en tête / dans les 3 | < 1 % | 96-98 % / 99,9-100 % |
| 2 lettres fausses, corrigé automatiquement (faux) | 0 % (8-14 % changés à tort) | 47-52 % (0-0,1 %) ; à τ = 0,95 : 40-46 % |
| 3 lettres fausses (d ≤ 3), en tête / dans les 3 | 0 % | 70-91 % / 73-93 % |
| 3 lettres fausses, corrigé automatiquement (faux) | 0 % (3-5 % changés à tort) | 32-40 % (0-1,4 %) ; à τ = 0,95 : 27-36 % (0-0,2 %) |
| Hors lexique tapé juste, changé à tort | 9-17 % (dont 1-1,5 % de complétions) | 0-0,4 % (τ = 0,9), 0-0,3 % (0,95) |
| Espace oubliée + 1 lettre fausse, bon résultat en tête / dans les 3 | 0 % (10-14 % changés à tort) | 91-96 % / 99-100 % ; correction automatique 14-20 % (faux 0,2-0,4 %) |
| Espace sur n, b, v ou c + 1 lettre fausse, en tête / dans les 3 | 0 % (8-14 % changés à tort) | 95-98 % / 99,7-100 % ; automatique 14-21 % (faux ≈ 0,1 %) |

Lecture :

1. **À 2 fautes, le gain est net, y compris en correction automatique** : le moteur actuel ne corrige jamais et change à tort
   8-14 % des mots ; le canal bruité corrige à peu près un mot sur deux avec au plus 0,1 % d'erreurs. Le bon mot est presque
   toujours dans les 3 premiers (barre de suggestions).
2. **À 1 faute, le gain est surtout dans la sûreté** : le moteur corrige autant (48-71 %) mais se trompe jusqu'à 0,9 % (FR), le
   canal bruité 0-0,1 %. Le classement passe de 91-94 % à 98-99,8 % en tête.
3. **Les 3 lettres fausses sont atteignables seulement avec d ≤ 3** (d ≤ 2 : 0 %). Environ un mot sur trois est alors corrigé
   automatiquement à τ = 0,9, avec 0 à 1,4 % d'erreurs ; à τ = 0,95 l'erreur reste sous 0,2 %.
4. **Le moteur actuel change 9-17 % des mots hors lexique tapés justes** (noms propres, rares, étrangers). À vérifier : la
   mesure n'a ni dictionnaire personnel ni refus appris, qui réduisent ce taux en usage réel. Le décodeur NC1 les touche très
   peu (0-0,4 %) grâce à l'hypothèse « déjà voulu ».
5. **Espaces** : sans faute, le moteur actuel corrige 83-97 %. Avec une faute en plus, il ne corrige jamais et se trompe
   8-14 % ; le décodeur propose le bon texte en tête 91-98 % du temps et le corrige automatiquement 14-21 % du temps.

**Correction du 14 décembre 2026.** La première version de ce rapport (PR #101) était fausse sur un point : le score des mots du
lexique omettait leur fréquence (`ln P(mot)` retranchée par erreur), ce qui sous-estimait fortement le décodeur (en tête à
2 fautes : 89-93 % au lieu de 96-98 % ; correction automatique à τ = 0,9 : 19-25 % au lieu de 47-52 %). La fréquence est
rétablie et l'hypothèse « déjà voulu » est mise à la même échelle (voir §2). Les conclusions qualitatives sont inchangées, les
gains sont plus grands.

## 4. Mode extrême (disposition classique)

Un mot est **bloqué** quand la lettre voulue est inactive après un préfixe faux mais connu.

| σ | Langue | Bloqués (spec) | Bloqués (κ = 0,1) | Mots finis faux (spec → κ = 0,1) | Lettres actives (spec → κ = 0,1) |
|---|---|---|---|---|---|
| 0,25 | EN | 4,3 % | 0,4 % | 3,9 % → 7,9 % | 9,8 → 10,6 |
| 0,35 | EN | 15,8 % | 3,4 % | 13,9 % → 27,1 % | 10,2 → 11,1 |
| 0,25 | FR | 5,3 % | 0,7 % | 3,0 % → 7,5 % | 7,1 → 7,6 |
| 0,35 | FR | 16,2 % | 4,0 % | 9,6 % → 22,1 % | 7,3 → 7,9 |

Élargir l'ensemble actif supprime la plupart des blocages pour ≈ 8 % de lettres actives en plus (κ = 0,1 donne presque tout
le gain, κ = 1 n'ajoute guère). Contrepartie : les mots qui étaient bloqués se terminent faux, et c'est la correction à
l'espace (ci-dessus) qui doit alors les rattraper. Les deux sont à décider ensemble.

## 5. Limites (à lire avant d'en tirer une règle)

- **Frappes simulées** par un bruit gaussien de substitution, que le décodeur connaît exactement. Les vraies fautes
  comprennent omissions, ajouts, inversions, erreurs phonétiques ; elles ne sont pas mesurées ici.
- Le décodeur n'est testé qu'à **même longueur** : les omissions/ajouts restent traités par le moteur actuel (distance 1).
- **Pas de modèle neuronal** dans cette mesure (n-grammes seuls) ; il peut s'ajouter en reclassement des 20 premiers.
- Prior « déjà voulu » (3 %), échelle `h` des mots hors lexique et prior de coupure (1 %) fixés sans calibrage fin ; les résultats
  y sont sensibles (une première version trop pessimiste ou trop optimiste changeait les fausses corrections d'un facteur 10).
- Mode extrême : décodage simplifié (sans géométrie en pixels, sans modèle spatial appris), l'utilisateur ne corrige jamais.
- Comparaison à σ égal pour les deux méthodes ; le moteur actuel ne connaît pas σ (il utilise ses constantes).

## 6. Recommandation

1. **Barre de suggestions d'abord** : afficher dans la barre les 3 meilleurs mots du canal bruité d ≤ 3 (ou d ≤ 2 d'abord)
   pour les textes tapés hors lexique, sans changer la correction automatique. Risque nul pour le taux d'annulation.
2. **Correction automatique ensuite**, à τ ≥ 0,95 d'abord, après calibrage sur les compteurs de #36 (annulations) : la mesure
   donne des corrections justes en nombre appréciable (≈ 40-55 % à 1 ou 2 fautes) pour au plus 0,1 % d'erreurs.
3. **Tester sur téléphone** les 1-2 vrais cas de fautes lourdes avant de coder (le gain dépend de la part réelle de fautes
   à 2-3 lettres, que la simulation ne donne pas).
4. **Mode extrême** : élargir l'ensemble actif avec κ ≈ 0,1 est peu coûteux en taille d'ensemble ; à relier au point 1.
