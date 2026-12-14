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
  + 0,3 unigramme. Il **connaît le σ réel** (cas favorable). Probabilité a posteriori face à une hypothèse « le texte tapé est
  déjà voulu » (prior 3 %). Correction automatique si cette probabilité atteint un seuil τ.
- Référence : `Predictor.decide` du moteur actuel, mêmes frappes, mêmes mots précédents.
- Seuls les textes tapés **hors lexique** sont corrigeables (cas 1 du §5.5 : un mot valide n'est jamais corrigé). Cela exclut
  17 à 18 % des mots faussés (la faute produit un autre mot du lexique).
- Mots hors lexique **tapés justes** : tous ceux de 40 000 phrases (4 299 EN, 1 565 FR), pour mesurer les fausses corrections.
- Volet C (mode extrême, disposition classique) : 6 000 mots par langue et par σ, ensemble actif de la spec (1 − ε, ε = 0,2 %)
  contre un ensemble élargi aux continuations des préfixes voisins pondérés (κ = 0,1 ; 0,3 ; 1).

## 3. Résultats (bigramme, τ = 0,9 sauf mention)

| Cas | Moteur actuel (Normale) | Canal bruité d ≤ 2 ou 3 |
|---|---|---|
| 1 lettre fausse, bon mot en tête / dans les 3 | 91-94 % / 98-99 % | 95-99 % / 99,5-100 % |
| 1 lettre fausse, corrigé automatiquement (faux) | 48-71 % (0,02-0,9 %) | 30-40 % (0-0,05 %) ; à τ = 0,8 : 50-62 % (0,03-0,23 %) |
| 2 lettres fausses, bon mot en tête / dans les 3 | < 1 % | 85-93 % / 98-99,8 % |
| 2 lettres fausses, corrigé automatiquement (faux) | 0 % (8-14 % changés à tort) | 19-25 % (0-0,19 %) |
| 3 lettres fausses (d ≤ 3), en tête / dans les 3 | 0 % | 62-86 % / 71-93 % |
| 3 lettres fausses, corrigé automatiquement (faux) | 0 % (3-5 % changés à tort) | 11-13 % (0-0,3 %) |
| Hors lexique tapé juste, changé à tort | EN 9-10 % ; FR 17 % (+ 1-1,5 % de complétions) | EN 0,9 % (τ = 0,9), 0,35 % (0,95) ; FR 0,26 % (0,9), 0,06 % (0,95) à σ = 0,25 ; EN σ = 0,35 : 3 % (0,9), 1,2 % (0,95) |
| Espace oubliée + 1 lettre fausse, bon résultat en tête / dans les 3 | 0 % (10-14 % changés à tort) | 68-90 % / 87-98 % ; correction automatique : 0,4-2,3 % (faux 0,2-1 %) |
| Espace sur n, b, v ou c + 1 lettre fausse, en tête / dans les 3 | 0 % (8-14 % changés à tort) | 88-97 % / 98-100 % ; automatique 0,2-2,7 % (faux 0,08-0,2 %) |

Lecture :

1. **Le gain principal est le classement, pas la correction automatique.** À 2 fautes, le bon mot est dans les 3 premiers dans
   98-99,8 % des cas : c'est la barre de suggestions qui en profite. La correction automatique reste modeste (≈ 20 %) pour
   rester sous 0,2 % d'erreurs.
2. **À 1 faute, le gain est faible** : à fausses corrections égales (≈ 0,03 %) on gagne ≈ 5 points de corrections justes en EN
   σ = 0,25 (61,9 % contre 57,2 %). En FR le moteur actuel corrige plus (71 %) mais se trompe 20 fois plus (0,6 % contre 0,03 %).
3. **Les 3 lettres fausses sont atteignables seulement avec d ≤ 3** (2 lettres : 0 %, à tort 1-3 %). Un d ≤ 2 mal réglé change
   des mots à tort ; un d ≤ 3 est nécessaire pour en tirer parti.
4. **Le moteur actuel change 9-17 % des mots hors lexique tapés justes** (noms propres, rares, étrangers), hors complétions.
   À vérifier avant d'aller plus loin : la mesure n'a ni dictionnaire personnel ni refus appris, qui réduisent ce taux
   en usage réel. Le décodeur NC1 est bien plus prudent grâce à l'hypothèse « déjà voulu » (voir limites).
5. **Espaces** : sans faute, le moteur actuel corrige 83-97 % (le décodeur NC1, calibré plus bas, corrige 0 % automatiquement :
   il ne dépasse pas τ avec un prior de coupure de 1 %). Avec une faute en plus, le moteur actuel ne corrige jamais et se
   trompe 8-14 % ; le décodeur propose le bon texte en tête 68-97 % du temps mais ne l'impose presque jamais.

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
- Prior « déjà voulu » (3 %) et prior de coupure (1 %) fixés sans calibrage fin.
- Mode extrême : décodage simplifié (sans géométrie en pixels, sans modèle spatial appris), l'utilisateur ne corrige jamais.
- Comparaison à σ égal pour les deux méthodes ; le moteur actuel ne connaît pas σ (il utilise ses constantes).

## 6. Recommandation

1. **Barre de suggestions d'abord** : afficher dans la barre les 3 meilleurs mots du canal bruité d ≤ 3 (ou d ≤ 2 d'abord)
   pour les textes tapés hors lexique, sans changer la correction automatique. Risque nul pour le taux d'annulation.
2. **Correction automatique ensuite**, seulement à τ ≥ 0,95, après calibrage sur les compteurs de #36 (annulations).
3. **Tester sur téléphone** les 1-2 vrais cas de fautes lourdes avant de coder (le gain dépend de la part réelle de fautes
   à 2-3 lettres, que la simulation ne donne pas).
4. **Mode extrême** : élargir l'ensemble actif avec κ ≈ 0,1 est peu coûteux en taille d'ensemble ; à relier au point 1.
