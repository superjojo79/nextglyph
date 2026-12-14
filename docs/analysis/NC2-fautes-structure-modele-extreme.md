# NC2 : fautes de structure, modèle spatial du mode extrême, entraînement guidé

Mesure hors ligne (`./gradlew :tools:analyzeNc2`, 14 décembre 2026), suite de NC1 (`NC1-canal-bruite.md`, corrigé le même jour).
Aucun changement du moteur ni du clavier : seul `:tools` est touché. Résultats bruts : `build/analysis/NC2-results.md`.
Les plages ci-dessous couvrent les quatre configurations FR (AZERTY) et EN (QWERTY) × σ réel 0,25 et 0,35 ; 3 000 phrases de
test par configuration. Le décodeur suppose σ = 0,30 : il se trompe toujours un peu.

## 1. Volet 1 : le décodeur résiste-t-il à un utilisateur moins idéal ?

**Méthode.** Trois utilisateurs simulés tapent les mots du corpus de test : (a) substitutions de proximité seules (NC1) ;
(b) + fautes de **structure** : lettre sautée (1 %), frappe en trop sur la touche voisine (1 %), deux lettres inversées (0,5 %),
par lettre voulue ; (c) + une **habitude de visée** par lettre (décalage tiré à σx = 0,10 touche, σy = 0,06 rangée), que le
décodeur ignore. Le décodeur NC2 (`EditDecoder`) ajoute au décodeur de NC1 les trois fautes de structure (pénalité 0,008, 0,008
et 0,004 par faute) ; avec ces pénalités à zéro, il retrouve exactement NC1 (test croisé). Mots hors lexique seulement (cas 1),
a priori = 0,7 bigramme + 0,3 unigramme, hypothèse « déjà voulu » comme dans NC1 corrigé.

**Résultats (utilisateur b, toutes les fautes corrigeables, bigramme).**

| Méthode | Bon mot en tête | Dans les 3 | Corrigé automatiquement à τ = 0,9 (faux) |
|---|---|---|---|
| Moteur actuel (Normale) | 46-71 % | 50-77 % | 25-52 % (**2,3-6,2 %**) |
| NC1, substitutions seules d ≤ 2 | 71-73 % | 72-75 % | 36-47 % (0,1-0,4 %) |
| NC2, éditions d ≤ 2 | 78-93 % | 82-97 % | 37-52 % (0,2-0,5 %) |
| NC2, éditions d ≤ 3 | 88-96 % | 93-99 % | 40-53 % (0,1-0,4 %) |

Par sorte de faute (utilisateur b, NC1 → NC2 d ≤ 2, bon mot en tête) :

| Faute | Moteur actuel | NC1 | NC2 d ≤ 2 | NC2, correction automatique à τ = 0,9 (faux) |
|---|---|---|---|---|
| Lettre sautée | 48-60 % | 0 % | 74-84 % | 8-15 % (0-0,6 %) |
| Frappe en trop | 73-85 % | 0 % | 95-96 % | 22-32 % (0-0,2 %) |
| Deux lettres inversées | 41-67 % | 19-30 % | 68-88 % | 6-15 % (0-1,9 %) |
| Plusieurs sortes de fautes (NC2 d ≤ 3) | 4-8 % | 0-1,4 % | 61-83 % | 10-18 % (0,4-1,3 %) |

Les mots hors lexique tapés justes sont changés à tort par le moteur actuel dans 5-21 % des cas (sans dictionnaire personnel),
par NC2 dans 0-0,7 % à τ = 0,9 (0-0,5 % à 0,95), comme NC1.

**Habitude de visée ignorée ou connue.** L'ignorer coûte peu avec ce niveau de décalage (la bonne réponse en tête varie de
moins d'un point). La connaître (modèle spatial appris, comme #30) ajoute environ 2 points de corrections automatiques à τ = 0,9
(38-53 % contre 36-50 %) sans toucher au classement.

**Lecture.**
1. **Les fautes de structure sont le gros trou de NC1** : sans elles, le décodeur est excellent ; avec elles, il ne trouve
   jamais une lettre sautée ou en trop. Le décodeur à éditions comble ce trou (de 71 % à 78-93 % en tête sur l'ensemble).
2. **Le moteur actuel gère déjà un peu les lettres sautées et les frappes en trop** (distance 1) mais se trompe environ 10 fois plus
   en correction automatique (2,3-6,2 % contre 0,1-0,5 %).
3. **d ≤ 3 apporte** surtout pour les mots à plusieurs fautes (en tête 61-83 % contre 40-71 % à d ≤ 2) au prix d'un calcul plus
   long (à mesurer sur le téléphone avant toute décision).

## 2. Volet 2 : un modèle spatial propre au mode extrême

**Méthode.** Un utilisateur simulé a une habitude de visée par lettre en mode normal, et une habitude en mode extrême qui ne lui
ressemble qu'à moitié (corrélation 0,5 : autre posture et autre disposition). Il tape 2 000 mots en mode extrême sur la disposition
classique (ensemble actif de la spec, 1 − ε avec ε = 0,2 %), 30 utilisateurs par configuration, mêmes mots et mêmes tirages pour
tous les modèles. Le décodeur des zones lit un modèle spatial :
aucun ; l'habitude du **mode normal** reprise telle quelle ; l'habitude **exacte** du mode extrême (borne haute) ; un modèle **appris**
des premières lettres (rien n'y est filtré), des lettres actives voisines (une voisine active à moins de 1,5 touche : vraie
discrimination), des deux, ou de toutes les frappes (borne haute). Étiquette : la lettre du mot final, après le mot terminé
sans blocage (l'utilisateur corrige ce qui doit l'être) ; la sélection des frappes ne dépend jamais de l'endroit où le doigt est tombé.
Le modèle est une moyenne tirée vers zéro (poids de départ de 10 frappes). Deux amplitudes de décalage : ×1 (σx 0,10, σy 0,06) et ×2.

**Résultats (moyenne des quatre configurations ; lettres décodées fausses, %).**

| Décalages | Modèle spatial | 0-100 mots | 100-300 | 300-1000 | ≥ 1000 |
|---|---|---|---|---|---|
| ×1 | aucun | 6,47 | 6,64 | 6,41 | 6,45 |
| ×1 | habitude du mode normal reprise | 6,59 | 6,65 | 6,41 | 6,42 |
| ×1 | exacte (borne haute) | 5,95 | 6,13 | 5,89 | 5,91 |
| ×1 | appris : premières lettres + voisines | 6,44 | 6,36 | 5,96 | 5,94 |
| ×2 | aucun | 9,27 | 9,46 | 9,05 | 9,07 |
| ×2 | habitude du mode normal reprise | 9,41 | 9,47 | 9,13 | 9,15 |
| ×2 | exacte (borne haute) | 6,95 | 7,23 | 6,85 | 6,95 |
| ×2 | appris : premières lettres seules | 8,87 | 8,33 | 7,39 | 7,17 |
| ×2 | appris : voisines seules | 8,62 | 8,01 | 7,15 | 7,07 |
| ×2 | appris : premières lettres + voisines | 8,47 | 7,67 | 7,00 | 6,97 |
| ×2 | appris : toutes les frappes (borne haute) | 8,23 | 7,62 | 6,96 | 6,97 |

Mots **bloqués** (×2) : 17,6 % sans modèle, 14,1 % avec le modèle appris (premières lettres + voisines) à partir de 300 mots ;
mots finis faux : 11,6 % → 9,2 %. Avec des décalages ×1, les gains sont d'environ 8 % relatifs (6,45 → 5,94 % de lettres fausses).

**Lecture.**
1. **Le modèle propre au mode apporte un gain réel mais modéré** : de 8 % (décalages faibles) à 23 % (décalages doubles) de lettres
   fausses en moins, et environ 20 % de mots bloqués en moins avec des décalages doubles. Il dépend donc de l'ampleur réelle de tes
   décalages, que seule ta carte de densité réelle (#46) peut donner.
2. **Reprendre l'habitude du mode normal ne sert à rien** avec une ressemblance de 0,5 (légèrement négatif) : l'idée d'un modèle
   propre au mode est justifiée.
3. **Les deux sources d'apprentissage proposées marchent**, à peu près à égalité (voisines seules 7,07 %, premières lettres seules
   7,17 %), et ensemble elles rejoignent la borne haute « toutes les frappes » (6,97 %) à partir de 300 mots environ.
   **Il faut 100 à 300 mots avant de voir le gain**, d'où l'intérêt d'un démarrage plus rapide (volet 3).
4. **Hypothèse forte** : l'étiquette du mot final est connue (l'utilisateur corrige). Elle est vraie dans le cas des mots validés
   sans annulation ; elle ne l'est plus pour un mot abandonné.

## 3. Volet 3 : entraînement guidé

Avant l'usage, l'utilisateur recopie N mots (σ et décalages × 0,8, chaque frappe comptant pour une demi-frappe), toutes les
frappes étant étiquetées, puis il tape normalement avec les deux sources d'apprentissage.

| Décalages ×2 | 0-100 mots | 100-300 | 300-1000 |
|---|---|---|---|
| Sans entraînement | 8,47 | 7,67 | 7,00 |
| 20 mots | 8,20 | 7,63 | 7,00 |
| 50 mots | 7,88 | 7,57 | 6,98 |
| 100 mots | 7,61 | 7,52 | 6,96 |

L'entraînement **raccourcit la période de démarrage** (7,61 % contre 8,47 % sur les 100 premiers mots avec 100 mots recopiés,
contre 9,27 % sans aucun modèle) mais ne change rien ensuite : à 300 mots, l'usage normal a rattrapé. Le gain est plus net
pour un utilisateur qui s'entraîne pendant plusieurs minutes avant d'écrire pour de vrai. Le biais « recopie contre composition »
n'est pas simulé ici (facteur 0,8 supposé).

## 4. Limites

- **Disposition classique seulement** pour le volet 2 : la grille alphabétique demande sa propre disposition de simulation
  (le code est le même, la géométrie diffère).
- Habitudes de visée **tirées au hasard** (gaussiennes indépendantes par lettre), constantes dans le temps ; pas de fatigue, de
  marche, de dérive ni de ressemblance entre touches voisines. Les amplitudes (×1, ×2) sont des hypothèses, pas des mesures.
- Taux de fautes de structure (1 %, 1 %, 0,5 %) **supposés** : à remplacer par des valeurs mesurées (Typing37K, ta carte de
  densité et les compteurs de #36).
- Étiquette certaine pour tout mot non bloqué (voir ci-dessus) ; les mots bloqués n'apprennent rien.
- Corpus et lexiques de test seulement, pas de dictionnaire personnel ni de refus appris ; les fausses corrections sur les mots
  hors lexique sont donc majorées pour le moteur actuel.
- Pas de modèle neuronal dans cette mesure.

## 5. Recommandations

1. **Auto-correction sûre** (#104) : intégrer le décodeur à éditions d ≤ 2 d'abord ; les fautes de structure ne sont pas un cas
   marginal (sans elles, la correction d'une lettre sautée ou en trop est nulle). Seuil τ ≥ 0,95 ; d ≤ 3 si le coût sur téléphone
   le permet.
2. **Modèle spatial du mode extrême** (#106) : le gain est réel si tes décalages sont de l'ordre de ×1 à ×2 de ceux simulés ; **mesurer
   d'abord tes décalages sur ta carte de densité** avant de coder (étape peu coûteuse : lecture des compteurs de #46).
   Apprentissage par premières lettres + voisines actives, un modèle par disposition, aucune frappe en zone agrandie.
3. **Entraînement** (#107) : utile pour raccourcir le démarrage et obtenir la mesure de vitesse ; à garder facultatif.
