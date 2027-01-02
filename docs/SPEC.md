# NextGlyph — Spécification

| | |
|---|---|
| Projet | NextGlyph, clavier adaptatif open source |
| Statut | Brouillon v0.2 |
| Date | 2026-11-19 |
| Licence | Apache-2.0 |
| Plateforme cible | Android, minSdk 26 (Android 8.0) |
| Langues V1 | Français et anglais |
| Hébergement | GitHub |
| Distribution | F-Droid et Google Play |

---

## 1. Vision

Un clavier mobile **compact** qui garde une disposition AZERTY ou QWERTY immédiatement reconnaissable, et qui met en avant, à chaque lettre tapée, les lettres pouvant encore former un mot valide. Les lettres improbables sont atténuées et cèdent une partie de leur espace aux lettres probables.

### 1.1 Objectif principal

**Gagner en vitesse et en place à l'écran, sans perte de confort.**

- *Place* : le profil texte tient sur 3 rangées, barre de suggestions comprise (~150 dp contre ~260 dp pour un clavier standard).
- *Vitesse* : le décodage probabiliste des taps et la validation par espace réduisent les erreurs et les frappes.
- *Confort* : les positions des touches restent stables ; le comportement du clavier est toujours prévisible.

### 1.2 Non-objectifs de la V1

- Saisie par glissement activée par défaut : elle existe après la V1 comme option expérimentale (§5.16).
- iOS (le moteur est toutefois écrit pour rester portable, cf. §11).
- Toute fonctionnalité nécessitant le réseau (seule exception : la recherche à la demande d'une mise à jour des dictionnaires dans la variante Google Play, §2.7 et §10.7).
- Langues autres que le français et l'anglais (l'architecture doit cependant les permettre, cf. §10).
- GIF, presse-papiers avancé (épinglage, synchronisation) ; les émojis (§5.11) et un historique simple du presse-papiers (§5.13) sont couverts.

---

## 2. Principes de conception (invariants)

Ces règles priment sur toute autre considération. Toute fonctionnalité qui les enfreint doit être revue.

1. **Topologie immuable.** Une lettre ne change jamais de rangée et ne dépasse jamais sa voisine. Seules la largeur, l'opacité et la taille du libellé varient.
2. **Déplacement plafonné.** Le centre d'une touche ne s'éloigne jamais de plus de `adapt.maxDisplacement` (défaut : 0,5 largeur de touche au repos) de sa position de repos.
3. **Gel pendant le toucher.** La disposition n'est jamais modifiée tant qu'un doigt est posé. La mise à jour est appliquée après `ACTION_UP`.
4. **Atténuer, jamais désactiver.** Toute lettre reste tapable dans tous les modes du profil texte.
5. **Prévisibilité.** Le clavier montre toujours ce qu'il va faire avant de le faire (ex. : la touche espace affiche le mot qu'elle insérera).
6. **Tout est annulable.** Toute insertion automatique s'annule par un appui sur ⌫ immédiatement après.
7. **Local uniquement.** Aucune donnée ne quitte l'appareil. La variante F-Droid n'a aucune permission `INTERNET`. La variante Google Play la déclare pour la seule mise à jour des dictionnaires (§10.7) : opt-in (réglage désactivé par défaut), à la demande (aucune tâche de fond), sans envoyer autre chose que la requête HTTPS des fichiers publics.
8. **Le champ commande.** Le type du champ (`EditorInfo`) détermine le profil ; ses contraintes (chiffres uniquement, pas de suggestions, incognito) sont strictement respectées.


**Mode extrême (expérimental, §5.15).** Réglage facultatif, désactivé par défaut, qui déroge sciemment aux principes 1, 2 et 4 dans les seuls champs de prose en portrait : une lettre peut s'agrandir dans les cases inactives voisines (1, dans la limite de 0,15 case ; les touches ne bougent pas), les lettres qui ne peuvent pas prolonger le mot sont désactivées (4) et les zones de frappe redistribuées (2 : aucun déplacement du centre, mais la zone réelle d'une lettre déborde de sa case). Les principes 3, 5, 6, 7 et 8 s'appliquent sans exception.
---

## 3. Glossaire

| Terme | Définition |
|---|---|
| Préfixe | Partie du mot en cours située avant le curseur, normalisée (minuscules, sans accents). |
| Continuation | Lettre `c` telle que `préfixe + c` est le début d'au moins un mot du lexique. |
| `P(c \| p)` | Probabilité que la prochaine lettre soit `c` sachant le préfixe `p` et le contexte. |
| Poids relatif `r(c)` | `P(c \| p) / max_x P(x \| p)`, dans [0, 1]. Pilote le rendu. |
| `P(fin \| p)` | Probabilité que le préfixe soit un mot complet. Pilote le rendu de l'espace. |
| Profil | Ensemble de comportements choisi d'après le type du champ (cf. §4). |
| Validation (commit) | Insertion définitive du mot en cours dans le champ. |
| Candidat dominant | Suggestion assez probable pour être insérée par l'espace (cf. §5.5). |
| Espace automatique | Espace insérée par le clavier lors d'une validation, que la ponctuation peut remplacer. |
| Ensemble actif `V(p)` | Mode extrême (§5.15) : plus petit ensemble de lettres de masse cumulée au moins `1 − ε` de `P(· \| p)`, plus les lettres protégées. Les autres lettres sont désactivées. |
| Zone de frappe | Mode extrême : région de la zone des lettres où un tap donne une lettre ; diagramme de Voronoï pondéré des lettres actives. |

---

## 4. Profils de saisie

À chaque `onStartInput` / `onStartInputView`, le clavier lit `EditorInfo.inputType`, `imeOptions` et les drapeaux, puis choisit le premier profil applicable dans cet ordre :

| Priorité | Profil | Détection | Disposition |
|---|---|---|---|
| 1 | Code PIN | `TYPE_CLASS_NUMBER` + `TYPE_NUMBER_VARIATION_PASSWORD` | Pavé numérique, règles « mot de passe » |
| 2 | Numérique | `TYPE_CLASS_NUMBER` | Pavé numérique (§8.1) |
| 3 | Téléphone | `TYPE_CLASS_PHONE` | Pavé téléphone (§8.2) |
| 4 | Date / heure | `TYPE_CLASS_DATETIME` | Pavé date/heure (§8.3) |
| 5 | Mot de passe | `TYPE_TEXT_VARIATION_PASSWORD`, `_WEB_PASSWORD`, `_VISIBLE_PASSWORD` | Classique 6 rangées (§7) |
| 6 | E-mail | `TYPE_TEXT_VARIATION_EMAIL_ADDRESS`, `_WEB_EMAIL_ADDRESS` | Compacte + barre `@ . .com` (§9.1) |
| 7 | URL | `TYPE_TEXT_VARIATION_URI` | Compacte + barre `/ . .com` (§9.1) |
| 8 | Nom de personne | `TYPE_TEXT_VARIATION_PERSON_NAME` | Compacte, contacts prioritaires (§6) |
| 9 | Texte | Tout le reste | Compacte adaptative (§5) |

Modificateurs applicables à tous les profils texte :

| Drapeau | Effet |
|---|---|
| `IME_FLAG_NO_PERSONALIZED_LEARNING` | Mode incognito : aucun apprentissage, aucune écriture dans le dictionnaire personnel. |
| `TYPE_TEXT_FLAG_NO_SUGGESTIONS` | Pas de barre de suggestions de mots, pas de validation par espace. L'adaptation visuelle reste active. |
| `TYPE_TEXT_FLAG_CAP_*` | Règles de majuscules automatiques (§5.7). |
| `TYPE_TEXT_FLAG_MULTI_LINE` | La touche ↵ insère un saut de ligne. |

**Validation par espace selon le champ (issue #55).** La validation par espace et les remplacements automatiques (§5.5) ne s'appliquent qu'à de la prose :

| Champ | Barre de suggestions | Validation par espace |
|---|---|---|
| Texte ordinaire, objet et corps de message, `TYPE_TEXT_VARIATION_WEB_EDIT_TEXT`, phonétique, nom de personne | oui | oui |
| `TYPE_TEXT_VARIATION_FILTER` (filtre, recherche) et `TYPE_TEXT_VARIATION_POSTAL_ADDRESS` (adresse postale) | oui | **non** : le texte tapé reste tel quel, les suggestions se tapent |
| Mot de passe (texte, web, visible), code PIN | non | non |
| E-mail, `TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS`, URL | non (barre de raccourcis, §9.1) | non |
| Numérique, téléphone, date / heure | non | non |
| `TYPE_TEXT_FLAG_NO_SUGGESTIONS` (tout champ texte) | non | non |

Le profil expose ce choix (`InputProfile.autocommit`, faux pour tous les profils sans prose et pour les deux variations ci-dessus) ; `SessionField` le combine avec le réglage utilisateur « Validation par espace ». Filtre et adresse postale (noms de rue, de ville, codes) sont des champs où le texte est souvent hors lexique : une complétion automatique y serait presque toujours fausse.

**Précisions de résolution.** Seule la classe `TYPE_CLASS_TEXT` lit les variations et drapeaux de texte ; `TYPE_NULL` et toute classe inconnue donnent le profil Texte ordinaire (variation et drapeaux ignorés). À l'inverse, les drapeaux d'une classe sont ignorés dans les autres (`NO_SUGGESTIONS`, `CAP_*`, `MULTI_LINE` n'ont aucun effet sur un nombre ; `SIGNED` et `DECIMAL` n'en ont aucun sur un texte). `TYPE_NUMBER_VARIATION_PASSWORD` est testé avant les drapeaux : un code PIN n'a jamais ni `−` ni séparateur. Plusieurs drapeaux `CAP_*` : caractères, puis mots, puis phrases (ordre de `TextUtils.getCapsMode`). Les majuscules automatiques ne s'appliquent qu'aux profils Texte et Nom de personne (§9.1). `privateImeOptions` est réservé et ignoré en V1. L'incognito se lit sur tous les profils. **Réglage « Ignorer “sans suggestions” »** (désactivé par défaut) : pour les profils Texte et Nom de personne seulement, `TYPE_TEXT_FLAG_NO_SUGGESTIONS` est alors ignoré (suggestions, validation par espace, apprentissage et mode extrême comme dans un champ ordinaire) ; mot de passe, e-mail, URL, pavés et incognito gardent leurs règles. Certaines applis (Google Keep) posent ce drapeau sans raison sensible.

**Échappatoire manuelle.** Dans tout profil texte, un appui long sur `?123` propose « Disposition classique », pour basculer vers la disposition du profil mot de passe sans adaptation (champs web mal typés, saisie de code, etc.). La case s'intitule « Classique » et vient en dernier, après la ponctuation rapide. La disposition classique applique aussi les règles du mot de passe (§7.2 : ni lecture du champ, ni suggestions, ni majuscules automatiques, ni apprentissage) ; le type du champ, l'incognito et le multiligne sont conservés. Dans la disposition classique, l'appui long sur `?123` propose « Adaptative », qui ramène à la disposition du champ. Le choix vaut pour le champ courant : un nouveau champ repart de son profil ; un champ redémarré (même champ, même type) le garde.

---

## 5. Profil Texte

### 5.1 Disposition compacte

Largeur exprimée en unités (1 u = largeur d'une touche lettre au repos, rangées 1 et 2).

```
Barre :    [ suggestion ] [ suggestion centrale ] [ suggestion ]      (ou ponctuation, §5.6)
Rangée 1 : a z e r t y u i o p                                         10 u
Rangée 2 : q s d f g h j k l m                                         10 u
Rangée 3 : ?123 | w x c v b n | espace | ↵ | ⌫                         10 u (cf. ci-dessous)
```

Rangée 3, répartition au repos : `?123` 1 u, 6 lettres à 0,9 u (5,4 u), espace 1,6 u, `↵` 1 u, `⌫` 1 u = 10 u. **Décision :** les lettres de la rangée 3 sont légèrement plus étroites (0,9 u, soit 32,4 dp à 360 dp, au-dessus du minimum de 32 dp du §13), plutôt que de déplacer `↵` dans la barre ; l'espace absorbe la différence et continue de grandir avec P(fin) (§5.2).

**Variante QWERTY.** La rangée 3 QWERTY compte 7 lettres au lieu de 6. Pour garder une espace assez large, `↵` passe au bout de la rangée 2, à l'emplacement de la touche Entrée d'un clavier physique :

```
Rangée 1 : q w e r t y u i o p                                         10 u
Rangée 2 : (0,3 u) a s d f g h j k l | ↵                               0,3 + 9 × 0,95 + 1,15 = 10 u
Rangée 3 : ?123 | z x c v b n m | espace | ⌫                           1 + 7 × 0,9 + 1,7 + 1 = 10 u
```

**Choix de la disposition.** La disposition (AZERTY ou QWERTY) est un réglage indépendant de la langue saisie. Par défaut : AZERTY si la locale système est française, QWERTY sinon. Une personne francophone qui écrit en anglais garde son AZERTY.

| Élément | Hauteur |
|---|---|
| Barre de suggestions | 32 dp |
| Rangée de touches | 38 dp (réglable 34–46 dp) |
| Espacement vertical | 4 dp |
| **Total** | **~ 160 dp** maximum à la hauteur par défaut |

**Couche `?123` (symboles).** Trois rangées de 10 u, même répartition de la rangée 3 que les lettres AZERTY :

```
Rangée 1 : 1 2 3 4 5 6 7 8 9 0                                         10 u
Rangée 2 : @ # € % & - + ( ) /                                         10 u
Rangée 3 : ABC | , . ! ? ' : | espace | ↵ | ⌫                          1 + 6 × 0,9 + 1,6 + 1 + 1 = 10 u
```

`ABC` ramène aux lettres. Les caractères moins courants (`* " ; = [ ]`, etc.) ne sont pas sur cette couche en V1 : ils sont sur la disposition classique (§7.1), accessible par l'échappatoire du §4, et dans les menus d'appui long de la couche (symboles voisins : `-` → `_ – —`, `+` → `= * × ÷`, `(` → `[ { <`, `)` → `] } >`, `/` → `\ |`, `€` → `$ £ ¥`, `%` → `‰ ^ ~`, `&` → `§ °`, `'` → `" « » ’`, `,` et `:` → `;`, `.` → `… ·`, `?` → `¿`, `!` → `¡`). Appui long sur `ABC` : majuscule verrouillée `⇪` (§5.7).

**Espace large** (réglage, issue #23). Sur les écrans d'au moins 400 dp de large, le réglage « Espace large » réduit `?123` (ou `ABC`), `↵` et `⌫` de la rangée de l'espace à 0,8 u ; l'espace reprend la largeur libérée (2,2 u en AZERTY et sur la couche `?123`, 2,1 u en QWERTY où `↵` est en rangée 2). Les lettres de la rangée 3 se décalent d'autant ; le décodeur utilise la même géométrie de repos. Désactivé par défaut ; sans effet sur le mot de passe, la disposition classique et les pavés.

**Indices.** Une touche qui a un menu d'appui long affiche dans son coin un petit indice (contraste ≥ 3:1, §13) : sur la couche `?123`, le premier symbole voisin (`_` sur `-`, `=` sur `+`…) ; `⇪` sur `ABC` ; `…` sur `?123` quand son menu n'est pas vide. Les lettres n'en ont pas (variantes accentuées attendues). Les réglages ont une section « Gestes » qui résume les gestes du §5.9 (issue #21).

**Libellés à texte agrandi** (issue #142). Les libellés des touches suivent la taille de texte du système, mais ne dépassent jamais la largeur de leur touche : libellé principal (lettres, chiffres, symboles, touches de fonction comme `?123` et `ABC`, libellés des pavés et de la disposition classique), mot proposé sur l'espace, et petits libellés en coin (indice d'appui long, `⇪` de majuscule verrouillée, cadenas de saisie libre). Chaque libellé est mesuré à sa taille prévue (`Paint.measureText`) puis réduit du rapport largeur disponible sur largeur mesurée s'il ne tient pas (`LabelFit.scale`) : largeur de la touche moins 1 dp de marge de chaque côté pour le libellé principal, moins 3 dp de chaque côté pour le mot de l'espace, et largeur de la touche moins 9 dp au total (6 dp de marge droite d'origine et 3 dp à gauche) pour les coins, en plus du retrait de 2 dp de la touche. Le libellé principal et le mot de l'espace n'ont pas de plancher (ils tiennent toujours, même à 200 %) ; les suggestions de la barre et les libellés des menus gardent le plancher de 0,6. Le facteur animé d'une lettre (adaptation visuelle, mode extrême) s'applique avant la réduction. Aucune allocation pendant le dessin : mesure et dessin réutilisent les `Paint` de la vue, une mesure par libellé tracé (les suggestions de la barre sont mesurées une seule fois quand leur barre change). La taille de texte du système ne change ni la hauteur des rangées ni la géométrie des touches. Le libellé principal et le signe du coin ne se chevauchent pas : quand leurs encres se recouvriraient (à 1 dp près à texte agrandi, `LabelFit.reachesCorner`), l'indice d'appui long n'est pas dessiné (le menu reste disponible) ; un signe d'état (`⇪`, cadenas), qui garde 1 dp d'écart, reste affiché et le libellé principal se réduit à sa gauche. Le signe du coin est centré à 6 dp du bord droit ; à texte agrandi, il est rentré s'il dépasserait la touche (`LabelFit.cornerCenter`).

La touche `↵` est contextuelle d'après `imeOptions` : envoyer, rechercher, aller, suivant, terminé, ou saut de ligne si le champ est multiligne et n'a pas d'action. Libellés : `➤` envoyer, `⌕` rechercher, `➔` aller, `⇥` suivant, `⇤` précédent, `✓` terminé, `↵` saut de ligne, touche Entrée ou action inconnue (`EnterKeyLabel`). Même règle sur toutes les dispositions (mot de passe, pavés).

### 5.2 Adaptation visuelle

Après chaque frappe validée (`ACTION_UP`), le moteur calcule `r(c)` pour les 26 lettres et `P(fin | p)`.

**Modes (réglage utilisateur) :**

| Mode | Opacité | Taille du libellé | Largeur | Défaut |
|---|---|---|---|---|
| Calme | oui, légère | non | non | |
| **Calme renforcé** | oui | légère | oui, plafonnée faible | **✓** |
| Élastique | oui, forte | oui | oui, plafonnée à `adapt.maxDisplacement` | |
| Désactivé | non | non | non | |

**Formules initiales (à calibrer) :**

```
s(c)        = sqrt(r(c))
opacité(c)  = r(c) == 0 ? adapt.minOpacity (0,30) : 0,55 + 0,45 · s(c)
largeur(c)  = r(c) == 0 ? adapt.minWidth (0,6 u) : 0,8 + adapt.gain · s(c)     (normalisée sur la rangée)
espace      = largeur de repos + adapt.spaceGain · P(fin | p)
```

La normalisation par rangée conserve la largeur totale ; le solveur ajuste ensuite les largeurs pour respecter le plafond de déplacement (§2.2).

**Cas particuliers :**

- *Début de mot* (`p` vide) : les poids viennent de la distribution des initiales, conditionnée par le contexte (mot précédent) si disponible. L'adaptation est atténuée de moitié (confirmé par l'analyse M0 : distribution des initiales presque plate, 4,2 bits, lettre tapée dans le top 3 une fois sur trois ; `docs/analysis/M0-corpus.md`).
- *Préfixe inconnu* (aucun mot ne commence par `p`) : on tente une correction à distance d'édition 1 sur le préfixe ; si elle ne donne rien, le clavier revient à l'état neutre (toutes les touches au repos).
- *Animation* : 100 ms, `ease-out`. Elle est supprimée si l'utilisateur a désactivé les animations système (`ANIMATOR_DURATION_SCALE == 0`).
- *Saisie rapide* : si l'intervalle entre deux frappes est inférieur à `adapt.fastTypingMs` (défaut : 120 ms), la mise à jour visuelle est différée jusqu'à une pause, pour ne pas faire clignoter le clavier. Le décodage (§5.3), lui, reste toujours actif.

### 5.3 Décodage du tap

Le point touché n'est pas associé à « la touche sous le doigt » mais à la lettre la plus probable :

```
score(c) = P(point | c) · P(c | p, contexte)^λ
P(point | c) = α · N(point ; centre_affiché(c), σ) + (1 − α) · N(point ; centre_repos(c), σ)
```

- Le mélange `α` reflète le fait qu'un utilisateur rapide vise de mémoire (position de repos) et un utilisateur lent vise ce qu'il voit. Valeur initiale : `α = 0,5`.
- `σ` est estimé par touche à partir de l'historique des frappes de l'utilisateur (modèle spatial personnalisé, hors mode incognito).
- **Modèle spatial personnalisé** (`nextglyph.engine.learn.SpatialModel`, `docs/DECISIONS.md`, 2026-11-19). Pour chacune des 26 lettres, estimation en ligne du décalage moyen (x, y) et de la dispersion des frappes **validées** : une frappe est mise en attente, intégrée quand le mot est validé sans annulation, écartée si la lettre est effacée ou le mot annulé. Les valeurs sont relatives à la touche au repos (fractions de sa largeur et de la hauteur de rangée) ; une frappe hors du rectangle de sa touche est ignorée. Le décodeur décale les deux centres du décalage appris et multiplie `σ` par un facteur `[0,7 ; 1,6]` (dispersion mesurée / 0,23) ; décalage borné à 0,25 touche ; estimation ramenée vers le défaut (décalage 0, facteur 1) tant que l'échantillon est petit (`n / (n + 20)`) ; fenêtre de 300 frappes par lettre. Un modèle vide ne change pas le décodage. Aucun apprentissage en incognito, mot de passe, code PIN et pavés numériques.
- **Zones des touches de fonction** (issue #30, `docs/DECISIONS.md`, 2026-11-22). Le modèle apprend aussi le décalage moyen des frappes sur espace, `↵`, `⌫` et `?123` (mêmes bornes, fenêtre et retour vers le défaut que les lettres). Une frappe sur une touche de fonction est mise en attente puis jugée sur l'événement suivant : espace et `↵` sont écartés si un `⌫` suit ; `?123` est écarté si `ABC` ou `⌫` suit ; un `⌫` n'est appris que s'il est suivi d'un autre `⌫` (un `⌫` isolé peut être un `n` ou un `m` manqué). Rien n'est appris dans la couche des symboles. Le décodeur déplace la frontière entre une lettre et une touche de fonction (et entre deux touches de fonction) de la moyenne des deux décalages appris, en pixels, bornée à `decoder.maxBoundaryShift` = 0,2 de la plus petite des deux touches (en largeur) ou de la hauteur de rangée. Les frontières entre lettres ne bougent pas (le score s'en charge). Ce déplacement est déterministe et ne dépend jamais du modèle de langue. Un modèle vide ne déplace rien. Les réglages indiquent le nombre de frappes apprises.
- `λ` (défaut : 0,6) limite l'influence du modèle de langue : un tap franchement au centre d'une touche atténuée doit produire cette lettre.
- Le mode mot de passe et les pavés numériques utilisent `λ = 0` (décodage purement spatial).

### 5.4 Barre de suggestions

La barre a deux états :

| État | Contenu |
|---|---|
| Mot en cours | 3 suggestions. Au centre, le mot que l'espace insérera (surligné s'il diffère du texte tapé : candidat dominant, accent ou majuscule restitués) ; à gauche, le texte tapé quand il serait remplacé, pour le garder ; sinon les meilleurs candidats. Les variantes d'un mot tapé (`à` pour `a`, `it's` pour `its`, `j'aime` pour `jaime`) y sont proposées ; seule une confusion décidée par le mot précédent (§5.5, issue #55) peut être insérée, et une autre forme probable passe en premier. |
| Juste après une validation, ou au début d'un champ | **Prédiction du mot suivant** (issue #51, réglage du §14) : 3 mots probables d'après les deux derniers mots (§10.3) ; celui de droite peut être un groupe de deux mots quand il est nettement probable. Sans prédiction (réglage désactivé, modèle absent, contexte inconnu), la barre de ponctuation du §5.6 reste affichée. |

**Priorité à la langue dominante.** Avec plusieurs langues actives, au plus **une** case de candidats revient à un mot qu'aucun lexique de la langue dominante (§10.6) ne propose, tant que celle-ci a d'autres candidats ; les cases restées vides sont ensuite complétées par les autres langues. Sans cela, les formes d'un même mot anglais (`attest`, `attested`, `attesting`) occupent toute la barre et cachent `attestation` en début de saisie. Le mot inséré, le texte tapé, les variantes et les corrections d'espace ne sont pas concernés.

Un tap sur une suggestion valide ce mot et ajoute une espace automatique (pas d'espace après une élision, `j'`). Pour un mot suivant, le tap insère le mot, ou le groupe, suivi de cette espace. Glisser vers le haut sur l'espace fait de même avec la suggestion centrale (§5.9), sans viser la barre.

**Tiroir `>`** (issues #27 et #70). À gauche de la barre, un bouton `>` (40 dp) ouvre un tiroir par-dessus la barre ; ouvert, il devient `<` et referme. La barre est alors `>`, les 3 suggestions (elles se partagent la largeur restante) et, à droite, éventuellement la puce `📋` du §5.13 ; ni bouton ni tiroir quand la barre est absente (mot de passe, pavés, URL).

Le tiroir est une rangée de la hauteur de la barre, à droite de `<` ; elle glisse de gauche à droite en 160 ms environ (sans animation si l'échelle d'animation du système est à 0) et défile horizontalement si elle déborde. Les suggestions sont masquées pendant qu'il est ouvert (elles restent calculées). Cases, dans l'ordre ; une case sans objet n'est pas affichée :

| Case | Effet | Condition |
|---|---|---|
| `☺` Émojis | Panneau des émojis (§5.11) | profils à barre |
| `📋` Presse-pap. | Historique du presse-papiers (§5.13) | profils à barre |
| `✥` Navigation | Panneau Navigation (§5.12) | champ qui a une couche `?123` |
| `PC` Touches | Panneau des touches PC (§5.10) | profils qui le proposent (menu de `?123`) |
| `⚙` Réglages | Ouvre l'activité des réglages (§14) | toujours |
| Mode suivant | Fixe → Calme → Renforcé → Élastique → Fixe | toujours |
| Autre disposition | AZERTY ↔ QWERTY | toujours |
| « Classique » (ou « Adaptative ») | Échappatoire du §4 (ou retour) | profils qui la proposent |

- Les cases `☺`, `📋`, `✥`, `PC` et `⚙` ouvrent leur panneau (ou les réglages) **puis referment** le tiroir. Les trois cases de réglage rapide enregistrent le choix comme réglage (§14), appliqué aussitôt, et laissent le tiroir **ouvert**.
- Taper une touche de la zone des touches referme le tiroir. Un changement de champ le referme sans animation.
- Un appui long sur `>` (tiroir fermé) ouvre directement le panneau du presse-papiers, sans tiroir.
- Accessibilité (§13) : `>` / `<` est annoncé « Ouvrir / Fermer le tiroir de fonctions » (état déployé ou replié) ; chaque case et la puce sont des nœuds virtuels. Avec TalkBack, la rangée ne défile pas : toutes les cases tiennent.

### 5.5 Validation par espace

À l'appui sur espace, avec un mot en cours `t` :

1. **`t` est un mot du lexique** (d'au moins une langue active, §10.6) → on insère `t`, avec restitution des accents si elle est sans ambiguïté (`ecole` → `école`) : une orthographe représente au moins 95 % des occurrences de la clé dans chaque lexique actif qui la contient (les variantes rares des sources, comme `écolé`, ne bloquent pas la restitution ; les sigles comme `CA` et les casses implausibles comme `cA` ne comptent pas, d'où `ca` → `ça`), et elle porte au moins 95 % de la masse des lexiques pondérée par le score de langue (§10.6, issue #53). La casse est restituée de même (§5.7). Un mot tapé avec un accent (forme forcée, §5.8) n'est jamais modifié. Les cas ambigus (`a`/`à`, `ou`/`où`, `du`/`dû`, `la`/`là`) et les mots valides souvent confondus (`ces`/`ses`, `et`/`est`) sont départagés par le **mot précédent** (« Contexte de la correction » ci-dessous) ; sans contexte sûr, le texte tapé est inséré tel quel et l'autre forme reste dans la barre.
2. **`t` n'est pas un mot, et un candidat `w` domine** → on insère `w`. Domine signifie :
   `P(w) ≥ autocommit.minProb` (défaut : 0,70) **et** `P(w) / P(2e candidat) ≥ autocommit.minRatio` (défaut : 2,0). Comme `P(2e) ≤ 1 − P(w)`, le premier seuil impose déjà un rapport d'au moins `minProb / (1 − minProb)` : c'est lui qui porte la confiance (mesure : `docs/analysis/M2-engine.md`, §9.3).
   Les candidats comprennent les complétions de `t` **et** ses corrections (§10.4), **même si `t` est un préfixe connu** : une faute forme souvent un autre préfixe valide (`ke` pour `le`), dont la complétion dominerait sinon à tort. Réglage « Prudence de la validation » (§14) : `minProb` = 0,80 (Prudente), 0,70 (Normale), 0,60 (Audacieuse) ; `minRatio` = 3, 2 et 1,5. Valeurs mesurées au §15.1 (`docs/analysis/M0-corpus.md`) : avec 5 % de fautes simulées, au plus 2,1 % de fausses validations en réglage Normal.
   Ce cas couvre la complétion (`bonj` → `bonjour`), la correction (`bonjoru` → `bonjour`), les élisions (`jai` → `j'ai`, `cest` → `c'est`, `lecole` → `l'école`), les traits d'union (`peutetre` → `peut-être`) et les contractions anglaises (`dont` → `don't`, `im` → `I'm`, `youre` → `you're`).
   Apostrophe ou trait d'union omis : édition de poids 0,5 (§10.4). Élision française omise (`t = e + r`, `e` parmi `c d j l m n s t qu jusqu lorsqu puisqu quoiqu`, `r` commençant par une voyelle ou un `h`) : candidat `e'w` pour chaque complétion `w` de `r` (seulement `e'r` si `r` est un mot), de score `0,5 × f(e') / masse des mots à initiale voyelle ou h × f(w)`.
   Les contractions anglaises qui sont aussi des mots valides (`well`/`we'll`, `its`/`it's`, `were`/`we're`, `ill`/`I'll`, `cant`/`can't`, `id`/`I'd`) relèvent du cas 1 : jamais de remplacement automatique en V1, la variante reste proposée dans la barre.
3. **Sinon** → on insère `t` tel quel. Le mot n'est **pas** ajouté au dictionnaire personnel à ce stade (cf. §10.5).

**Apostrophe révélée par le mot suivant** (français, validation automatique active). Certaines formes sans apostrophe ne se corrigent qu'une fois le mot d'après connu ; la validation remplace alors les deux mots, avec la même annulation par ⌫ et le même apprentissage du refus. Le mot précédent doit être séparé par une seule espace, et un sigle n'est jamais touché :

| Mot précédent | Devient | Devant |
|---|---|---|
| `dun` | `d'un` | tout mot |
| `sil` | `s'il` | `vous te il ils y en faut le la les ne me nous` |
| `nest` | `n'est` | `pas plus jamais rien que ce` |
| `cet` | `c'est` | `un une le la les pas très trop bien mon ton son ça pour plus moi toi lui quoi de des du à comme tout vraiment` (jamais devant un nom) |

Puis une espace automatique est insérée.

**Prévisibilité :** dès que l'espace insérera autre chose que le texte tapé (candidat dominant, accent ou majuscule restitués), la touche espace affiche `␣ <mot>` et le mot est surligné dans la barre.

**Annulation :** un appui sur ⌫ immédiatement après une validation automatique (curseur inchangé, aucune autre frappe) remplace le mot inséré par le texte tapé à l'origine, sans espace. Un deuxième ⌫ efface normalement. Une validation suivie d'un signe de ponctuation (§5.6) n'est plus annulable ainsi : le ⌫ efface d'abord le signe.

**Apprentissage du refus :** si une même correction `t → w` est annulée `autocommit.rejectLimit` fois (défaut : 2), elle n'est plus proposée automatiquement (elle reste dans la barre). Il en va de même d'une restitution d'accent ou de majuscule annulée (`ecole → école`). Les compteurs (au plus 2 000 paires, la moins récemment refusée étant oubliée la première) sont enregistrés avec le reste de l'état appris (`PersistentRejectionStore`, §10.5) ; aucun compteur n'est écrit en incognito ni dans le profil mot de passe.

**Refus appris et dictionnaire personnel (issue #54) :** quand l'annulation d'une **correction** (cas 2, le texte tapé `t` n'est pas un mot) fait atteindre `rejectLimit` à la paire, `t` est **adopté** tout de suite dans le dictionnaire personnel (§10.5), dans la langue dominante d'avant la validation : c'est désormais un mot (cas 1), il n'est plus corrigé et il est proposé dans la barre. Une restitution d'accent ou de majuscule refusée (cas 1, `ecole → école`) n'ajoute rien : le mot tapé est déjà connu par sa clé. Rien n'est adopté en incognito, en mot de passe ni sans apprentissage. Le jeton d'annulation (`UndoToken`) porte le cas (`DOMINANT` pour une correction, `WORD` pour une restitution) ; `Predictor.isRefusalLearned` dit si la limite est atteinte. L'utilisateur peut retirer un refus appris depuis les réglages (§10.5, §14).

**Contexte de la correction (issue #55).**

*Formes confondues.* Pour chaque langue, des ensembles de formes (`PredictionConfig.confusion`) que le clavier prend l'une pour l'autre : en français `a`/`à`, `ou`/`où`, `la`/`là`, `du`/`dû` (même clé de lexique, donc cas 1 ambigu) et `ces`/`ses`, `et`/`est` (deux mots valides). Aucun en anglais (`its`/`it's`, `your`/`you're` restent des cas 1 jamais remplacés, cas 2 ci-dessus). Quand le mot tapé `t` est l'une des formes d'un ensemble, que **le mot précédent** est connu (séparé de `t` par une seule espace ordinaire, y compris après une élision : `qu'il a`) et que la phrase est dans la langue de l'ensemble, le modèle de mot suivant (§10.3) donne le nombre d'occurrences de chaque forme juste après ce mot, sur toutes les occurrences du corpus d'entraînement (sans l'élagage des suivants). La part de la forme `f` est `n(f) / Σ n`, et `Σ n` le nombre d'occurrences du mot précédent suivi d'une forme de l'ensemble.
- **Remplacement automatique** : la forme dont la part atteint `confusionShare` sur au moins `confusionCount` occurrences remplace `t` (réglage « Prudence de la validation » : Prudente 0,99 sur 50, Normale 0,98 sur 30, Audacieuse 0,97 sur 20). Il est présenté comme une restitution d'accent : touche espace `␣ à`, mot surligné au centre de la barre et texte tapé à gauche, ⌫ restitue `t` (cas `WORD` du jeton d'annulation : rien n'est jamais adopté dans le dictionnaire personnel), la paire (`t`, forme) est refusée après `rejectLimit` annulations, aucun remplacement sans validation par espace active ni pour un ensemble marqué non automatique.
- **Proposition** : sinon, une autre forme dont la part atteint 0,5 sur au moins 5 occurrences est placée en premier dans la barre, juste après le texte tapé (`ses` après `ces`, `où` après `ou`) ; sans insertion.
- **Aucun changement** : début de phrase, mot précédent inconnu du modèle (hors des 30 000 mots du vocabulaire) ou séparé par une virgule, un trait d'union, un chiffre, `@`, `/`, `_` ; accent tapé (§5.8) ; initiale majuscule en milieu de phrase (`A` groupe sanguin, nom propre) ; modèle absent.
- Les ensembles `la`/`là` et `du`/`dû` sont gardés, mais l'évidence d'un seul mot précédent y est rarement assez forte pour un remplacement : ils sont surtout proposés (mesure : `docs/analysis/M55-context.md`).

*Mots techniques.* Jamais de remplacement, de complétion, de coupure, de jonction ni de restitution d'accent ou de casse (le texte tapé est inséré tel quel, cas 3, les suggestions restent affichées) pour un mot qui est :
- un **sigle** : au moins deux lettres, toutes majuscules (`SNCF`, `OK`) ; une seule majuscule (`I`, `A`) n'en est pas un ; un mot tapé en verrouillage majuscule est donc inséré tel quel ;
- **collé** à `@`, `/`, `_` (adresses, chemins, identifiants) ou à un point intérieur (`www.exemple`, `nom.prenom`) ;
- un mot mêlant **lettres et chiffres** (`b2b`, `A320`, `x86`) : ce n'est jamais un mot en cours (`WordPrefix`), la barre reste vide.

**Erreurs d'espace (issue #52).** Quand `t` n'est pas un mot, trois erreurs d'espace sont aussi des candidats, avec les mêmes blocs que le cas 2 (validation automatique active, refus appris, noms de contacts bloqués : chacun des mots d'une coupure est vérifié) :
1. **Espace tapée sur une touche voisine** (`bonjournmonsieur` → `bonjour monsieur`). Pour chaque `n`, `b`, `v` ou `c` intérieur (les lettres voisines de la barre d'espace en AZERTY et en QWERTY) dont la frappe est dans le bas de sa touche (au moins 0,25 hauteur de rangée sous son centre : `minTapDy`), la lettre est remplacée par une espace si les deux morceaux sont des mots. Sans position de frappe (texte collé, positions inconnues) ce cas n'existe pas.
2. **Mots collés** (`jesuis` → `je suis`) : toute coupure de `t` en deux mots de la même langue active.
3. **Espace en trop** (`ordina teur` → `ordinateur`) : le mot précédent, séparé de `t` par une seule espace ordinaire (ni ponctuation, ni espace insécable, ni élision), et `t` sont tous deux inconnus ou très rares (probabilité mélangée sous `rareWordProbability`, 2·10⁻⁵), et leur concaténation est un mot : les deux fragments sont remplacés par ce mot, à la validation du second (le premier a déjà été validé tel quel). Deux mots usuels (`bon jour`) ne sont jamais joints ; un second fragment connu mais très rare est absorbé.

Chaque coupure est un candidat « gauche droite » (formes d'affichage, casse tapée) de score `poids × P(gauche) × P(droite | gauche)` dans l'échelle des autres candidats (§10.4) ; les candidats concourent avec les complétions et les corrections sous la règle de dominance du cas 2 (même `Prudence`), et figurent dans la barre quand ils ne dominent pas. Un mot d'une coupure doit être assez probable ; une seule lettre n'est admise que si c'est un mot très fréquent (`a`, `y`, `I`). Un texte tapé qui est un mot (cas 1) n'est jamais coupé.

Annulation et refus comme pour une correction : ⌫ restitue **exactement** le texte tapé (`bonjournmonsieur`, `jesuis`, `ordina teur`) et ne compte pas comme une faute de frappe ; la paire (texte tapé, texte inséré) est refusée après `rejectLimit` annulations ; un tap sur le candidat « espace supprimée » dans la barre remplace aussi le mot précédent, et garder le texte tapé remet les deux fragments. Une coupure refusée est adoptée comme toute correction (§5.5, issue #54) ; pour une espace en trop, rien n'est adopté (le texte tapé contient une espace) et le premier fragment, mis en attente à sa validation, est oublié. Chaque correction compte pour les mesures du §15.4 (corrections par prudence) et chaque mot inséré compte pour le score de langue (§10.6). Mesures, réglages retenus et limites : `docs/analysis/M52-spaces.md` ; avec 20 000 phrases de test par langue, au plus 0,013 % des mots justes sont coupés ou joints à tort (objectif : moins de 1 %).

**Désactivation :** la validation par espace est inactive dans les profils mot de passe, e-mail, URL, numériques, dans les champs filtre et adresse postale (§4), avec `TYPE_TEXT_FLAG_NO_SUGGESTIONS`, et via un réglage utilisateur.

**Noms de contacts :** un nom ne peut être candidat dominant que si le contexte le justifie (§6.3). Il ne remplace jamais un mot courant valide.

**Second avis neuronal** (réglage « Prédiction neuronale (bêta) », désactivé par défaut ; un modèle par langue : `fr.nglm` et `en.nglm` embarqués dans les deux variantes, `es.nglm` à la demande dans le paquet signé `nextglyph-es-lm.ngpk` (§10.7 : téléchargement dans `play`, import dans les deux ; distinct du paquet de langue pour que les versions antérieures continuent de l'accepter) ; CC BY-SA 4.0, `docs/DATA.md` ; mesures : `docs/analysis/LM1-modele-neuronal.md` et `LM3-anglais-espagnol.md`. Le modèle d'une langue n'est chargé qu'à la première phrase dans cette langue, deux au plus à la fois (le moins récemment utilisé est libéré)). Un modèle peut réordonner et repondérer les candidats du moteur, et juger la correction automatique sûre (ci-dessous) ; il ne propose aucun mot hors du lexique, et son avis est ignoré s'il ne porte pas sur les mêmes candidats. Les corrections d'espace ne lui sont pas soumises. Un mot reclassé n'est inséré seul par l'espace qu'avec une probabilité d'au moins 0,95, ou 0,98 en prudence « Prudente » (mesures : `docs/analysis/LM2-espace.md`) ; ce seuil est d'au moins 0,995 en anglais et 0,98 en espagnol. Aucun mot tapé n'est gardé en mémoire par le modèle. Le modèle voit vingt candidats et la phrase en cours, dans la langue de la phrase. Il est calculé hors du fil de saisie : la barre montre d'abord la proposition du moteur, puis celle de l'avis ; l'espace insère toujours ce que la barre montre, sans jamais attendre le modèle. Un changement de champ oublie l'avis en cours. La barre ne change pas tant qu'un doigt est posé sur le clavier. Avant la première lettre (mot suivant, §5.4), le second avis choisit aussi les mots parmi les 30 suivants du n-gramme de la langue et les 150 mots les plus fréquents du lexique ; le groupe de deux mots reste celui du n-gramme (il occupe alors la troisième case, ce que les mesures de LM1 ne couvrent pas), et sans proposition du n-gramme rien n'est montré. Il n'intervient là que si cette langue pèse au moins 0,9 dans le score de langue. Quand le second avis est activé, le moteur lit vingt formes par préfixe au lieu de six, même tant que l'avis n'est pas arrivé : le score d'un mot à plusieurs formes peut alors différer légèrement de celui du moteur seul.

### 5.6 Ponctuation

**Barre de ponctuation.** Juste après une validation, la barre affiche : `,` `.` `?` `!` `:` `…` `'`.

**Remplacement de l'espace automatique.** Si le caractère avant le curseur est l'espace automatique que le clavier vient d'insérer (état mémorisé et vérifié via `getTextBeforeCursor`), un tap sur un signe :
1. supprime l'espace automatique ;
2. insère le signe selon les règles typographiques ci-dessous ;
3. insère une nouvelle espace automatique (sauf pour `'`).

Exemple : `bonjour␣` puis `,` → `bonjour, `. Coût : 2 taps, comme la séquence classique.

**Typographie française (réglage, actif par défaut ; appliqué seulement quand la langue estimée de la phrase est le français, cf. §10.6) :**

| Signe | Espace avant | Espace après |
|---|---|---|
| `,` `.` `…` | aucune | espace |
| `;` `!` `?` | fine insécable U+202F | espace |
| `:` | insécable U+00A0 | espace |
| `«` | — | fine insécable U+202F |
| `»` | fine insécable U+202F | espace |

**Double espace :** deux espaces successives remplacent l'espace automatique par `. ` et activent la majuscule pour le mot suivant.

**Précisions d'implémentation (`nextglyph.engine.edit`, voir `docs/DECISIONS.md`, 2026-11-19) :**
- L'espace automatique n'est ajoutée qu'en fin de texte (rien après le curseur) et jamais après une élision ou un trait d'union final ; elle n'existe pas dans les profils e-mail, URL, mot de passe.
- `«` conserve l'espace qui le précède (`dit «`) et n'est pas suivi d'espace automatique ; `»` remplace l'espace automatique.
- Pas d'insécable en début de champ ni de ligne, ni derrière une espace déjà présente, ni entre deux signes (`?!`, `...!`). Une espace tapée par l'utilisateur n'est jamais remplacée.
- Le double espace s'applique à une espace ordinaire (automatique ou tapée) précédée d'une lettre, d'un chiffre ou d'un guillemet ou parenthèse fermant ; la majuscule suivante dépend du réglage du champ (`CAP_SENTENCES`).
- **Espace absorbée** : une espace tapée juste après l'espace automatique qui suit un signe (`. , ; : ! ? …`) n'en ajoute pas une deuxième (`va ? ` puis espace reste `va ? `) ; une seule fois, la suivante est insérée.

**Accès aux autres signes :**
- Appui long ou glissement vers le haut sur `?123` : menu rapide `- ( ) " ; @ #`.
- Couche `?123` : chiffres et symboles complets, sur 3 rangées, même hauteur que la couche lettres.

**Pendant un mot en cours,** un tap sur un signe de la couche `?123` valide d'abord le mot (règles du §5.5) puis applique le signe.

### 5.7 Majuscules

- **Automatiques** selon `TYPE_TEXT_FLAG_CAP_SENTENCES` / `_WORDS` / `_CHARACTERS` et `InputConnection.getCursorCapsMode()` : début de champ, après `. ? ! …` suivis d'une espace.
- Détail : début de ligne = début de phrase ; guillemets et parenthèses fermants peuvent s'intercaler entre le signe et l'espace ; pas de majuscule après une abréviation (liste courte, commune FR/EN, sans point final : `m mm mme mmes mlle mlles mr mrs ms dr pr prof me st ste sr jr vs etc cf env approx e.g i.e u.s`). `_WORDS` : après une espace ou un saut de ligne ; `_CHARACTERS` : toujours. Aucune majuscule automatique en e-mail, URL, mot de passe (§9.1).
- **Manuelles** : glissement vers le haut sur une lettre → majuscule pour cette lettre.
- **Verrouillage** : depuis la couche `?123` (appui long sur `ABC` : `⇪`, la couche n'ayant pas de touche `⇪`). L'état verrouillé est affiché en permanence (`⇪` sur `?123` et `ABC`, lettres en majuscules).
- Les noms de contacts reçoivent leur majuscule à la validation (§6).
- Anglais : le pronom `i` isolé devient `I`, ainsi que ses contractions (`I'm`, `I'll`, `I've`, `I'd`). Les jours, les mois et les noms de langues portent leur majuscule dans le lexique anglais (`monday` → `Monday`).

### 5.8 Accents, élisions, traits d'union

- Le lexique est indexé sur des formes normalisées (sans accents, `œ` → `oe`, `æ` → `ae`). La forme d'affichage est restituée à la validation.
- Appui long sur une voyelle ou sur `c` : menu des variantes accentuées (`é è ê ë`, `ç`, etc.), pour forcer une forme.
- L'apostrophe et le trait d'union sont des caractères du lexique (`aujourd'hui`, `peut-être`) et sont insérés automatiquement par la validation (§5.5).
- Après une élision validée (`l'`, `d'`, `j'`, `qu'`, `n'`, `c'`, `s'`, `m'`, `t'`), le mot suivant commence sans espace. Il en va de même d'un tap sur une suggestion qui finit par une apostrophe ou un trait d'union.
- Quand le mot en cours est une élision française (`j`, `qu`), la barre propose la forme élidée (`j'`, `qu'`) avant les complétions.
- **Inversions verbe-pronom** (`est-ce`, `peut-on`, `as-tu`, `a-t-il`) : les lexiques découpent les mots au trait d'union, le moteur ajoute donc au français les inversions d'une liste fermée de verbes courants, quand le lexique connaît le verbe (fréquence : 1/50 de la sienne). Elles sont proposées et corrigées comme les autres mots (`peuton` → `peut-on`, `atil` → `a-t-il`).

### 5.9 Gestes

| Geste | Effet |
|---|---|
| Glisser vers le haut sur une lettre | Majuscule (avec le glissement actif, sauf si le trait écrit un mot court très fréquent, §5.16) |
| Glisser d'une lettre à l'autre | Mot glissé, si « Saisie par glissement » est activée (§5.16) |
| Glisser vers le haut sur l'espace | Insère la suggestion centrale, même si elle ne domine pas (comme un tap sur elle), puis une espace ; sans suggestion, une espace |
| Glisser vers la gauche depuis ⌫ | Efface le mot précédent (espaces de fin comprises ; à défaut de mot, un signe), puis un de plus tous les 0,8 u en continuant ; revenir vers la droite ne restaure rien (issue #33) |
| Glisser horizontalement sur l'espace | Déplace le curseur d'un caractère tous les 0,4 u (flèches ← → envoyées au champ, mot en cours validé tel quel) ; le geste s'active après 0,6 u horizontal, plus qu'en vertical, et la touche n'est alors pas tapée (issue #33) |
| Appui long sur `?123` | Menu ponctuation rapide / panneau « PC » (§5.10) / « Disposition classique » |
| Appui long sur une lettre | Variantes accentuées |
| Appui long sur `↵` | Panneau des émojis (§5.11), dans les profils qui affichent la barre de suggestions |
| Tap sur `>` | Ouvre le tiroir de fonctions (§5.4) ; `<` le referme |
| Appui long sur `>` | Panneau du presse-papiers (§5.13), sans tiroir |
| Appui long sur la puce `📋` ou sur un texte du presse-papiers | Effacer ce texte (§5.13) |

### 5.10 Panneau des touches PC

Pour les usages techniques (SSH, RDP, TeamViewer ; issue #28). Ouvert depuis le menu d'appui long de `?123` (case « PC », profils à disposition compacte), il remplace la couche `?123` ; `ABC` ramène aux lettres.

```
Rangée 1 : Échap Tab Ctrl Alt Début Fin PgPr PgSv Inser Suppr        10 × 1 u
Rangée 2 : F1 … F10                                                  10 × 1 u
Rangée 3 : ABC | F11 F12 ← ↑ ↓ → | C+A+Sup | ⌫                       1,5 + 6 + 1,5 + 1 = 10 u
```

- Chaque touche envoie un vrai événement clavier (`InputConnection.sendKeyEvent`, appui puis relâchement), après validation du mot en cours tel quel.
- `Ctrl` et `Alt` sont **collants** : un tap les active pour la prochaine touche, deux taps rapides les verrouillent, un tap les relâche ; actifs, ils sont affichés enfoncés. Pendant qu'un modificateur est actif, une lettre ou un chiffre tapé sur les lettres ou la couche `?123` part en événement clavier avec le modificateur (`Ctrl+C`, `Ctrl+V`, `Alt+F4`…). Les modificateurs sont relâchés à chaque changement de champ.
- `C+A+Sup` envoie `Ctrl+Alt+Suppr` en une touche ; les clients RDP l'interceptent souvent et ont alors leur propre bouton.
- Ni adaptation, ni suggestions, ni apprentissage sur le panneau.

### 5.11 Panneau des émojis

Issue #26. Ouvert par un appui long sur `↵` (un indice `☺` dans le coin de la touche le signale), seulement dans les profils qui affichent la barre de suggestions (texte : jamais en mot de passe, pavés ni URL). Il remplace la barre et les touches, à hauteur égale :

- **Onglets** (hauteur de la barre) : `ABC` (retour aux lettres), `🕘` (récents), un onglet par groupe Unicode (son premier émoji ; le groupe « composants » est exclu), `⌫` (efface comme la touche).
- **Grille** de 8 × 3 émojis ; glisser horizontalement change de page (numéro `n/N` en bas à droite). Un tap insère l'émoji au curseur, après validation du mot en cours tel quel.
- **Récents** : 32 au plus, le plus récent d'abord, enregistrés dans les préférences ; jamais alimentés en incognito ni dans un champ sans apprentissage (§9.2). Le panneau s'ouvre sur les récents s'il y en a, sinon sur le premier groupe.
- **Données** : l'asset `emoji.txt` (groupe, émoji, version), généré par `./gradlew :tools:buildEmoji` depuis le paquet `unicode-emoji-json` (`docs/DATA.md`). Au chargement, seuls les émojis que la police du système sait dessiner (`Paint.hasGlyph`) sont proposés.
- Pas de recherche par mot-clé ni de choix de couleur de peau en V1. Accessibilité : chaque onglet et chaque émoji est un nœud virtuel.

### 5.12 Panneau Navigation

Issue #37. La case `✥` du tiroir `>` (§5.4) remplace les lettres par le panneau Navigation ; la même case choisie une seconde fois, ou `ABC`, ramène aux lettres. Le tiroir se referme à l'ouverture du panneau.

```
Mot ←  ↑  Mot →  | Tout  Copier  Couper
←      ↓  →      | Sélect.  Coller
ABC  Début  Fin  | Suppr  ⌫
```

- Les flèches, `Début`, `Fin` et `Suppr` envoient de vrais événements clavier (comme le panneau PC, §5.10) ; `Mot ←` et `Mot →` sont `Ctrl` + flèche.
- `Sélect.` bascule le mode Sélection (touche affichée enfoncée) : les déplacements portent alors `Maj` et étendent la sélection. `Tout`, `Copier`, `Couper` et `Coller` sont les actions d'édition de l'éditeur (`performContextMenuAction`) ; elles, et `Suppr`, quittent le mode Sélection, qui est aussi remis à zéro à chaque champ.
- Le mot en cours est validé tel quel avant chaque action. Ni adaptation ni suggestions sur le panneau.

### 5.13 Historique du presse-papiers

Issue #35. Tant qu'il est le clavier actif, NextGlyph écoute les changements du presse-papiers (`OnPrimaryClipChangedListener`) et garde les 10 derniers textes copiés (le plus récent d'abord, sans doublon, 5 000 caractères au plus chacun).

- **En mémoire seulement** : jamais écrit sur disque ni journalisé ; perdu quand le clavier s'arrête.
- Non alimenté en incognito, dans un champ qui ne lit pas le texte (mot de passe, pavés) ni pour un contenu marqué sensible (`ClipDescription.EXTRA_IS_SENSITIVE`).
- **Texte copié seulement** : NextGlyph lit le texte porté par le presse-papiers et n'ouvre jamais une URI (`coerceToText` proscrit). Un fichier, une image ou tout contenu copié sous la seule forme d'un lien interne `content://` n'apparaît donc ni dans l'historique ni dans la puce ; une adresse web copiée comme texte y figure normalement.
- Ouvert par la case `📋` du tiroir `>` (§5.4) ou par un appui long sur `>` : même panneau que les émojis (§5.11), onglets `ABC`, `📋`, `⌫`, grille de 2 × 3 textes sur une ligne, raccourcis avec `…`. Un tap insère le texte au curseur, après validation du mot en cours tel quel.
- **Puce `📋`** (issue #70) : tiroir fermé, la 4ᵉ case de la barre, à droite des 3 suggestions, affiche `📋 ` et le début du texte le plus récent de l'historique (une ligne, tronqué avec `…`, 34 % de la largeur au plus) s'il a été copié il y a **moins de 2 minutes**. Un tap l'insère au curseur, comme dans le panneau. Sans texte récent, la puce n'existe pas et les 3 suggestions reprennent toute la largeur. L'horodatage de l'entrée la plus récente reste **en mémoire seulement** (jamais sur disque) ; la puce suit les règles de confidentialité ci-dessus (historique vide, incognito et contenu sensible : aucune puce) et disparaît à l'expiration des 2 minutes.
- **Effacement à la demande** (mots de passe et autres secrets) : un appui long sur la puce `📋`, ou sur un texte du panneau, le retire de l'historique et de la puce ; s'il est encore le contenu du presse-papiers d'Android, celui-ci est aussi vidé (`clearPrimaryClip` ; texte vide avant Android 9). Un message dit ce qui a été fait. **Limite** : NextGlyph ne peut pas effacer les copies gardées ailleurs (historique du presse-papiers Samsung, synchronisation entre appareils, autres applications) ; le message et l'aide le disent et ne doivent jamais annoncer un effacement complet. TalkBack : action d'appui long « Effacer ».

### 5.14 Raccourcis texte

Une abréviation que l'utilisateur définit (« @@ », « adr ») que la barre propose de remplacer par un texte complet (issue #34).

- **Définition** : dans les réglages (« Raccourcis texte »), l'utilisateur écrit lui-même l'abréviation (1 à 12 caractères, sans espace ; comparée sans tenir compte de la casse) et son texte (1 à 500 caractères, retours à la ligne admis) ; 100 raccourcis au plus. Export et import d'un fichier TSV (`abréviation<TAB>texte`, `\n` pour un retour à la ligne).
- **Proposition** : quand le dernier mot avant le curseur (au sens des espaces) est une abréviation et que le curseur est à la fin d'un mot, sans sélection, la barre n'affiche qu'une case : le texte sur une ligne, en évidence. Elle a priorité sur les suggestions et les raccourcis de la barre e-mail / URL.
- **Aucun remplacement silencieux** : un tap sur la case remplace l'abréviation par le texte (sans espace ajoutée) ; la touche espace garde l'abréviation telle quelle. `⌫` juste après le remplacement rend l'abréviation tapée ; elle ne le fait plus dès que le texte a changé ou que le curseur a bougé.
- **Exclusions** : aucune proposition dans les champs qui ne lisent pas le texte (mot de passe, pavés numériques, §7, §8).
- **Données** : écrites par l'utilisateur, jamais apprises de sa saisie ; aucun compteur d'usage, aucune séquence, aucun horodatage. Fichier à part (`shortcuts.tsv`) dans le stockage privé non sauvegardé ; « Effacer les données apprises » ne les touche pas.

### 5.15 Mode extrême (expérimental)

Réglage facultatif (§14), **désactivé par défaut**, proposé comme une valeur du mode d'adaptation : « Extrême (expérimental) ». Issu du prototype web `prototype/` (X2) et de la simulation `:tools:analyzeExtreme` (X1, [rapport](analysis/X1-mode-extreme.md)). Le mode pousse l'adaptation jusqu'à rendre les lettres impossibles intapables : le clavier ne laisse plus faire que les lettres qui prolongent un mot connu.

**Où il s'applique.** Seulement dans les champs de **prose** : profil Texte à disposition compacte avec suggestions, validation par espace et adaptation, sans barre de raccourcis (`ExtremeActivation.isProse`) ; l'incognito en fait partie, le mode n'écrivant rien de plus. Il est désactivé, et le clavier normal rétabli, dans un mot de passe, un code PIN, les pavés, un e-mail, une URL, un nom de personne, un champ sans suggestions ni validation par espace, **en paysage** et **quand TalkBack est actif** (changement pris en compte à la volée). Il ne se déclenche jamais seul.

**Deux dispositions** (réglage « Disposition du mode extrême »), trois rangées de lettres puis une rangée de fonctions fixe `?123`, `✦`, espace, `↵`, `⌫` (1,3 + 1,2 + 4,5 + 1,3 + 1,7 u), soit la même hauteur que le clavier normal :
- **Classique** (défaut) : les lettres de l'AZERTY ou du QWERTY de l'utilisateur **à leur place** (mêmes largeurs et retraits que §5.1) ; la touche de ponctuation dynamique ferme la troisième rangée ; un emplacement vide complète une rangée courte.
- **Alphabétique** : grille fixe 3 × 9 `abcdefghi` / `jklmnopqr` / `stuvwxyz'`.

**Touche de ponctuation dynamique** (à la case de l'apostrophe, dans les deux dispositions). Son signe suit le mot en cours : `'` après une élision française (`j`, `c`, `qu`…) ou quand au moins 20 % des suites du mot commencent par une apostrophe (`aujourd`) ; `-` quand au moins 20 % commencent par un trait d'union (`peut`) ; sinon `?` quand la phrase commence comme une question et que le curseur suit un mot complet (en français : `pourquoi comment combien où qui quel quelle quels quelles est-ce qu'est-ce`, éventuellement après `et mais alors donc`, ou une inversion de la liste du §5.8 ; en anglais : `what why how who where which do does did is are was were can could would should have has`) ; `,` sinon. La session traite le signe comme celui de la couche `?123` (§5.6 : à l'intérieur d'un mot pour `'` et `-`, ponctuation sinon). Un appui long propose `' , . - ? ! : …`, les signes les plus tapés d'abord (compteurs par signe, §12 ; ordre par défaut à égalité, en incognito, mot de passe et pavés). La touche n'est jamais désactivée et garde son aspect de repos ; elle ne reçoit que les taps de sa propre case, jamais ceux d'une voisine inactive. Les accents ne sont pas des touches : ils sont restitués par la correction (§5.5, §5.8).

**Les touches ne bougent jamais.** Seuls changent l'opacité du fond et l'échelle du libellé, avec la mécanique de §5.2 (gel pendant le toucher, report en saisie rapide, animation de 100 ms, suppression si les animations système sont coupées). Pour une lettre active de poids relatif `r` (`s = √r`, `k` = 1, ou 0,5 en position 1) :

```
opacité     = 1 − 0,8 · k · (1 − (0,55 + 0,45 · s))      (au moins 0,64)
libellé     = 1 + 0,4 · k · (0,3 + 0,4 · s)
débordement = 0,15 case · (libellé − 1) / (libellé maximal − 1)
```

Une lettre **inactive** n'a pas de fond (opacité 0), un libellé à 0,9, un contour pointillé (l'état ne repose pas sur la couleur seule) et se lit à 55 % d'opacité, soit un contraste d'au moins 3:1 sur les deux thèmes (§13, `KeyStyleTest`). Une lettre active agrandie **déborde** dans ses voisines inactives, d'au plus 0,15 case, jamais dans une active.

**Ensemble actif `V(p)`.** Fonction pure du préfixe, de `✦` et de la Prudence (aucun historique) :
- **Position 1** (début de mot) : aucune lettre n'est jamais filtrée ; la modulation est atténuée de moitié (§5.2).
- Ensuite : le plus petit ensemble de lettres dont la masse cumulée atteint `1 − ε` de la masse des lettres de la grille (fin de mot et trait d'union exclus ; une lettre de probabilité nulle n'est jamais active), `ε` suivant la Prudence : **0,01 % (Prudente), 0,02 % (Normale), 0,05 % (Audacieuse)**. Sans lettre possible (mot fini, rien ne le prolonge), préfixe inconnu ou sans lexique : toutes les lettres sont actives, au repos.
- **Lettres protégées** : celles qui prolongent un mot du dictionnaire personnel ou un nom de contact (§6, §10.5) sont toujours actives, quelle que soit leur masse (`PredictionStack.protectedMask`).
- Les probabilités sont celles de la distribution mélangée bilingue (§10.6), **signes omis compris** (`Predictor.typingDistribution`) : aux mots qui commencent par le préfixe s'ajoutent, avec le poids que leur donne la correction (§5.5, §10.4), ceux qui s'écrivent avec une apostrophe ou un trait d'union non tapé (`aujourd'hui`, `peut-être`) et les élisions françaises (`ces` → `c'es`). Le `t` de `cest` reste ainsi tapable et la validation écrit `c'est`.

**Zones de frappe.** Les cases ne bougent pas ; les zones invisibles changent de propriétaire, par un **diagramme de Voronoï pondéré** (`ExtremeDecoder`). Le centre de la gaussienne d'une lettre est celui de sa case, **décalé du décalage appris** par l'utilisateur pour la disposition affichée (« Modèle spatial du mode extrême » ci-dessous) ; sans apprentissage, c'est le centre de la case :
1. un tap sur la rangée de fonctions donne la touche touchée ;
2. un tap dans le **noyau** (moitié centrale, `TapDecoderConfig.coreFraction`) de la case d'une lettre active donne cette lettre ;
3. ailleurs dans la zone des lettres, y compris dans une case inactive ou un emplacement vide : la lettre **active** qui maximise `N(point ; centre de sa case, σ) · max(r, minPrior)^λ`, avec `σ`, `λ` et `minPrior` de `TapDecoder` (§5.3) ; à score égal, la case touchée l'emporte. Une seule lettre active : elle reçoit toute la zone.

**Modèle spatial du mode extrême** (issue #106, `nextglyph.engine.extreme.ExtremeTapLearner`). Un `SpatialModel` (§5.3, lettres `a`–`z`, décalage seulement, borné à 0,25 case, ramené vers 0 tant que l'échantillon est petit) **par disposition** (classique, alphabétique), séparé du modèle normal : les dispositions et la forme des zones diffèrent, l'habitude du mode normal ne s'y transpose pas (mesure NC2, `docs/analysis/NC2-fautes-structure-modele-extreme.md`). Il ne sert qu'au centre des gaussiennes de l'étape 3 ; le noyau d'ancrage (étape 2) reste celui de la case visible. L'apprentissage se fait à la **validation du mot sans annulation** :
- l'**étiquette** est la lettre du mot finalement validé, jamais la lettre décodée ; la frappe est exprimée par rapport à la case de cette lettre (`ExtremeCells`) ;
- seules les frappes **informatives** sont retenues, selon la situation et jamais selon l'endroit où le doigt est tombé : première lettre du mot, ou lettre qui avait **une voisine active à moins de 1,5 case** au moment de la frappe ; jamais une frappe redistribuée (hors de sa case, zone élargie) ni en mode libre `✦` ;
- le mot validé doit avoir autant de lettres que de frappes (une omission, une lettre en trop, une élision ou un trait d'union omis l'écartent) et au plus 2 lettres différentes de celles décodées ; seules les lettres `a`–`z` sont apprises ; une frappe à plus d'une demi-case de sa lettre est ignorée ;
- ⌫ juste après la validation, une annulation, un mot libre, un curseur déplacé ou un champ changé n'apprennent rien ; mêmes exclusions que le modèle normal (incognito, mot de passe, code PIN, pavés).
Les positions en attente (bornées à 64) ne vivent qu'en mémoire vive et ne sont jamais enregistrées ; seuls les agrégats par lettre le sont (§12).

Le décodage utilise toujours l'état logique du préfixe courant, même si l'image affichée est gelée ou en retard. Le décodeur de la simulation hors ligne (`ZoneDecoder`) et celui du clavier sont comparés par un test croisé.

**Correction automatique sûre** (issue #104, mesures [NC4](analysis/NC4-cout-et-mode-extreme.md)). La décision de validation du §10.4 vaut aussi en mode extrême, sur les deux dispositions, avec les mêmes seuils de prudence, le même juge neuronal et les mêmes refus appris. La vraisemblance d'une frappe part du **point réel** et des cases de la disposition affichée, avec le modèle spatial extrême de cette disposition, jamais le modèle normal : une frappe ayant pu être redistribuée vers une lettre active, la lettre voulue n'est pas forcément celle qui est écrite. Deux règles propres au mode :
- le décodeur ne corrige que vers le mot que le moteur classe **lui aussi en tête**, comme correction ; il peut donc retenir une correction du moteur qu'il ne confirme pas, mais jamais imposer un mot à lui seul (`NoisyConfig.extremeSoloThreshold` = `null`) ;
- le moteur (candidats, barre, ensemble actif) ne lit pas ces positions.

Le mot libre `✦` n'est jamais corrigé ; `✦` verrouillé garde la validation normale. Les positions sont oubliées au changement de champ ou de disposition, au déplacement du curseur, à la suppression d'un mot et après un glissement ; un mot rouvert par ⌫ retrouve les siennes.

La règle « faute probable » (§10.5) vaut aussi en mode extrême : un mot inconnu que la correction sûre juge fautif et qui est laissé tel quel n'entre dans le dictionnaire qu'après `learn.heldOccurrences` (5) validations, au lieu de `learn.minOccurrences`. Le mot libre `✦` reste adopté aussitôt.

**Touche `✦`** (quatrième rangée). Elle rend toutes les lettres actives (au repos, décodage purement spatial) :
- **un appui** : libre pour **un mot** (`✧`, fond surligné) ; le mot est inséré **tel quel** à sa validation (aucune correction, aucune complétion, aucune restitution d'accent), puis `✦` retombe ;
- **double appui** (dans le délai de double appui du système) **ou appui long** (menu à une case `🔒`) : **verrouillé** (cadenas affiché), avec le comportement normal de NextGlyph : validation et correction habituelles. Un appui le lève ; le verrou est **levé à chaque nouveau champ** ;
- état exposé à TalkBack comme « lettres libres, pour un mot / verrouillées ».

**Adoption.** Un mot libre validé sans annulation est **adopté** dans le dictionnaire personnel (§10.5), s'il n'est pas déjà connu, avec les mêmes exclusions que partout (incognito, mot de passe, `NO_SUGGESTIONS`) et selon les mêmes règles de forme ; ⌫ juste après la validation l'annule et l'écarte. Il n'attend donc pas `learn.minOccurrences` validations. `↵` tapée juste après le mot (envoi d'un message) l'adopte aussi, sans rien changer au texte ; verrouillé (`✦` double appui), le mode garde la validation normale, donc l'adoption normale (§10.5).

**Accessibilité.** Le mode est inactif sous TalkBack ; pour les autres technologies d'assistance, une lettre inactive est décrite « inactive » et n'est pas activable.

**Hors périmètre** (suivi) : touche d'accent cyclique, mesures de vitesse, affichage de l'accent en cours de composition.

### 5.16 Saisie par glissement (expérimental)

Réglage « Saisie par glissement (expérimental) » (§14), **désactivé par défaut** ; éteint, le clavier se comporte exactement comme sans lui et ne charge rien. Le doigt relie les lettres d'un mot sans se lever ; le mot est lu au lever (issue #31, `nextglyph.engine.glide`).

**Quand.** Champs où un mot est en composition (§9), hors champs à raccourcis (e-mail, URL). Jamais en mot de passe, pavés, `NO_SUGGESTIONS`, sur la couche `?123` ni avec TalkBack. En mode extrême (§5.15) : disposition classique seulement, en début de mot ou avec `✦` verrouillé, quand toutes les lettres sont là.

**Geste.** Un seul doigt posé, parti d'une lettre et éloigné d'au moins 0,9 touche. En dessous, c'est une frappe ordinaire ; au-delà, la touche de départ n'est plus tapée et le tracé s'affiche. Un autre doigt posé pendant le glissement est ignoré ; deux doigts posés avant : de la frappe. Conséquence : glisser vers une touche voisine pour corriger un appui n'est plus possible.

**Lecture.** Une seule fois, après le lever, hors du fil de l'interface : rien n'est calculé ni proposé pendant le geste, et le tracé n'a pas d'horodatage. Le modèle appris (`glide.nggm`, 441 Ko, `docs/analysis/G1c-glissement-francais.md`) donne pour chaque point la probabilité de chaque touche d'après les centres des touches affichées ; les mots des lexiques actifs (mots appris et contacts compris) sont alignés sur tout le tracé, puis classés avec leur fréquence, le mot précédent et le poids des langues (§10.6). Lettres doublées, accents, apostrophes et traits d'union ne se tracent pas (`lhomme` → `l'homme`). Un mot d'une seule touche (`a`, `y`) se tape. Une action faite avant la fin de la lecture l'attend (1 s au plus) : le texte garde l'ordre des gestes. Si entre-temps le curseur a bougé, si du texte a été sélectionné ou si le champ a changé, le mot n'est pas écrit.

**Insertion.** Le mot en cours est d'abord validé comme par l'espace (§5.5). Le mot glissé est inséré avec une espace automatique (§5.6), précédé d'une espace après une lettre, un chiffre ou un signe fermant, avec la majuscule due (§5.7). La barre montre le mot inséré au centre et deux autres lectures ; un tap sur l'une d'elles le remplace. ⌫ juste après efface le mot entier.

**Trait vers le haut.** Un trait presque droit vers le haut depuis une lettre reste sa majuscule (§5.7), sauf en début de mot s'il se lit comme un mot de deux touches très fréquent (au moins 1 mot sur 1000 : `de`, `ce`, `se`, `my`) : le mot est inséré et la barre propose la majuscule à droite.

**Vie privée.** Le tracé ne vit qu'en mémoire, jusqu'à la fin de la lecture ; il n'est ni enregistré ni journalisé. Rien n'est appris d'un mot glissé : ni dictionnaire personnel, ni modèle spatial, ni carte de frappe, ni mesures de saisie.

**Langues.** Entraîné pour le français et l'anglais. Les autres langues actives fonctionnent, avec une précision non mesurée et sans doute nettement moindre.

### 5.17 Entraînement à la frappe

Issue #107. Écran **facultatif** ouvert depuis les réglages (`TrainingActivity`, non exportée) : l'utilisateur recopie **5 phrases** avec le clavier NextGlyph lui-même. Il choisit la disposition (clavier normal, mode extrême classique, mode extrême alphabétique) et la langue parmi les langues actives. Si NextGlyph n'est pas le clavier courant, l'écran le dit et propose de le choisir (ou de l'activer) ; la séance ne commence pas sans lui. Le bouton « Quitter » abandonne la séance à tout moment, sans résultat ; retirer des réglages la langue de la séance l'arrête aussi. La calibration des phrases déjà validées, elle, est conservée.

**Phrases.** `ime/src/main/assets/training/<fr|en|es|nl>.tsv` : UTF-8, sans en-tête, `identifiantTatoeba<TAB>phrase`, dans l'ordre d'utilité. Chaque séance prend les 5 suivantes et reboucle ; seul le rang de la prochaine phrase est retenu, par langue. Sans fichier pour la langue, la séance est indisponible.

**Variante britannique** (issue #143). Quatre phrases anglaises à graphie américaine (`11956622` : `apologized`, `neighbors` ; `1399` : `apologized` ; `1404` : `math` ; `2079` : `favorite`), qu'un utilisateur UK recopierait à la britannique, sont écartées de la liste servie en variante britannique seulement ; le corpus `en.tsv` reste inchangé (200 phrases) et la variante américaine sert les 200, records inchangés. Le filtre (`TrainingSentences.served`) lit la variante en cours à chaque liste servie par l'entraînement et la course : un changement de variante à chaud s'applique dès la séance suivante. « Mots qui tombent » et « Mots dictés » gardent la liste entière ; « Mots dictés » admet les deux graphies (§5.20).

**Champ d'entraînement.** Le champ demande disposition, langue et calibration par ses `privateImeOptions` (`nextglyph.training:v1;…`). Le service ne les accepte que si le nom de paquet du champ **et** l'identité Unix de l'application qui l'affiche sont les siens : une autre application ne peut rien déclencher. Elles ne valent que pour ce champ et ne modifient aucun réglage ; le verrou de langue du menu de l'espace y est ignoré. La disposition AZERTY / QWERTY reste celle de l'utilisateur.

Dans ce champ : **aucune lettre n'est forcée vers la phrase attendue** ; ni correction automatique, ni complétion, ni restitution d'accent, ni glissement, ni prédiction du mot suivant, ni raccourci de texte, ni soulignement du correcteur d'Android. L'adaptation des touches et, en mode extrême, le filtrage des lettres restent ceux d'ordinaire. Rien n'est appris ni compté : ni dictionnaire personnel, ni mots en attente, ni refus, ni mesures de saisie (§15.4), ni carte de frappe (§15.5).

**Pas d'insertion en bloc.** Le clavier n'y a ni tiroir `>`, ni panneau des émojis, du presse-papiers, Navigation ou PC, ni puce de collage, ni échappatoire « Classique » (la barre reste, à sa hauteur habituelle). Le champ refuse le collage (menu, `Ctrl+V`), le texte glissé-déposé et le remplissage automatique. Garde-fou de la mesure : un seul changement qui insère au moins deux lettres ou chiffres invalide la phrase (ni vitesse, ni erreurs, ni calibration) ; l'écran le dit et la fait recommencer.

Le mode extrême n'est proposé qu'en portrait et sans TalkBack (§5.15) ; en paysage pendant la séance, la phrase en cours est suspendue puis recommence. Rien n'est compté tant que le clavier affiche une autre disposition que celle 
choisie (TalkBack ou paysage survenu pendant la séance) : la phrase recommence. La rotation conserve la séance et le texte. Les boutons « Quitter » et « Phrase suivante » sont hors du défilement : sous le contenu en portrait, en colonne à droite en paysage, où la barre de titre se masque pendant la séance et la phrase s'écrit plus petit, pour que phrase, champ et « Quitter » restent atteignables clavier ouvert.

**Mesures.** « Phrase suivante » (ou Entrée) est refusée tant que moins de la moitié de la phrase est tapée, pour qu'une 
phrase bâclée ne sorte pas du compte avec ses erreurs. La comparaison ignore majuscules, accents, apostrophes, traits 
d'union et ponctuation. Le chronomètre part à la première frappe de chaque phrase et s'arrête à sa dernière modification, chaque intervalle entre deux changements comptant pour 5 s au plus (une pause n'est pas de la saisie) ; la première frappe n'entre pas dans la vitesse (mots de 5 caractères par minute). Les caractères du texte final comptent, espaces comprises, y compris celles que le clavier ajoute de lui-même (hors blancs de début et de fin), sans dépasser le texte comparé augmenté de la ponctuation de la phrase : de la ponctuation ou des espaces répétées, que la comparaison ignore, n'ajoutent pas de vitesse. La part d'erreurs compte les fautes restées dans le texte **et** celles qui ont été effacées ou réparées au curseur, chacune une seule fois. Par disposition, après les 5 phrases : nombre de séances, dernière et meilleure (vitesse × (1 − part d'erreurs)), et part de ratés par lettre, dessinée par la vue de la carte de frappe (grisée sous 20 essais) sur la disposition des lettres (AZERTY ou QWERTY) que le clavier affichait pendant la dernière séance, quelle que soit la langue de l'écran.

**Calibration.** L'étiquette d'une frappe est la lettre de la phrase **attendue**, avec les règles de `ExtremeTapLearner` (§5.15) : mots tapés à la bonne longueur seulement, au plus deux lettres différentes, frappes informatives. Elle alimente le modèle spatial de la disposition travaillée ; en mode extrême, seulement si « Apprendre mes frappes en mode extrême » est activé.

**Poids plafonné.** Une touche dont le modèle compte déjà 20 frappes (`TrainingCalibration.MAX_SAMPLES_PER_KEY`), naturelles ou d'entraînement, n'en reçoit plus : l'entraînement ne sert qu'au démarrage à froid, puis la frappe naturelle le dilue. Mesure sur utilisateurs simulés dans `docs/DECISIONS.md`.

**Socle pour les jeux** (`nextglyph.engine.training`, issues #108 à #110) : lecture et tirage des phrases, comparaison, vitesse et erreurs avec horloge injectée, options privées du champ. Un jeu demande « ne calibre pas » : sa frappe sous pression n'alimente jamais le modèle.

### 5.18 Jeu « Bats ton record »

Issue #108. Ouvert depuis l'écran d'entraînement (§5.17) par le bouton « Bats ton record », dans la disposition et la langue qui y sont choisies (`RaceActivity`, non exportée). Une **course** porte sur une phrase du projet, recopiée avec le vrai clavier. L'écran propose d'abord la première phrase sans record ; « Précédente » et « Suivante » en choisissent une autre, et « Rejouer » relance la même aussitôt.

**Course.** Le champ est celui de l'entraînement (mêmes interdits : ni correction, ni suggestion, ni collage, ni insertion en bloc), avec « ne calibre pas » : **aucune frappe de jeu n'alimente un modèle spatial, le dictionnaire, les refus, les mesures de saisie, les cartes de frappe ni les résultats de l'entraînement**. Le chronomètre part au premier caractère qui compte (une espace ou une ponctuation seule ne le lance pas) et la course s'arrête dès que le texte est celui de la phrase (majuscules, accents et ponctuation ignorés). Il n'y a pas de validation : tant qu'un mot est faux, la course continue, et l'écran signale la faute quand la longueur de la phrase est atteinte. Un **clavier physique** (Bluetooth, USB) est refusé dans le champ, ici comme à l'entraînement (§5.17), avec un message ; le clavier à l'écran, TalkBack, la navigation et le retour restent libres. « Recommencer » repart de zéro ; la rotation aussi.

**Record.** Une course terminée devient le record de la phrase (par disposition et par langue, et par ordre AZERTY ou QWERTY du clavier sauf en grille alphabétique) si toutes ces conditions sont réunies :

- aucune **pause** de plus de 5 s entre deux changements du texte, et l'écran n'a pas été quitté en route ;
- une **part d'erreurs** (fautes effacées ou réparées, comme au §5.17) d'au plus 10 % ;
- un **temps net** (temps mesuré divisé par la part de frappes justes, donc à phrase égale l'inverse de la vitesse nette) strictement inférieur à celui du record, ou pas encore de record.

Une disposition qui change en cours de route (TalkBack, paysage) ou un autre clavier vident le champ et recommencent la course. Le temps d'un mot est l'instant où la phrase est juste jusqu'à ce mot, moins celui du mot précédent, divisé par la même part de frappes justes : le temps net d'une course est la somme de ses mots.

**Fantôme.** La première course d'une phrase se fait sans fantôme. Ensuite, une seconde barre avance au rythme du record, mot par mot, sous la légende « Mots du record : n sur m » ; celle du joueur, « Vos mots : n sur m ». Sans les animations du système, la barre du record saute d'un mot à l'autre. Le fantôme avance au temps **net** et le joueur au temps du chronomètre : après une faute, on peut arriver avant lui sans battre le record, et le bilan donne alors le temps mesuré et la pénalité ajoutée.

L'ordre AZERTY ou QWERTY d'une course est celui que le clavier affiche à la première frappe (le fantôme est relu à ce moment s'il a changé depuis le départ) ; s'il change ensuite, la course est arrêtée avec un message et le record ne change pas.

**Badges**, locaux : « Première course » (une course terminée), « Record battu », « Course sans faute » (rien de corrigé, sans pause) et « Les 26 lettres en grille alphabétique » (les phrases qui ont un record en mode extrême alphabétique réunissent les 26 lettres). Ni compte, ni réseau, ni partage, ni notification, ni série de jours.

**Stockage** (§12) : une chaîne versionnée (`g1`), une ligne par record, rangées par clé, avec une **empreinte** (CRC-32) du texte de la phrase : un texte modifié sous le même numéro fait ignorer l'ancien record, que la course suivante remplace ; au plus 4000 records de 64 mots, chaque mot borné à 10 minutes. La lecture est tolérante : autre version ou taille démesurée, état vide ; ligne abîmée, ignorée ; record d'une phrase dont le nombre de mots a changé, oublié. À l'ouverture du jeu, les records de phrases disparues ou modifiées sont **purgés**. Elle est fuzzée (`docs/TESTING.md`).

**Variante britannique** (issue #143). La clé d'un record porte la langue (`en`) et non la variante : un record reste valable dans les deux variantes tant que sa phrase est servie. En UK, les quatre phrases américaines (§5.17) ne sont plus proposées, donc leurs records ne sont ni relus ni choisis (fantôme, meilleure course, choix des phrases, badge de l'alphabet) ; ils restent pourtant rangés tels quels pour rester valables en US, et la purge à l'ouverture garde la liste brute du corpus. Les records UK des autres phrases restent valables et les badges déjà obtenus ne sont pas retirés. Le badge « Les 26 lettres en grille alphabétique » ne compte que les phrases servies dans la variante en cours.

La logique (course, fantôme, records, badges) est dans `nextglyph.engine.training.game`, avec horloge injectée, réutilisable par les jeux suivants (#109, #110).

### 5.19 Jeu « Mots qui tombent »

Issue #109. Ouvert depuis l'écran d'entraînement (§5.17) par le bouton « Mots qui tombent », dans la disposition et la langue qui y sont choisies (`FallingActivity`, non exportée). But premier : apprendre la grille alphabétique du mode extrême. Le champ est celui des jeux (§5.18) : vrai clavier, clavier physique refusé, **aucune frappe n'alimente un modèle** ni une mesure.

**Mots.** Tirés des seules phrases d'entraînement du projet, jamais du dictionnaire personnel ni des contacts : 3 à 8 lettres (`a`–`z` une fois les accents retirés), en minuscules avec leurs accents ; sont écartés les mots à apostrophe ou trait d'union, à chiffre, et ceux qui portent une majuscule ailleurs qu'en début de phrase (noms propres). Jamais deux mots à l'écran avec la même première lettre ; les huit derniers tirés sont évités. Le tirage favorise les mots aux lettres rares dans ce lot.

**Partie.** 20 mots, 3 vies. Un mot est détruit dès que toutes ses lettres sont tapées (accents et majuscules ignorés), sans valider ; le mot visé est encadré et ses lettres tapées sont soulignées. Une espace ou Entrée abandonne le mot entamé ; un début qu'aucun mot n'a est signalé ; deux lettres ou plus arrivées d'un coup ne comptent pas. Un mot qui touche le bas coûte une vie et son texte reste écrit ; s'il était visé, les lettres des 400 ms suivantes (temps de jeu) sont ignorées avec un message, pour que la fin du mot ne vise pas un autre mot. Juste après un mot détruit, le clavier peut encore le composer : la frappe suivante est alors reconnue sans lui. Décompte de 3 s avant de partir, qui attend que le clavier soit là ; les lettres tapées pendant le décompte sont ignorées (sans cela, des pauses répétées permettraient de gagner sans chute). Si le clavier à l'écran reste masqué (clavier physique), un message dit de l'afficher.

**Vitesse.** Lente (défaut, 18 s de chute, 2 mots au plus), normale (13 s, 3) ou rapide (9 s, 4). L'allure part à 0,85, monte de 0,04 par mot détruit et descend de 0,15 par mot manqué, entre 0,7 et 1,5. Un mot à l'écran au départ, un de plus tous les trois mots détruits, dans la limite de la vitesse et de la hauteur disponible. Tous descendent à la même allure : aucun n'en rattrape un autre. Score : 10 points par lettre, multipliés par l'allure.

**Pause.** La partie attend quand l'écran est quitté ou couvert, que le clavier est masqué ou change, que la disposition affichée n'est plus la bonne, à la rotation, ou par le bouton « Pause » ; « Reprendre » relance le décompte. Si l'ordre AZERTY ou QWERTY affiché change après la première frappe, la partie est arrêtée sans score. En pause, les mots sont masqués. Une partie commencée avec chute puis reprise là où les mots n'ont plus la place (paysage à texte agrandi) passe sans chute et perd son score : un message le dit avant « Reprendre ». Un pas de temps ne compte jamais plus de 100 ms : un saut d'horloge ne fait pas perdre de vie. « Quitter » abandonne : rien n'est enregistré.

**Sans chute.** Animations système coupées ou TalkBack actif : un mot à la fois, écrit et annoncé, sans limite de temps ni vie, avec « Passer ce mot ». Les badges comptent ; aucun score n'est gardé. Si ce réglage change en cours de partie, elle est abandonnée avec un message. Sans chute, un clavier refusé ne met rien en pause.

**Affichage.** Une seule vue dessinée (`FallingView`), sans allocation par image ; la boucle `Choreographer` est arrêtée en pause et hors écran. La surface prend la hauteur laissée par le champ, les boutons et le clavier ; en paysage, les boutons puis les compteurs vont dans une colonne latérale, « Pause » et « Quitter » côte à côte jusqu'à un texte à 115 % (libellé sur une ligne, réduit au besoin), pour que « Manqué : … » reste au-dessus du clavier. Deux lignes sont réservées aux messages en portrait, une en paysage ; cette réserve vide ne compte pas dans le manque de place. Si, clavier ouvert, moins de 2,4 lignes de mots restent visibles, la chute s'arrête (mesuré sur émulateur 2400 × 1080, densité 480, clavier à la hauteur par défaut : en paysage, chute et score à texte 100 %, avec des mots à environ 2,4 lignes de haut à parcourir ; sans chute à 200 %) : la partie continue sans chute sur le mot le plus bas, les mots sortis après lui ne comptent pas, un message le dit et aucun score n'est gardé. Le mode extrême reste réservé au portrait.

**Score et badges** (§12) : le meilleur score par disposition, langue et vitesse (et par ordre AZERTY ou QWERTY, celui que le clavier affiche, sauf en grille alphabétique), et les badges « Première partie » (une partie finie, gagnée ou perdue), « Tous les mots, sans en manquer un » et « Une partie finie en grille alphabétique » (les 20 mots sortis sans perdre les trois vies ; sans chute, sans mot passé). Chaîne versionnée (`f1`), 60 scores au plus, lecture tolérante, fuzzée.

La logique (tirage à graine injectée, simulation à pas de temps injecté, scores) est dans `nextglyph.engine.training.game`, sans Android ni horloge.

### 5.20 Jeu « Mots dictés »

Issue #110. Ouvert depuis l'écran d'entraînement (§5.17) par le bouton « Mots dictés », dans la disposition et la langue qui y sont choisies (`DictationActivity`, non exportée). Le téléphone dit un mot et on l'écrit avec le vrai clavier : orthographe et vitesse. Le champ est celui des jeux (§5.18) : clavier physique refusé, **aucune frappe n'alimente un modèle** ni une mesure.

**Mots.** Une séance compte 10 mots différents, pris chacun dans une phrase d'entraînement différente du projet, jamais dans le dictionnaire personnel ni dans les contacts : 4 à 12 lettres, ni premier mot de la phrase, ni majuscule, ni apostrophe, trait d'union ou chiffre, écrit une seule fois dans la phrase. En français, les mots dont ni la voix ni la phrase ne fixent la graphie sont écartés (accord qui dépend de qui parle, « Tu m'as trouvée… » ; genre ou nombre libre, « sans elle », « sans explication »), par numéro de phrase (`DictationWords`), à relire quand le corpus change.

**Homophones.** La voix dit le mot, la phrase qui le contient, puis le mot encore ; la phrase est affichée, le mot masqué. Les mots qu'une phrase ne suffit pas toujours à départager (vers, verre, vert, ver) ne sont **pas dictés** : une liste par langue, dans `Homophones`, courte et volontairement large, **non exhaustive**. Les accords muets relèvent de l'orthographe.

**Réponse.** Une espace ou Entrée valide. Majuscules et **accents ne sont pas exigés** : la réponse sans accent est acceptée et la bonne orthographe est montrée. En anglais, les graphies américaine et britannique valent toutes les deux (`apologized`/`apologised`, `math`/`maths`), d'après la table de la variante britannique (§10.6, `en-GB.variants.tsv`) ; l'écran montre celle de la phrase. Plusieurs lettres arrivées d'un coup sont refusées. « Réécouter » redit le mot, « Passer » montre sa réponse et va au suivant, « Quitter » abandonne sans rien enregistrer. Le bilan donne les mots justes, le score, le meilleur score et les mots à revoir.

**Score.** 100 points par mot juste, plus jusqu'à 100 de rapidité : le bonus décroît jusqu'à zéro en 3 s plus 0,8 s par lettre (dont environ 1 s pour le mot lui-même). Le chronomètre part **quand la voix commence le mot seul** (`onStart` ; à défaut à la fin du mot, puis à la fin de la prononciation), ou quand son écoute est coupée (« Réécouter », autre son, écran quitté). Il ne repart jamais de zéro. Il s'arrête quand l'écran est quitté ou couvert ; au retour, si la voix redit un mot pas encore entendu en entier, il attend qu'elle reprenne, qu'elle échoue (panne, volume nul, son pris) ou qu'une lettre soit tapée, le temps déjà compté restant acquis. Sinon (mot entendu, TalkBack) il repart tout de suite. À volume des médias nul, rien n'est dit : le mot n'est pas compté comme entendu et le chronomètre ne part pas. Un mot dont aucun son n'est sorti (réponse avant la voix, volume nul, panne) vaut 100 points, sans bonus. Si l'ordre AZERTY ou QWERTY affiché change après la première frappe, la séance est arrêtée sans score.

**Voix.** La synthèse vocale du système, **hors ligne seulement** : une voix de la langue, installée (sans `KEY_FEATURE_NOT_INSTALLED`) et sans besoin du réseau (`isNetworkConnectionRequired` faux) ; la meilleure qualité d'abord. La voix est **revérifiée avant chaque prononciation** : le moteur doit annoncer la voix choisie, installée et sans réseau (un moteur mort peut être remplacé par le système) ; sinon une autre voix convenable est choisie, et à défaut rien n'est dit et l'écran l'explique. NextGlyph se fie à ce que le moteur déclare de ses voix. Sans voix convenable, ou si le moteur est absent, en erreur ou muet (8 s au démarrage, 30 s par prononciation), le jeu l'explique et propose « Réglages de synthèse vocale » et « Réessayer ». NextGlyph ne télécharge rien. La voix s'arrête quand l'écran n'est plus devant et à la rotation, et le moteur est libéré (`shutdown`) quand l'écran disparaît. Elle passe par le volume des médias, demande le focus audio (les autres sons peuvent baisser) et se tait si une autre application le reprend, ce que l'écran dit quand un mot était en cours ; un volume nul est signalé. L'écran dit aussi que le moteur vocal est une application distincte.

**TalkBack et audition.** Sous TalkBack, rien n'est dit sans demande : « Réécouter » parle après 0,9 s, le temps que TalkBack annonce le bouton. La phrase masquée se lit à la demande (« mot masqué »). Ce jeu demande d'entendre : l'écran le dit et propose « Bats ton record ».

**Limite.** Le clavier garde les aides de la disposition choisie (adaptation des touches ; lettres inactives en mode extrême, §5.15), qui peuvent souffler l'orthographe.

**Score gardé** (§12) : le meilleur par disposition et langue (et par ordre AZERTY ou QWERTY, sauf en grille alphabétique). Chaîne versionnée (`d1`), 20 scores au plus, un score nul n'est pas gardé, lecture tolérante, fuzzée.

La logique (tirage à graine injectée, cycle de vie de la voix derrière `SpeechEngine`, séance à horloge injectée, scores) est dans `nextglyph.engine.training.game` ; `ime` n'apporte que l'écran et `SystemSpeech`, la synthèse vocale du système.


---

## 6. Noms et prénoms des contacts

### 6.1 Permission

- `READ_CONTACTS`, **optionnelle**, demandée depuis l'activité de réglages (un `InputMethodService` ne peut pas afficher lui-même la demande).
- Le clavier fonctionne normalement sans cette permission.
- Un réglage permet de désactiver la fonctionnalité et d'effacer immédiatement le sous-lexique contacts.

### 6.2 Collecte

- Source : `ContactsContract.Data` avec `StructuredName` (prénom, nom, deuxième prénom) ; `Nickname` en option.
- Mise à jour : `ContentObserver` sur `ContactsContract.Contacts.CONTENT_URI`, avec reconstruction en arrière-plan.
- Le sous-lexique est séparé du lexique principal et **n'est jamais écrit sur le disque** : les noms sont relus du carnet à chaque démarrage du clavier et à chaque modification, puis gardés en mémoire seulement (`docs/DECISIONS.md`, 2026-11-19, « M4 dans l'IME »). Couper la fonction (ou retirer la permission) les efface aussitôt.
- Lecture : prénom, nom et deuxième prénom (`StructuredName`), surnom (`Nickname`), lignes réunies par contact ; au plus 20 000 contacts. Aucun nom n'est journalisé.

### 6.3 Utilisation

- Chaque nom est indexé sous forme normalisée (`helene`) avec sa forme d'affichage (`Hélène`). Les noms composés (`Jean-Pierre`) sont indexés en entier.
- Poids de base : équivalent à un mot de fréquence moyenne (`contacts.baseShare`, 1e-5 de la masse du lexique), croissant avec le nombre de contacts qui portent le nom (`1 + ln n`, plafonné à 3).
- **Bonus de contexte** (`contacts.contextBoost`, multiplicatif) :
  - champ de type `TYPE_TEXT_VARIATION_PERSON_NAME` ;
  - début de message ou de champ ;
  - après « bonjour », « salut », « coucou », « cher », « chère », « avec », « chez », « à », « pour », « @ » ;
  - premier caractère tapé en majuscule ;
  - après un autre nom de contact (prénom → nom).
- Un nom qui est aussi un mot courant (« Rose », « Pierre », « Marie », « Olive ») n'est mis en majuscule que si le contexte le justifie ; sinon le mot courant l'emporte.
- **Lecture du contexte** (`ContactContext.read`) : le mot en cours est écarté ; s'il ne reste que des blancs, c'est un début de message ; sinon le mot précédent est la dernière suite de lettres, apostrophes et traits d'union, une virgule étant sautée (« Bonjour, Gw ») ; un `@` est lui-même le mot précédent ; tout autre signe : pas de mot précédent. « Majuscule tapée » : première lettre du mot en capitale sans que la majuscule automatique l'impose.
- **Réalisation** (`nextglyph.engine.contacts`, `docs/DECISIONS.md`, 2026-11-19). Chaque indice vrai ajoute un niveau (0 à 2) ; le poids des noms est multiplié par `contacts.contextBoost`^niveau (4 : ×1, ×4, ×16). Mots déclencheurs français et anglais (`bonjour`, `salut`, `coucou`, `cher`, `chère`, `avec`, `chez`, `à`, `pour`, `@`, `hello`, `hi`, `hey`, `dear`, `with`, `to`, `for`, `from`). « Majuscule tapée » : majuscule de l'utilisateur, pas la majuscule automatique de début de phrase. Au niveau 0, un nom qui est aussi un mot du lexique pèse au plus le quart de la fréquence de ce mot, et aucun nom ne peut être inséré par complétion ou correction (§5.5, cas 2) ; il reste proposé dans la barre. Les particules (`de`, `van`...) ne sont pas indexées ; les noms sont communs aux deux langues.

---

## 7. Profil Mot de passe

### 7.1 Disposition

```
Rangée 1 : @ # $ % & * - _ ! ?
Rangée 2 : 1 2 3 4 5 6 7 8 9 0
Rangée 3 : a z e r t y u i o p
Rangée 4 : q s d f g h j k l m
Rangée 5 : ⇧ w x c v b n ⌫
Rangée 6 : ?123 , espace . ↵
```

- QWERTY : mêmes rangées 1 et 2 ; rangée 3 `q w e r t y u i o p`, rangée 4 `a s d f g h j k l` (retrait de 0,5 u, lettres de 19/18 u pour tenir 10 u), rangée 5 `⇧ z x c v b n m ⌫` (`⇧` et `⌫` à 1,5 u).
- AZERTY, rangée 5 : `⇧` 2 u, 6 lettres de 1 u, `⌫` 2 u. Rangée 6 : `?123` 1,5 u, `,` 1 u, espace 4,5 u, `.` 1 u, `↵` 2 u. Toutes les touches font au moins 1 u (36 dp à 360 dp, §13).
- Couche `?123` du mot de passe, 3 rangées : `[ ] { } < > ^ ~ | \`, `/ + = ' " ; : € £` suivi d'un accent grave, puis `ABC` (1,5 u), `( ) § ° ¥ ¢`, `⌫` (2,5 u).
- Hauteur indicative : ~ 230 dp. La compacité passe ici après la fiabilité.
- `⇧` explicite : un appui = une majuscule, double appui = verrouillage (second appui dans le délai de double appui du système, 300 ms par défaut), un appui sur la majuscule active ou verrouillée l'annule. État toujours visible : touche `⇧` surlignée quand la majuscule est active, libellé `⇪` quand elle est verrouillée, lettres affichées en majuscules.
- Pas de barre au-dessus des touches (ni suggestions ni ponctuation à proposer) ; la couche `?123`, plus courte, est alignée en bas (`ABC` à la place de `?123`). Pas de menu d'appui long sur `?123` (tous les symboles sont sur la disposition ou sa couche).
- `⌫` envoie la touche Retour arrière (`KEYCODE_DEL`) sans lire le champ.
- `?123` donne accès aux symboles restants (`[ ] { } < > ^ ~ | \ / + = ' " ; : €  £`, etc.).

### 7.2 Comportements

| Fonction | État |
|---|---|
| Adaptation visuelle | Désactivée |
| Décodage par modèle de langue | Désactivé (`λ = 0`) |
| Suggestions, validation par espace | Désactivées |
| Majuscule automatique | Désactivée |
| Apprentissage (lexique et modèle spatial) | Désactivé |
| Aperçu agrandi de la touche | Désactivé par défaut (réglage) |
| Historique de presse-papiers | Non alimenté |
| Retour haptique | Conservé |

Aucune donnée tapée dans ce profil n'est conservée en mémoire au-delà de la frappe, ni journalisée. Le clavier ne lit jamais le texte du champ (ni avant ni après le curseur) : chaque touche est transmise telle quelle (`commitText`, `KEYCODE_DEL`, action de l'éditeur). Vérifié par test instrumenté : aucune écriture dans le stockage de l'application après une saisie (§15.2).

---

## 8. Profils numériques

Règle commune : **seuls les caractères acceptés par le champ sont proposés.** Aucune bascule vers les lettres. Décodage purement spatial, pas d'apprentissage. Touches de 44 dp de haut.

### 8.1 Numérique (`TYPE_CLASS_NUMBER`)

```
1 2 3  −
4 5 6  ,
7 8 9  ⌫
  0    ↵
```

- `−` n'apparaît qu'avec `TYPE_NUMBER_FLAG_SIGNED`. La touche insère le trait d'union ASCII `-` (U+002D) : les champs numériques d'Android refusent le signe moins typographique U+2212 (constaté sur Android 16).
- Le séparateur décimal n'apparaît qu'avec `TYPE_NUMBER_FLAG_DECIMAL`. Il affiche le séparateur de la locale (`,` en français). **Stratégie d'insertion :** on insère `,` ; si `getTextBeforeCursor` montre que le champ l'a rejeté, on insère `.` et on mémorise ce choix pour ce champ (paquet + id du champ) ; la touche affiche alors `.`. Constat sur Android 16 en `fr-FR` : un `EditText` `numberDecimal` refuse `,` (filtre `DigitsKeyListener` sans locale) ; le repli sur `.` est donc le cas courant des champs natifs. À valider sur un panel d'applications.
- Les emplacements des touches absentes restent vides : la position des chiffres ne change jamais.
- Géométrie : 4 colonnes de 2,5 u, 4 rangées de 44 dp. Rangée 4 : emplacement vide, `0`, emplacement vide, `↵`. `−` est en colonne 4 rangée 1, le séparateur en colonne 4 rangée 2, `⌫` en colonne 4 rangée 3.
- **Insertion du séparateur** (`DecimalSeparatorPolicy`) : on tente `,` ; le refus se lit au texte avant le curseur (inchangé, ou ne finissant pas par le caractère). On ne conclut au refus que si le nombre en cours n'a pas déjà de séparateur (sinon c'est peut-être le second séparateur qui est refusé) ; sans accès au texte, l'insertion est supposée réussie. Si les deux sont refusés, rien n'est inséré. La mémoire (paquet + id du champ) est volatile et bornée à 256 champs ; un champ mémorisé sur `.` qui accepte de nouveau `,` est oublié.

### 8.2 Téléphone (`TYPE_CLASS_PHONE`)

Pavé 3 × 4 standard (`1`–`9`, `*`, `0`, `#`), plus deux colonnes (5 colonnes de 2 u au total) : `+` (aussi via appui long sur `0`), `,` (pause), `;` (attente) en colonne 4, rangées 1 à 3 ; `⌫` en colonne 5 rangée 1 ; `↵` en colonne 5 rangée 4 ; emplacements vides ailleurs.

### 8.3 Date / heure (`TYPE_CLASS_DATETIME`)

Pavé 3 × 4 (mêmes positions que le §8.1) avec, selon la variation : `/` (colonne 4 rangée 1) et `-` (colonne 4 rangée 2) pour la date, `:` (colonne 3 rangée 4) pour l'heure, ou les trois (date et heure, variation normale) ; `⌫` colonne 4 rangée 3, `↵` colonne 4 rangée 4. Les séparateurs hors variation laissent un emplacement vide.

### 8.4 Code PIN (`TYPE_NUMBER_VARIATION_PASSWORD`)

Pavé du §8.1 sans `−` ni séparateur, avec toutes les règles du profil mot de passe (§7.2). Aperçu de touche désactivé sur tous les pavés (les touches font 90 dp de large).

Tous les pavés : ni barre au-dessus des touches, ni menu d'appui long, ni couche `?123` ; les emplacements vides ne sont pas dessinés et ne réagissent pas. Aucune lecture du champ, sauf la vérification du séparateur décimal (§8.1).

---

## 9. Autres profils

### 9.1 E-mail et URL

- Disposition compacte du §5.1, adaptation visuelle active sur le lexique des domaines et des contacts (e-mail) ou des domaines courants (URL). En attendant ce lexique (M4), la disposition reste au repos dans ces champs.
- Barre permanente : `@` `.` `.com` `.fr` `-` `_` (e-mail) ou `/` `.` `.com` `.fr` `-` (URL).
- Pas de validation par espace, pas d'espace automatique, pas de majuscule automatique, pas de typographie française.

### 9.2 Incognito

Défini par `IME_FLAG_NO_PERSONALIZED_LEARNING` ou forcé par l'utilisateur. Le comportement est celui du profil sous-jacent, sans aucune écriture : ni dictionnaire personnel, ni modèle spatial, ni compteurs de refus.

---

## 10. Moteur linguistique

### 10.1 Lexique

- Structure : trie compact (arbre radix) sur les formes normalisées ; choix, format et mesures dans `docs/DECISIONS.md` (2026-11-19).
- Un lexique peut être réparti en plusieurs fichiers d'une même langue (sources sous licences différentes, dictionnaire personnel, contacts), fusionnés à la lecture sans copie : les fréquences d'une même forme s'additionnent, comme les masses des préfixes (`LexiconSet`, `docs/DECISIONS.md`, 2026-11-19). Le français est livré en deux fichiers, un par licence : `fr-lexique.nglx` (Lexique 4.10, orthographes sans casse et fréquences) et `fr-dicollecte.nglx` (formes de Dicollecte, fréquence plancher). Un membre « sans casse » donne la fréquence d'une orthographe : elle va à la forme minuscule des autres membres si elle existe, sinon à leurs variantes de casse (`docs/DATA.md`).
- Chaque nœud stocke la somme des fréquences de son sous-arbre et la fréquence maximale d'une forme du sous-arbre (complétions best-first) ; chaque nœud terminal stocke ses formes d'affichage avec leur fréquence.
- Ainsi, `P(c | p)` et `P(fin | p)` se calculent en O(1) par lettre après la descente sur `p`.
- Format binaire mappé en mémoire (`mmap`), construit hors ligne par `tools/`.
- **Anglais : deux variantes du même lexique** (issue #81). `en.nglx` (américain) et `en-GB.nglx` (britannique, étiquette BCP 47 `en-GB`) viennent des mêmes listes SCOWL (`english-*`, plus `american-*` ou `british-*`, `docs/DATA.md`). `en` reste une seule langue : score de langue, dictionnaire personnel, indicateur `EN`, modèles de mot suivant et neuronal sont communs ; seul le fichier de lexique change.
- Ordre de grandeur : 300 000 à 600 000 formes fléchies pour le français, environ 150 000 à 250 000 pour l'anglais ; cible ≤ 8 Mo sur disque par langue.

### 10.2 Sources de données

| Langue | Source | Usage | Licence |
|---|---|---|---|
| FR | Lexique 4.10 (successeur de Lexique 3) | Formes fléchies, fréquences | CC BY-SA 4.0 (voir `DATA.md`) |
| FR | Dictionnaires Hunspell Dicollecte | Couverture du vocabulaire | MPL-2.0 (voir `DATA.md`) |
| EN | SCOWL (Hunspell en_US) | Couverture du vocabulaire | Permissive (voir `DATA.md`) |
| FR | Fréquences de sous-titres (Lexique 4.10) ; EN : aucune source conversationnelle claire, repli sur Tatoeba | Fréquences | Voir `DATA.md` |
| FR, EN | Dictionnaires AOSP / HeliBoard | Comparaison, bigrammes | **À vérifier** |

Le code de NextGlyph est sous Apache-2.0. Règles pour les données :
- une donnée sous licence permissive (Apache, MIT, BSD, domaine public) peut être intégrée librement, avec attribution ;
- une donnée sous CC BY ou CC BY-SA peut être distribuée **à côté** du code, dans un fichier distinct qui garde sa propre licence, avec attribution dans `NOTICE` et dans l'écran « À propos » ;
- une donnée sous GPL ou LGPL n'est pas intégrée, car elle imposerait sa licence à l'ensemble.

La licence de chaque source doit être confirmée, ainsi que la compatibilité avec une distribution sur F-Droid, avant d'intégrer la donnée au dépôt.

### 10.3 Contexte

- V1 : `P(c | p)` conditionné uniquement par le préfixe.
- V1.x : **prédiction du mot suivant** (issue #51, implémentée). Modèle de bigrammes et de trigrammes de mots (`NgramModel`, fichiers `fr.ngrm` et `en.ngrm`, projetés en mémoire comme les lexiques), appris hors ligne par `:tools:buildLexicons` sur les phrases Tatoeba (partie entraînement) et élagué (comptes minimaux 2 / 2, 8 suivants par bigramme et 4 par trigramme, vocabulaire de 30 000 mots). Prédiction par repli « stupid backoff » : les suivants du trigramme (deux derniers mots) gardent leur probabilité, ceux du bigramme absents du trigramme comptent 0,4 fois la leur ; un dernier mot inconnu ne donne aucune proposition. Les trois meilleurs alimentent la barre (§5.4). Mesures : `docs/analysis/M51-ngrams.md`.
- Les bigrammes servent aussi à départager les coupures des erreurs d'espace (issue #52, §5.5 et §10.4) ; le modèle reste en lecture seule.
- **Confusions** (issue #55, implémentée). Les clés fusionnent `a` et `à`, et l'élagage des suivants oublie `ses` après la plupart des mots : le fichier (version 2 du format) garde donc, en plus, une **zone des confusions** : pour chaque ensemble de formes (`a`/`à`, `ces`/`ses`...), le nombre d'occurrences de chaque forme après chaque mot du vocabulaire (au moins 3 occurrences en tout), compté dans les groupes de mots consécutifs du corpus d'entraînement (une virgule ou un signe coupe le contexte, comme à la saisie). Lecture : `NgramModel.confusionCounts(mot précédent, formes)`. Environ 73 Kio de plus pour le français. Décision de la validation : §5.5, « Contexte de la correction ».
- V2 : le même modèle pour pondérer les initiales (hors périmètre).

### 10.4 Correction

- Candidats par distance d'édition pondérée par la géométrie du clavier (une substitution entre touches voisines coûte moins cher).
- **Score spatial** (issue #53). Quand la position de chaque frappe du mot en cours est connue (décalage par rapport au centre de la touche au repos, comme pour le modèle spatial du §5.3), le poids de la substitution de la lettre tapée `t` par `c` n'est plus 0,01 ou 0,0005 mais `clamp(0,6 × L(p | c) / L(p | t), 0,0005, 1)`, où `L` est la gaussienne du décodeur (centre de repos décalé par le modèle appris, `σ` = 0,35 touche multiplié par le facteur appris). Le facteur 0,6 redonne 0,01 pour une frappe au centre de `t` et une voisine horizontale ; une frappe près de la frontière rend la voisine presque aussi probable, une frappe à l'opposé la rend improbable. Le score combiné d'un candidat est donc `poids spatial × fréquence`. Les positions ne sont gardées qu'en mémoire, pour le mot en cours, et ne servent qu'à la prédiction (§12). Sans positions (ou si elles ne s'alignent pas sur le mot), les poids fixes s'appliquent. Mesure : `docs/analysis/M2-engine.md`, §9.1.
- Limite V1 : distance 1 sur le préfixe, distance 2 sur le mot complet à la validation. M2 n'implémente que la distance 1 (la distance 2 est portée par le décodeur de la correction automatique sûre ci-dessous, issue #104), y compris à la validation (méthode et poids de l'analyse M0 : substitution par une touche voisine 0,01, autre substitution 0,0005, omission, lettre en trop, inversion 0,002, apostrophe ou trait d'union omis 0,5) ; l'objectif de moins de 3 % de fausses validations est atteint sans la distance 2 (`docs/analysis/M2-engine.md`).
- **Correction automatique sûre** (issue #104, mesures NC1 `docs/analysis/NC1-canal-bruite.md` et NC2 `docs/analysis/NC2-fautes-structure-modele-extreme.md`). À la validation par espace (§5.5), quand le texte tapé `t` n'est pas un mot, que la validation est active et que la position de chaque frappe du mot est connue, un **décodeur à canal bruité** (`predict.noisy.EditDecoder`) décide des fautes à la place de la dominance du moteur : recherche en faisceau (60 préfixes) dans le trie de chaque langue active des mots à au plus **2 fautes** de `t` (substitution, lettre sautée, frappe en trop, deux lettres inversées ; coûts `ln 0,008`, `ln 0,008` et `ln 0,004` en plus de la vraisemblance des frappes), classés par `ln P(mot) + Σ ln P(frappe | lettre)`. `P(frappe | lettre)` est la gaussienne du modèle spatial (§5.3) avec `σ` = 0,30 largeur de touche. L'a priori `P(mot)` mélange les langues par leur poids (§10.6) et, si le mot précédent est connu, le bigramme : `0,7 · P(mot | précédent) + 0,3 · P(mot)` (§10.3, lecture seule). L'hypothèse « le texte tapé est voulu tel quel » (mot hors lexique) concourt avec les mots au score `ln 0,03 − (n + 1) · nats + Σ ln P(frappe | lettre tapée)`, `nats` étant l'information moyenne par lettre des 2 000 mots les plus fréquents (1,5 environ). Le meilleur mot est inséré si sa **probabilité a posteriori** atteint le seuil de la prudence : 0,97 (Prudente), 0,95 (Normale), 0,90 (Audacieuse) ; sinon le texte est laissé tel quel et le mot reste proposé dans la barre. Le décodeur décide seul des fautes : une correction du moteur qu'il ne confirme pas n'est plus faite sans demander. **Juge neuronal** (issue #105, mesures `docs/analysis/LM4-juge-neuronal.md`) : avec la prédiction neuronale activée et le modèle de la langue de la phrase chargé, l'a priori des 20 meilleurs mots du décodeur qui sont connus de cette langue devient `0,5 · P(mot) + 0,5 · P(mot | phrase)` ; les autres mots gardent leur score. Le texte tapé est soumis aussi, et ne peut que renforcer « voulu tel quel » (a priori `p` porté à `0,5 · p + 0,5 · max(p, P(tapé | phrase))`), pour les mots que la phrase attend mais que le lexique ignore (graphies britanniques). Le seuil de la prudence ne change pas. Le juge est calculé hors du fil de saisie : tant que son avis n'est pas arrivé, le décodeur décide seul. Il ne juge pas les complétions, les signes omis (`cest` → `c'est`), les erreurs d'espace, les mots connus, les sigles et mots techniques, ni les mots en dehors de 2 à 24 lettres, et il est sans effet sans position de frappe (la décision est alors celle du moteur). Un refus appris (§5.5) ou un mot bloqué l'emporte. Le travail est borné (20 000 états par appel) : au-delà, le moteur décide seul, comme lorsqu'aucun mot n'est à au plus 2 fautes du texte tapé. Mesuré sur 1 000 phrases FR/EN et σ réel 0,25/0,35 : 0,3 à 0,5 % de corrections fausses (2,3 à 6,2 % avant), mots hors lexique tapés justes changés à tort 0,2 à 2,2 % (5 à 21 % avant ; le reste vient des coupures d'espace, hors décodeur). En **mode extrême**, la vraisemblance part des cases de la disposition affichée et le décodeur ne corrige que vers le mot que le moteur propose aussi en tête (§5.15).
  - *Élision sans apostrophe* : quand le mot retenu est le texte tapé privé d'une élision française (`simportant` → `important`), ni le décodeur ni le moteur ne l'insèrent.
  - *Mot rouvert* : un mot rouvert par ⌫ après sa validation est jugé avec les mêmes positions de frappe (gardées en mémoire pour le dernier mot terminé seulement).
  - *Préparation et oubli* : `nats` est mesuré à la construction des prédicteurs, hors du fil de frappe. Au changement de champ, le correcteur oublie son dernier avis, le mot précédent et les distributions lues, et la session les frappes du dernier mot (§12).
  - Un modèle de mot suivant corrompu à l'endroit lu est ignoré : les unigrammes suffisent.
- **Erreurs d'espace** (issue #52). Les coupures du §5.5 entrent dans le classement comme des candidats de clé « gauche droite » : score `poids × P(gauche) × P(droite | gauche)`, avec `P(w)` = fréquence rapportée à la masse du lexique (comme les autres candidats), `P(droite | gauche)` = probabilité du bigramme du modèle de mot suivant (§10.3, `NgramModel.bigramProbability`) s'il a été conservé, sinon `0,5 × P(droite)` (`P(droite)` sans modèle). Poids : 1 pour une espace tapée sur `n`, `b`, `v`, `c` (frappe dans le bas de la touche), 0,5 pour deux mots collés, 1 pour une espace en trop (score = `P(mot joint)`). Planchers : chaque mot d'au moins 10⁻⁶ (2·10⁻³ pour une lettre seule), score de la coupure d'au moins 10⁻⁹, mot joint d'au moins 10⁻⁷. Les probabilités sont lues langue par langue (les deux mots d'une coupure sont de la même langue) puis mélangées par le poids de langue, et le score s'ajoute au dénominateur de `P(w)`. Mesure : `docs/analysis/M52-spaces.md`.
- Pour l'adaptation visuelle (§5.2), la correction n'est tentée que si le préfixe est inconnu. À la validation par espace (§5.5), elle est tentée aussi quand le texte tapé est un préfixe connu qui n'est pas un mot : sans cela, l'objectif de moins de 3 % de validations annulées (§15.2) n'est pas atteint avec 5 % de fautes de frappe (analyse M0).

### 10.5 Dictionnaire personnel

- Un mot inconnu validé tel quel est mis en attente ; il entre dans le dictionnaire personnel après `learn.minOccurrences` (défaut : 2) validations sans annulation.
- **Faute probable** (issue #104) : un texte laissé tel quel alors que la correction sûre y voit une faute (correction du moteur retenue, ou meilleur mot de probabilité a posteriori d'au moins 0,5) n'entre dans le dictionnaire qu'après `learn.heldOccurrences` (défaut : 5) validations.
- **Mot libre** (mode extrême, §5.15) : un mot tapé avec `✦` et validé sans annulation est adopté tout de suite, sans attendre `learn.minOccurrences`, s'il n'est pas déjà connu ; ⌫ juste après la validation l'écarte.
- Un appui long sur une suggestion permet de la supprimer du dictionnaire personnel (si elle y est ; un message le confirme).
- **Adoption par refus** (issue #54) : une correction annulée `autocommit.rejectLimit` fois (§5.5) fait entrer le texte tapé directement dans le dictionnaire personnel (`PersonalDictionary.adopt` : promotion immédiate, sans attendre `learn.minOccurrences` ; compté seulement si le mot y est déjà ; retiré de la liste d'attente). Les mêmes règles de mots et de champs s'appliquent (rien en incognito, mot de passe ou `NO_SUGGESTIONS` ; initiale de début de phrase ramenée en minuscule).
- **Retrait d'un refus appris** : les réglages (section « Données apprises », ligne « Corrections refusées ») listent les corrections refusées assez souvent pour ne plus s'appliquer (`PersistentRejectionStore.learned(limit)`, la plus récente d'abord : « tapé » au lieu de « inséré ») et permettent d'en retirer (`LearnedData.forgetRefusal`) : la paire est oubliée **et** le mot tapé est retiré du dictionnaire personnel (toutes langues), de sorte que la correction s'applique de nouveau.
- **Dans la session** (`SessionLearning`) : un mot est observé quand il est validé par espace, par ponctuation ou par un choix dans la barre (le texte tapé gardé alors qu'un candidat dominait compte comme inconnu). Un ⌫ juste après une validation (annulation du §5.5, ou correction du mot) oublie le mot en attente et écarte ses frappes. Les frappes d'un mot validé ne sont intégrées au modèle spatial qu'au début du mot suivant, à la sortie du champ ou à `↵` ; une lettre effacée retire la sienne ; un déplacement du curseur écarte celles du mot en cours. Dans un champ sans validation par espace (e-mail, URL), les frappes sont intégrées à la fin de chaque mot.
- **Persistance dans l'IME** : fichier `learned.ngls` du stockage privé non sauvegardé (`noBackupFilesDir`), écrit en arrière-plan (fichier temporaire synchronisé puis renommé), environ 3 s après un changement et à la sortie du champ ; jamais sur le fil de la frappe. Lu en arrière-plan au démarrage ; un fichier temporaire abandonné est supprimé.
- Stockage : fichier local dans le stockage privé (`LearnedDataFile` : dictionnaire personnel, mémoire des refus, modèle spatial ; binaire versionné, une somme de contrôle par section, lecture tolérante : un fichier corrompu ou d'une version inconnue donne un état vide et un signalement, jamais un plantage). Export/import manuels depuis les réglages en TSV lisible (`PersonalDictionaryTsv` : `langue<TAB>mot<TAB>utilisations`).
- Plafonds : 2 000 mots promus (le moins récemment utilisé est évincé) et 500 mots en attente (le moins récemment vu est oublié) ; 2 à 32 caractères, lettres, apostrophes et traits d'union ; majuscule initiale due au début de phrase ramenée en minuscules. L'annulation d'une validation oublie le mot en attente ; une suppression n'empêche pas de l'apprendre de nouveau. Rien n'est appris en incognito, mot de passe, e-mail, URL, champ numérique ni avec `NO_SUGGESTIONS`.
- Intégration : les mots promus forment un lexique supplémentaire de la langue du mot dans le `LexiconSet` (fréquence : 1e-5 de la masse du lexique × `min(4, 1 + ln utilisations)`) ; il est reconstruit quand l'ensemble des mots change. Sans mot appris, la prédiction est exactement celle du lexique principal.
- Chaque mot appris est rattaché à la langue estimée au moment de l'apprentissage (§10.6).

### 10.6 Bilinguisme français-anglais

Beaucoup d'utilisateurs alternent les deux langues, parfois dans une même phrase. NextGlyph ne demande donc pas de « changer de langue » : les deux lexiques sont actifs en même temps.

- **Score de langue.** Une estimation `π_FR` / `π_EN` est tenue à jour à partir des derniers mots validés (fenêtre glissante, défaut : 4 mots), en partant de la langue préférée de l'utilisateur.
- **Mélange.** `P(c | p) = π_FR · P_FR(c | p) + π_EN · P_EN(c | p)`, les poids étant renormalisés sur les langues où `p` est un préfixe connu. Le même mélange s'applique à `P(fin | p)`. Pour les candidats de la validation, `P(w) = Σ_L π_L · score_L(w) / Σ_L π_L · total_L`, les scores étant rapportés à la masse de chaque lexique. Le score évolue progressivement : pas de bascule brutale de l'adaptation visuelle.
- **Indice d'un mot validé.** Chaque mot apporte au score un poids par langue proportionnel à sa fréquence relative dans chaque lexique : `(f_FR, f_EN) / (f_FR + f_EN)`, où `f_L` est la fréquence du mot divisée par la masse totale du lexique `L` ; un mot inconnu des deux lexiques n'apporte rien. Les **mots communs aux deux langues** (`table`, `question`, `important`, mais aussi `a`, `on`, `son`) comptent donc pour les deux, selon leur fréquence dans chacune. Mesure M0 : 92,6 % de mots avec la bonne langue dominante et 2,5 mots pour suivre un changement de langue, contre 86,9 % et 4,4 mots avec une fenêtre de 8 mots et un simple test d'appartenance (`docs/analysis/M0-corpus.md`).
- **Restitution des accents** : chaque lexique qui contient la clé vote pour son orthographe dominante avec la masse `π_L · f_L / masse_L`, et l'orthographe retenue doit porter au moins 95 % du total (issue #53). Une forme sans accent qui est un mot anglais valide (`resume`) n'est donc pas accentuée tant que l'anglais pèse plus de 5 % de cette masse ; dans une phrase nettement française, le mot français l'emporte (`role` → `rôle`). La variante accentuée reste toujours proposée dans la barre. Un mot que le lexique anglais écrit lui aussi avec l'accent (`café`) est restitué.
- **Règles propres à chaque langue** (typographie française, majuscule de `I`, élisions, contractions) : appliquées selon la langue de la phrase en cours, c'est-à-dire la langue dominante du score restreint aux mots validés depuis la dernière ponctuation finale, avec pour a priori le score au début de la phrase (sans mot validé dans la phrase : la langue dominante). Une langue verrouillée est aussi la langue de la phrase.
- **Indicateur.** La touche espace affiche discrètement la langue dominante (`FR`, `EN`). Un appui long sur l'espace ouvre le menu des langues : verrouiller le français, verrouiller l'anglais, ou mode automatique (par défaut).
- **Réglages.** Langues actives : français, anglais, ou les deux (défaut : les deux) ; langue préférée de départ ; variante anglaise US ou UK (affichée quand l'anglais est actif, appliquée à chaud). Sans choix enregistré, elle suit la première locale anglaise du système : américain pour `en` sans région, `en-US` et ses territoires, `en-CA` et `en-PH` ; britannique pour toute autre région (`en-GB`, `en-IE`, `en-AU`, `en-001`, `en-150`, `en-BE`…). Sans locale anglaise : américain. Un changement de la langue du téléphone est pris en compte au changement de configuration ou à l'ouverture d'un champ.
- **Variante britannique** (issue #81, mesures `docs/analysis/GB1-anglais-britannique.md`). Les modèles de mot suivant (`en.ngrm`) et neuronal (`en.nglm`) restent uniques. `en.ngrm` est appris avec le seul vocabulaire de `en.tsv` (américain) : les graphies propres au britannique y sont des mots inconnus, d'où la traduction par la table. La table `en-GB.variants.tsv` sert aux deux modèles. Le modèle de mot suivant lit `favourite` comme `favorite` et propose `favourite` ; `programme`, `learnt` ou `metres` sont lus comme `program`, `learned`, `meters` (contexte seulement) ; une forme américaine sans équivalent connu n'est pas proposée ; le juge et le second avis neuronaux notent la graphie américaine du candidat britannique sans changer le texte inséré. Un mot à majuscule qui est un nom connu (`Matt`, `Tyre`) n'est traduit dans aucun sens ; en début de phrase, un mot qui n'est pas un nom reste traduit.
- **Graphies admises** (`en-GB.accepted.tsv`) : `realize`, `judgment`, `advisor`, `gray` et toute graphie américaine appariée (`honor`, `armor`, `airplane`, `centered`) tapés justes ne sont pas corrigés ; elles ne sont pas proposées, et la forme britannique (`realise`, `armour`) est offerte dans la barre sans être insérée seule. Elle reste celle et de la correction d'une faute, y compris d'une faute dans un mot écrit avec `z`. Les noms propres (`Manila`, `Greenville`) restent dans le lexique britannique. Seule la langue de la phrase admet une graphie et propose la forme britannique : avec le français actif, `defense` est corrigé en `défense` et `signaler` n'offre pas `signaller` dans une phrase française. Pour ce choix des accents, une graphie admise pèse sa fréquence dans la liste américaine, si bien que l'anglais britannique n'insère rien d'autre que l'américain sur ces mots.
- **Rechargement de la variante** (issue #143). Les dictionnaires, le modèle de mot suivant et le modèle neuronal ne sont rechargés à chaud que si l'anglais sert aux prédicteurs : langue active chargée, ou repli de `rebuildPredictors` sur les langues embarquées (`fr`, `en`) quand aucune langue active n'a de lexique chargé. Si l'anglais n'est ni actif ni utilisé en repli, changer de variante (réglage ou langue du téléphone) ne recharge rien et ne reconstruit pas les prédicteurs ; la variante est revérifiée quand l'anglais est activé ou passe en repli, avant de reconstruire les prédicteurs, pour que l'anglais chargé soit toujours celui de la variante voulue. Avant le premier chargement des lexiques, l'anglais est supposé pouvoir servir le repli s'il est actif ou si aucune langue active n'est embarquée.

### 10.8 Langues supplémentaires (espagnol, néerlandais)

Le français et l'anglais sont dans l'APK. L'**espagnol** et le **néerlandais** sont livrés en **paquets de langue** : un paquet `.ngpk` signé par langue (`nextglyph-es.ngpk`, `nextglyph-nl.ngpk`), qui contient le lexique de la langue (`es.nglx`), son modèle de mot suivant (`es.ngrm`) et `NOTICE.txt`. Il s'installe comme le paquet de base (§10.7 : téléchargement dans la variante `play`, import d'un fichier dans les deux), dans son propre dossier, avec la même vérification (signature par les clés de `PackKeys.TRUSTED`, empreintes, chargement à l'essai) ; un paquet n'est accepté que par la langue pour laquelle il est fait.

- **Langues actives.** Jusqu'à **trois** langues actives en même temps (`LexiconLanguage.MAX_ACTIVE`), parmi le français, l'anglais et les langues dont le paquet est installé. Le score de langue (§10.6) et le mélange s'appliquent tels quels à N langues. Une langue de paquet n'est jamais choisie toute seule d'après la langue du système : seul le réglage l'active.
- **Sources.** Espagnol : RLA-ES (listes de lemmes et règles d'affixes Hunspell, développées par `tools/` ; licence MPL retenue parmi GPL/LGPL/MPL) et fréquences calculées sur Tatoeba `spa`. Néerlandais : liste OpenTaal (BSD 3-Clause) et fréquences calculées sur Tatoeba `nld`. Aucune de ces deux langues n'a de fréquences de sous-titres ni de niveaux de fréquence : la fréquence d'une forme est son nombre d'occurrences dans Tatoeba plus 1 (`docs/DATA.md`).
- **Saisie.** L'appui long donne `ñ`, `á í ó ú` quand l'espagnol est actif ; `¿` et `¡` sont sur les symboles `?` et `!`. Les règles propres au français (typographie, élisions) ne s'appliquent pas à ces langues.
- **Limites connues.** Pas de contexte de correction (`a`/`à`...) ni de variante régionale à choisir : le lexique espagnol regroupe toutes les variantes de RLA-ES. Les fréquences de Tatoeba favorisent les phrases d'apprentissage et les prénoms (`Tom`).

### 10.7 Mise à jour des dictionnaires

Issue #62. Les dictionnaires embarqués dans l'APK (§10.1, §10.2) restent la base hors ligne et le point de retour. Un **paquet de dictionnaires signé** peut les remplacer sans réinstaller l'application ; rien d'autre (code, réglage, disposition) ne passe par un paquet.

- **Paquet `.ngpk`** : archive ZIP à plat contenant `manifest.txt` (format, version `yyyyMMddHHmm` UTC strictement croissante, formats binaires du lexique et du modèle de mot suivant, taille et SHA-256 de chaque fichier), `manifest.sig`, les cinq fichiers de données (`fr-lexique.nglx`, `fr-dicollecte.nglx`, `en.nglx`, `fr.ngrm`, `en.ngrm`) et `NOTICE.txt` (attributions CC BY, CC BY-SA, MPL-2.0, SCOWL). Noms de fichiers en liste fermée ; tout nom, doublon ou clé inconnus sont refusés.
- **Signature** : ECDSA P-256 / SHA-256 (DER) du manifeste, vérifiée avec une des clés publiques de confiance embarquées dans le moteur (deux emplacements, pour la rotation). Ed25519 n'existe qu'à partir d'Android 13 ; P-256 est disponible dès Android 8 (`minSdk` 26) sans dépendance.
- **Installation** (`nextglyph.engine.pack.PackStore`) : lecture en flux dans un dossier de préparation, avec plafonds sur les octets décompressés (64 Mio par entrée, 160 Mio au total, 16 entrées) ; signature, formats, tailles et empreintes vérifiés ; chaque fichier est chargé à l'essai ; refus d'un paquet qui n'est pas plus récent que celui installé ; bascule atomique (`packs/current`). Tout échec laisse l'état précédent intact. Les refus ont un motif (`SIGNATURE`, `INCOMPATIBLE`, `CORRUPT`, `OUTDATED`, `TOO_LARGE`, `IO`) traduit dans les réglages.
- **Variante britannique** (issue #81) : le format du paquet et sa liste fermée de fichiers ne changent pas. `en-GB.nglx` et `en-GB.variants.tsv` sont embarqués dans l'APK ; en variante UK, le lexique anglais vient toujours de l'APK, même quand un paquet est installé. **Limite** : une mise à jour des dictionnaires ne met pas à jour le lexique britannique ; les modèles `en.ngrm` du paquet, eux, sont utilisés et traduits par la table de l'APK.
- **Chargement** (`AssetLexicons`) : par langue, les fichiers du paquet installé (stockage privé non sauvegardé, projection `FileChannel.map`) sinon ceux de l'APK. Si un fichier du paquet échoue, la langue entière repart de l'APK et le service journalise l'échec : le clavier n'est jamais sans dictionnaire. Après une installation ou un retour à l'origine, les réglages incrémentent la préférence `dictionaries_generation` ; le service l'écoute et recharge lexiques et modèles.
- **Obtention** : le paquet est publié par un workflow GitHub manuel dans la release fixe `dictionnaires` (URL stables, avec `manifest.txt` et `manifest.sig`). Dans les deux variantes (§18.1), « Télécharger dans le navigateur » ouvre l'URL du paquet puis « Importer un fichier… » l'installe (`ACTION_OPEN_DOCUMENT`, aucune permission). Dans la variante `play` seulement, un réglage « Mises à jour en ligne » (désactivé par défaut) donne accès à « Rechercher une mise à jour » : lecture du manifeste et de sa signature, comparaison de la version, annonce de la taille, téléchargement et installation sur confirmation. Réseau uniquement à la demande (aucune tâche de fond, aucune planification), HTTPS vers `github.com`, `User-Agent: Nextglyph`, ni cookie ni identifiant, réponses plafonnées.
- **Réglages** (§14) : ligne d'état (« Dictionnaires d'origine » ou « Mis à jour le <date> »), téléchargement, import, retour aux dictionnaires d'origine (avec confirmation), et pour `play` l'interrupteur et la recherche.

---

## 11. Architecture technique

### 11.1 Modules

```
engine/      Kotlin pur (JVM) : lexique, calcul des probabilités, correction,
             solveur de disposition, décodeur de tap, logique de validation.
             Aucune dépendance Android. Testé unitairement. Portable (KMP) plus tard.
ime/         Application Android : InputMethodService, KeyboardView (Canvas),
             sélection des profils, InputConnection, contacts, réglages (Compose).
tools/       Construction du lexique binaire à partir des sources, analyse de corpus,
             calibration des seuils.
prototype/   Prototype web pour tester le ressenti sur téléphone.
docs/        Cette spécification, décisions d'architecture.
```

### 11.2 Intégration Android

- **Lecture du contexte** : `getTextBeforeCursor()` pour le préfixe et le mot précédent ; `onUpdateSelection()` pour détecter un déplacement du curseur et réinitialiser l'état (mot en cours, espace automatique, annulation).
- **Mot en cours** : `setComposingText()` ; validation par `commitText()`.
- **Remplacements** (annulation, remplacement de l'espace automatique) : `deleteSurroundingText()` puis `commitText()`, regroupés entre `beginBatchEdit()` et `endBatchEdit()`.
- **Actions** : `performEditorAction()` selon `imeOptions`.
- **Rendu** : `View` custom dessinée sur `Canvas`, interpolation de la disposition par frame ; aucune allocation dans `onDraw`.
- **Session de saisie** (`nextglyph.engine.session.InputSession`, moteur pur) : toute la logique ci-dessus (composition, lots, validation, annulation, ponctuation, majuscules, langues, barre) ; l'IME ne fait que relayer les événements de la vue et d'`InputConnection`. Les mises à jour de sélection qui suivent les propres modifications de la session sont reconnues (positions attendues) ; toute autre est un déplacement externe : composition validée telle quelle, annulation et espace automatique oubliées.
- **Retour arrière** : dans le mot en composition, il raccourcit la composition ; ailleurs, il efface un caractère complet (émoji compris) puis remet en composition le mot qui précède le curseur s'il en est la fin.

### 11.3 Budgets de performance

| Mesure | Cible (appareil milieu de gamme) |
|---|---|
| Calcul de `P(c \| p)` pour 26 lettres | < 1 ms |
| Mise à jour de la disposition après `ACTION_UP` | visible à la frame suivante |
| Décodage d'un tap | < 2 ms (mode extrême, §5.15 : sans allocation, 27 lettres au plus) |
| Suggestions et décision de validation après une frappe (`Predictor.predict`) | < 2 ms au p95 ; sur PC (`:tools:analyzeCost`, [NC4](analysis/NC4-cout-et-mode-extreme.md)) 0,9 à 2,2 ms selon les passes et la charge, 1,1 à 2,4 ms après une faute ; non mesuré sur téléphone |
| Lecture d'un glissement (§5.16) | 50 ms après le lever du doigt ; non mesurée sur téléphone |
| Ouverture du clavier (lexique en cache) | < 150 ms |
| Mémoire résidente (deux lexiques mappés) | < 50 Mo |
| Taille de l'APK, lexiques français et anglais inclus | < 20 Mo |

---

## 12. Confidentialité et sécurité

- Pas de permission `INTERNET` dans la variante F-Droid ; la variante Google Play la déclare pour la seule mise à jour des dictionnaires (§10.7), sur opt-in et à la demande, sans donnée personnelle ni identifiant dans la requête. Pas de SDK tiers, pas de télémétrie.
- Permissions : `READ_CONTACTS` (optionnelle) seulement. `VIBRATE` n'est pas nécessaire : le retour haptique passe par `View.performHapticFeedback`, qui n'en demande pas. `ManifestTest` interdit toute permission réseau dans `fdroid*`, toute permission réseau autre qu'`INTERNET` dans `play*`, et toute autre permission dangereuse.
- Avec la prédiction neuronale (§5.5), la phrase en cours (au plus 1000 caractères) est lue aussi, confiée au seul modèle local, et oubliée au changement de champ.
- Prédiction du mot suivant (issue #51) : le contexte (les deux derniers mots avant le curseur) n'est lu qu'au moment de la prédiction, par la lecture du contexte du §11 ; il n'est ni stocké, ni journalisé, ni appris : le modèle est un fichier en lecture seule construit hors ligne, qui n'évolue pas avec ce que l'on tape. Aucune séquence de mots n'est conservée.
- Erreurs d'espace (issue #52) : le mot précédent et les positions des frappes ne sont lus ou gardés en mémoire que le temps de la prédiction ; seule la paire (texte tapé, texte inséré) d'une correction annulée est comptée, avec les autres refus (§5.5, plafonnée et effaçable), et rien n'est appris d'une espace en trop supprimée.
- Correction sûre en mode extrême (issue #104, §5.15) : les positions des frappes du mot en cours et du dernier mot terminé, avec la disposition affichée, ne vivent qu'en mémoire vive, ne servent qu'à la décision de validation et sont oubliées au changement de champ ; rien de nouveau n'est enregistré ni journalisé.
- Glissement (§5.16) : le tracé du doigt n'est gardé qu'en mémoire vive, sans horodatage, jusqu'à la lecture du mot ; rien n'en est appris, enregistré ni journalisé (seule une durée de lecture peut l'être, en débogage).
- Aucune journalisation du texte saisi, y compris en debug pour les profils mot de passe et code PIN.
- Compteurs de ponctuation (§5.15) : un total par signe du menu de la touche dynamique, sans ordre de frappe, horodatage ni texte ; rien en incognito, mot de passe, code PIN ni pavés.
- Modèles spatiaux du mode extrême (issue #106, §5.15) : un modèle par disposition, seulement des agrégats par lettre (nombre de frappes, moyennes et variances), sans ordre, horodatage ni texte ; les positions du mot en cours ne vivent qu'en mémoire vive, sont bornées et jamais enregistrées.
- Entraînement (issue #107, §5.17) : seuls des agrégats sont enregistrés (par disposition : nombre de séances, vitesse et part d'erreurs de la dernière et de la meilleure, disposition AZERTY ou QWERTY de la dernière, essais et ratés par lettre ; par langue : rang de la prochaine phrase), dans des préférences à part (`nextglyph_training`) exclues des sauvegardes. Ni texte, ni séquence, ni horodatage. Le texte tapé et les positions ne vivent qu'en mémoire, le temps de la phrase. « Effacer les données apprises » les supprime.
- Jeu « Bats ton record » (issue #108, §5.18), **exception acceptée à la règle « ni temps ni détail par phrase »** : pour les seules phrases du projet, par disposition, par langue et par disposition des lettres (AZERTY ou QWERTY, sauf en grille alphabétique), le **temps par mot** de la meilleure course est enregistré, avec la liste des badges obtenus, dans les mêmes préférences à part. Rien d'autre : ni temps par lettre, ni date, ni texte tapé, ni historique des courses, ni ordre dans lequel les records ont été établis. Chaque record porte aussi le numéro de la phrase et une empreinte de son texte, publique puisque la phrase est livrée avec l'application. L'identifiant de la phrase et sa place dans le fichier disent quelles phrases ont été courues. Stockage borné et versionné, exclu des sauvegardes, effacé par « Effacer les données apprises ». La frappe de jeu n'alimente aucun modèle.
- Jeu « Mots qui tombent » (issue #109, §5.19) : seuls le meilleur score par disposition, langue, vitesse (et AZERTY ou QWERTY, sauf en grille alphabétique) et les badges sont enregistrés, dans les mêmes préférences à part, exclues des sauvegardes. Ni mot, ni temps, ni date, ni historique. Les mots viennent des seules phrases du projet ; la frappe de jeu n'alimente aucun modèle. Stockage borné et versionné, effacé par « Effacer les données apprises ».
- Jeu « Mots dictés » (issue #110, §5.20) : le mot et sa phrase, pris dans les seules phrases du projet, sont **transmis au moteur de synthèse vocale du système** choisi par l'utilisateur, une application distincte dont NextGlyph ne maîtrise pas le traitement ; seule une voix installée qui n'a pas besoin du réseau est choisie, d'après ce que le moteur déclare, et c'est revérifié avant chaque prononciation. L'écran le dit. Rien de ce qui est tapé ne lui est transmis. L'élément `<queries>` `TTS_SERVICE` du manifeste ne rend visibles que les moteurs vocaux ; aucune permission nouvelle. Seul le meilleur score par disposition, langue (et AZERTY ou QWERTY, sauf en grille alphabétique) est enregistré, dans les mêmes préférences à part, exclues des sauvegardes : ni mot, ni réponse, ni temps, ni date, ni historique. La frappe de jeu n'alimente aucun modèle. Stockage borné et versionné, effacé par « Effacer les données apprises ».
- Toutes les données apprises (mots promus et en attente, refus, modèle spatial, compteurs de ponctuation, modèles spatiaux du mode extrême) sont effaçables en un geste depuis les réglages (`LearnedData.clear()`).
- Le dictionnaire personnel et le modèle spatial sont exclus des sauvegardes automatiques Android (`android:allowBackup`/`dataExtractionRules`), sauf choix contraire de l'utilisateur.

---

## 13. Accessibilité

- **TalkBack** : l'adaptation visuelle est désactivée (disposition de repos) ; les lettres probables sont annoncées en priorité lors de l'exploration tactile ; la validation par espace annonce le mot inséré.
- **Réalisation** (`KeyboardAccessibility`, `AccessibilityNodeProvider` du cadre Android, sans dépendance) : chaque touche de la couche affichée et chaque case de la barre est un nœud virtuel aux limites de la disposition au repos ; libellé : la lettre (en capitale si la majuscule est active), le nom des touches de fonction (Effacer, Espace, Symboles, Lettres, Majuscule, action de `↵`), « Espace, insère <mot> » quand l'espace remplacera le mot, état de `⇧` (« activée », « verrouillée »). Exploration au toucher par les événements de survol ; activation par `ACTION_CLICK` (double appui ou « relâcher pour saisir »). La touche qui a le focus de TalkBack est entourée d'un contour (contraste ≥ 3:1). L'annonce des lettres probables en priorité n'est pas réalisée en V1 (l'ordre des nœuds est celui des rangées).
- **Contrastes** : une touche atténuée garde un contraste de libellé d'au moins 3:1 ; les touches au repos respectent 4,5:1, de même que les touches enfoncées, de fonction, `⇧` active, la suggestion surlignée et le texte tapé proposé dans la barre ; l'indicateur de langue et le contour du focus TalkBack gardent 3:1 (vérifié sur les deux thèmes par `KeyStyleTest`).
- **Barres système et bord à bord** (issue #141) : les activités suivent le mode jour/nuit du système, sans réglage applicatif clair/sombre. En thème clair, `windowLightStatusBar=true` demande des icônes sombres ; en thème sombre, `false` les garde claires. Avant l'API 35, la luminosité seule ne suffit pas : `DeviceDefault.Light` hérite d'une barre de navigation noire et la couleur d'état par défaut (`colorPrimaryDark`) ne garantit pas le contraste. Les thèmes posent donc `statusBarColor=@color/bar_background` ; `values-v27/` et `values-night-v27/` ajoutent `navigationBarColor=@color/bar_background` et `windowLightNavigationBar` (`true` en clair, `false` en sombre), tout en reprenant la barre d'état car ils remplacent les styles de base. `bar_background` vaut `#FFFFFF` en clair et `#17181B` en sombre, avec un contraste d'au moins 4,5:1 pour les icônes système (`ThemeResourcesTest`). Sur API 26, `navigationBarColor` et `windowLightNavigationBar` ne sont pas posés dans les ressources de base : la barre de navigation demeure noire avec des icônes claires, lisible. À partir de l'API 35, le bord à bord imposé rend les barres transparentes : ces couleurs de fond ne pilotent plus le rendu et seuls les attributs de luminosité comptent. Avec targetSdk 37, Réglages, Carte de frappe, Entraînement, « Bats ton record », « Mots qui tombent » et « Mots dictés » laissent la place à `systemBars()` et `displayCutout()` (et à `ime()` pendant une séance), en portrait comme en paysage. Les zones défilantes de Réglages et de la Carte de frappe rognent leur contenu à cette zone sûre (`clipToPadding`) au lieu de le laisser passer sous les barres.
- **Mode extrême** (§5.15) : désactivé quand TalkBack est actif ; une lettre inactive y reste décrite « inactive » et non activable pour les autres services d'accessibilité ; contraste de libellé d'une lettre inactive ≥ 3:1, d'une lettre active ≥ 4,5:1 (`KeyStyleTest`).
- **Animations** : supprimées si les animations système sont désactivées.
- **Entraînement** (§5.17) : vues du cadre Android aux couleurs du thème, cibles d'au moins 48 dp, titres de section déclarés comme tels, phrase et messages en zones annoncées par TalkBack, contenu défilant à texte agrandi, boutons de séance hors du défilement (en colonne en paysage) ; la rotation conserve la séance.
- **Jeux** (§5.18 à §5.20) : mêmes règles que l'entraînement ; « Mots dictés » demande d'entendre, le dit et propose un autre exercice, et ne parle pas de lui-même sous TalkBack ; « Mots qui tombent » n'a pas de chute quand les animations sont coupées ou sous TalkBack (un mot à la fois, sans limite de temps), ne porte aucune information par la seule couleur et ne clignote pas ; l'avancement et celui du record sont écrits (la barre seule ne porte aucune information et n'est pas lue), le bilan est annoncé par TalkBack, la barre du record ne glisse pas quand les animations système sont désactivées.
- **Tailles** : hauteur de rangée réglable de 34 à 46 dp ; zones de tap jamais inférieures à 32 × 32 dp après adaptation (sauf mode élastique explicitement choisi). À texte système agrandi (jusqu'à 200 %), un libellé de touche plus large que sa touche est réduit pour y tenir, y compris `?123`, `ABC`, les signes d'appui long en coin et le mot proposé sur l'espace (§5.1, issue #142) : aucun libellé de touche ne sort de sa touche ni de l'écran.
- **Marge basse** : la dernière rangée reste au-dessus des éléments système du bas. Le padding bas est le plus grand des encarts `navigationBars()`, `captionBar()`, `tappableElement()` et `displayCutout()` (en navigation par gestes, la barre des boutons « changer de clavier » / « masquer le clavier » est déclarée comme `captionBar()` dans la fenêtre du clavier, issue #20), plus la marge basse réglée (§14). Les barres comptent aussi lorsqu'elles sont momentanément masquées (encarts hors visibilité), et les encarts sont relus à chaque recréation de la vue (changement de thème jour/nuit, retour de veille, issue #42).

---

## 14. Réglages utilisateur

| Réglage | Valeurs | Défaut |
|---|---|---|
| Langue de l'interface | Système / Français / English | Système |
| Disposition | AZERTY / QWERTY | Selon la locale système |
| Langues actives | Français / Anglais / Les deux | Les deux |
| Langue préférée de départ | Français / Anglais | Selon la locale système |
| Variante anglaise (anglais actif, §10.6) | US / UK | Selon la locale système |
| Entraînement à la frappe | Ouvre l'écran facultatif du §5.17 ; aucun réglage modifié | — |
| Mode d'adaptation | Désactivé / Calme / Calme renforcé / Élastique / Extrême (expérimental, §5.15) | Calme renforcé |
| Disposition du mode extrême | Classique / Alphabétique (§5.15) ; sans effet hors du mode extrême | Classique |
| Hauteur des rangées | 34–46 dp | 38 dp |
| Marge basse | 0–48 dp, ajoutée aux encarts système (§13) | 0 dp |
| Espace large | `?123`, `↵`, `⌫` à 0,8 u, espace élargie, écrans ≥ 400 dp (§5.1) | Désactivé |
| Validation par espace | Oui / Non | Oui |
| Prédiction du mot suivant | Oui / Non (§5.4, §10.3) | Oui |
| Prédiction neuronale (bêta) | Oui / Non (§5.5 ; français, anglais, espagnol) | Non |
| Saisie par glissement (expérimental) | Oui / Non (§5.16) | Non |
| Prudence de la validation | Prudente / Normale / Audacieuse (modifie les seuils `minProb` et `minRatio` du §5.5) | Normale |
| Typographie française | Oui / Non | Oui |
| Double espace → point | Oui / Non | Oui |
| Noms des contacts | Oui / Non (+ effacer) | Non (jusqu'à l'octroi de la permission) |
| Aperçu agrandi des touches | Oui / Non / Sauf mots de passe | Sauf mots de passe |
| Retour haptique | Intensité | Moyen |
| Dictionnaires (§10.7) | Télécharger dans le navigateur / Importer un fichier / Revenir aux dictionnaires d'origine | Dictionnaires d'origine |
| Mises à jour en ligne (variante `play` seulement) | Oui / Non ; si oui, « Rechercher une mise à jour » | Non |
| Données apprises | Exporter / Importer / Effacer | — |
| Corrections refusées (dans « Données apprises ») | Liste des corrections refusées ; retirer celles que l'on choisit (§10.5) | Aucune |

**Réalisation** (`SettingsActivity`, vues du cadre Android ; `docs/DECISIONS.md`, 2026-11-19) : les réglages sont enregistrés dans des `SharedPreferences` exclues des sauvegardes et appliqués aussitôt par le service, sans redémarrage. Un réglage du tableau n'est pas proposé en V1 : **Aperçu agrandi des touches** (le clavier n'a pas d'aperçu). Retour haptique : Désactivé / Léger / Moyen / Fort (`performHapticFeedback` à l'appui d'une touche, sous réserve du réglage système « Retour tactile »). Export et import du dictionnaire personnel en TSV par le Storage Access Framework (`ACTION_CREATE_DOCUMENT`, `ACTION_OPEN_DOCUMENT`, aucune permission) ; effacement de toutes les données apprises après confirmation. Section « Dictionnaires » (issue #62, §10.7) : ligne d'état, téléchargement dans le navigateur (`ACTION_VIEW`), import d'un paquet (`ACTION_OPEN_DOCUMENT`, installation sur un fil d'arrière-plan), retour aux dictionnaires d'origine après confirmation ; dans la variante `play`, interrupteur « Mises à jour en ligne » et recherche à la demande. Les erreurs sont traduites par motif (`DictionaryMessages`).

**Langue de l'interface** (issue #47) : l'écran des réglages et les textes propres au clavier suivent la langue du système, ou le français ou l'anglais choisi pour l'application seule. Android 13 et plus : `LocaleManager.applicationLocales` (langue par application, aussi proposée dans les réglages du système, déclarée par `res/xml/locales_config.xml`) ; en dessous : préférence `ui_language` et contexte enrobé dans `attachBaseContext` de l'activité et du service (`AppLocale`), l'activité étant recréée au changement. Ce choix ne modifie ni la disposition par défaut, ni la langue préférée de départ, ni le séparateur décimal, qui restent déduits de la locale du système. Elle est lue en un seul endroit (`SystemLocales`) : `LocaleManager.systemLocales` depuis Android 13, `Resources.getSystem()` en dessous, car ce dernier peut porter la langue d'application depuis Android 13. Le clavier la relit à chaque changement de configuration et à l'ouverture d'un champ ; si la liste des langues du système a changé, il en déduit de nouveau le séparateur décimal, la disposition, la langue préférée de départ et la variante anglaise (§10.6), et ne fait rien sinon.

**Explications** (issue #48) : chaque réglage, ainsi que les sections « Dictionnaires », « Données apprises » et « Mesures de saisie », affiche une ligne de résumé sous son titre et un bouton (i) de 48 dp qui ouvre une boîte de dialogue : le nom du réglage, une explication de ce qu'il fait concrètement, de sa valeur par défaut et, le cas échéant, de ses conséquences sur la vie privée. Textes dans `strings_help.xml` (`pref_*_summary`, `pref_*_info`), en anglais et en français ; `StringResourcesTest` vérifie leur présence et la parité des traductions.

---

## 15. Mesure et critères d'acceptation V1

### 15.1 Analyse hors ligne (avant implémentation)

Sur un corpus représentatif pour chaque langue (français, anglais), puis sur un corpus mixte :
- nombre moyen de continuations possibles et entropie de `P(c | p)` selon la position dans le mot ;
- part des mots que la validation par espace complète ou corrige correctement, et taux de fausses validations, pour une grille de seuils (`minProb`, `minRatio`) ;
- sur le corpus mixte : vitesse de convergence du score de langue (§10.6) et taux de fausses validations dues à la mauvaise langue.

Ces résultats fixent les valeurs par défaut du §5.2 et du §5.5. Méthode, résultats et limites de l'analyse M0 : `docs/analysis/M0-corpus.md` (commande `./gradlew :tools:analyzeCorpus`).

### 15.2 Critères d'acceptation

| Critère | Seuil |
|---|---|
| Hauteur du profil texte, barre comprise, à 38 dp | ≤ 160 dp |
| Vitesse (mots/min) après 5 sessions d'apprentissage | ≥ clavier de référence du testeur |
| Taux d'erreurs non corrigées | ≤ clavier de référence du testeur |
| Validations par espace annulées par l'utilisateur | < 3 % des validations automatiques, dans chaque langue |
| Champs « chiffres uniquement » : caractère refusé par le champ | 0 sur le panel de test |
| Profil mot de passe : donnée persistée | aucune (vérifié par test instrumenté) |
| Budgets du §11.3 | tous respectés |

### 15.3 Panel de test des champs

Liste d'applications et de pages web couvrant : champs numériques décimaux, téléphone, date, code PIN, mot de passe natif et web, e-mail, URL, recherche, messagerie multiligne, champs sans suggestions.

**Panel intégré.** La variante debug de l'IME contient une activité « Champs de test » (`nextglyph.ime.debug.FieldTestsActivity`, absente de la release, vérifié par `ManifestTest`) : un `EditText` par profil, drapeau et action de `↵`, chacun suivi d'un écho du texte exact (points de code hors ASCII en clair) et de la dernière action d'éditeur reçue. Cas, résultats attendus et observés : `docs/FIELD-TESTS.md`.

### 15.4 Mesures locales

Issue #36. Le clavier tient des compteurs (`TypingStats`), **jamais de texte** : caractères tapés, frappes, ⌫, temps de frappe actif (somme des intervalles de 5 s au plus entre deux frappes), mots terminés (espace ou choix dans la barre), validations par espace qui ont inséré un autre mot, validations annulées, mots choisis dans la barre. Depuis l'issue #54, des compteurs plus fins : accents et majuscules restitués (cas 1 du §5.5) et leurs annulations ; corrections (cas 2) et leurs annulations, **par prudence** (prudente, normale, audacieuse). L'annulation est imputée à la catégorie de la dernière validation automatique, mémorisée en mémoire seulement (oubliée par toute autre frappe, jamais enregistrée). **Une annulation n'est pas une erreur de frappe** (règle de l'issue #46) : le ⌫ qui annule compte comme frappe mais pas dans les ⌫, donc pas dans la part des frappes qui sont des ⌫. Rien n'est compté en incognito ni dans les champs sans apprentissage (mot de passe, pavés, e-mail, URL, §9.2), ni dans le champ d'entraînement (§5.17).

Les réglages (section « Mesures de saisie ») affichent : vitesse en mots par minute (5 caractères par mot), part des frappes qui sont des ⌫, part des mots complétés ou corrigés par le clavier, part des validations automatiques annulées (objectif < 3 %, §15.2), avec, pour les corrections automatiques, leurs annulations et le taux par prudence, et pour les accents et majuscules restitués, leurs annulations, avec un bouton de remise à zéro. Les compteurs sont enregistrés localement (préférences à part, à la sortie de chaque champ) sous la forme `v2;` suivie de 16 entiers ; la forme `v1` (8 entiers) est encore lue, les compteurs ajoutés étant alors à zéro, et toute autre forme donne des compteurs nuls. Ils servent à calibrer l'étude utilisateur de M5 et à décider des suites de #30 et #32.

### 15.5 Carte de frappe

Issue #46. Le clavier tient, pour chacune des 30 places du modèle spatial (lettres `a`–`z`, puis espace, `↵`, `⌫`, `?123`), des **compteurs seulement** (`KeyHeatmap`) : frappes, erreurs, et une grille de densité de 8 × 6 cases couvrant les décalages dx, dy ∈ [-0,5 ; 0,5] (fraction de la largeur de la touche et de la hauteur de rangée, comme §5.3). Une frappe hors de cette plage ou non finie est ignorée.

**Vie privée.** Rien d'ordonné n'est jamais enregistré : ni séquence, ni horodatage, ni texte. La forme enregistrée (`h1;` puis 30 blocs `frappes,erreurs,c0,…,c47`) ne contient que les compteurs ; les mêmes frappes dans un ordre différent donnent la même chaîne. Rien n'est compté quand l'apprentissage des frappes est interdit (`LearningPolicy.allowsTaps` : incognito, mot de passe, code PIN, pavés numériques).

**Erreurs.** Une erreur est un ⌫ qui efface un caractère tapé juste avant ; elle compte pour la touche de ce caractère. Pour l'attribuer, une petite pile **en mémoire vive seulement** (32 places au plus, sans accesseur, jamais sérialisée, vidée à la lecture et à chaque remise à zéro) retient les dernières places tapées ; un caractère inséré sans position (signe, glissé, menu, émoji) y laisse un marqueur vide pour que les ⌫ restent alignés. Ne sont pas des erreurs, et vident la pile : l'annulation d'une validation automatique (§5.5), l'effacement d'un mot ou d'une sélection, un curseur déplacé, le choix d'une suggestion, un champ quitté ou changé. Le ⌫ et `?123` ne sont pas empilés. Le taux d'erreur n'est affiché qu'à partir de 20 frappes sur la touche, jamais pour ⌫.

**Borne.** Quand les frappes (ou les erreurs) d'une touche atteignent 2000, frappes, erreurs et cases de cette touche sont divisées par deux : le stockage est borné et les frappes récentes pèsent davantage. La relecture d'une forme absente, abîmée, d'une autre version ou incohérente donne une carte vide.

**Cartes du mode extrême** (issue #106). Chaque disposition du mode extrême (classique, alphabétique) a sa **propre carte**, même forme et mêmes règles, enregistrée à part (`key_heatmap_extreme_classic`, `key_heatmap_extreme_alphabetic`). Une lettre tapée en mode extrême y est comptée, avec son décalage mesuré par rapport à la case de la lettre décodée (une frappe qui sort de cette case, redistribuée, n'est pas comptée) ; les erreurs ⌫ s'y rattachent. Les touches de fonction n'y sont pas comptées. La carte normale ne reçoit plus que les frappes du clavier normal.

**Affichage.** Les réglages ouvrent un écran « Carte de frappe » qui dessine le clavier au repos (normal, ou l'une des deux dispositions du mode extrême, au choix, avec son propre modèle de décalages) selon trois vues : densité des frappes, décalages appris (flèches agrandies) et part d'erreurs. Les boutons d'effacement (« Effacer les données apprises » efface la densité, « Réinitialiser les mesures » les erreurs) sont dans les réglages ; l'écran offre aussi la remise à zéro de l'apprentissage des zones de frappe et de la carte, sans toucher au dictionnaire personnel ni aux mesures de saisie.

---

## 16. Jalons

| Jalon | Contenu |
|---|---|
| M0 | Analyse de corpus (§15.1), construction des lexiques binaires français et anglais, prototype web des modes d'adaptation. |
| M1 | IME Android minimal : profil texte AZERTY et QWERTY, adaptation « calme renforcé », décodage du tap, état neutre de repli. |
| M2 | Validation par espace et annulation, accents, élisions et contractions, bilinguisme (§10.6), barre de ponctuation, typographie française, majuscules. |
| M3 | Profils mot de passe, numériques, e-mail/URL, incognito ; panel de test des champs. |
| M4 | Contacts, dictionnaire personnel, modèle spatial personnalisé, réglages, accessibilité. |
| M5 | Étude utilisateur, calibration, publication (F-Droid). |

Mode extrême (§5.15) : expérimental, ajouté après M4 (X1 simulation, X2 prototype, X3 moteur, X4 IME) ; à valider sur le terrain avant tout changement de défaut.

Saisie par glissement (§5.16) : expérimentale, désactivée par défaut ; à valider sur le terrain (précision, latence).

Ensuite (V2) : bigrammes et prédiction du mot suivant, disposition sur 2 rangées en mode expérimental, autres langues.

---

## 17. Décisions et questions ouvertes

### 17.1 Décisions (2026-11-18)

| Sujet | Décision |
|---|---|
| Nom | NextGlyph |
| Licence | Apache-2.0 (règles pour les données au §10.2) |
| Langues V1 | Français et anglais, actifs simultanément (§10.6) |
| minSdk | 26 (Android 8.0) |
| Rangée 3 | Lettres à 0,9 u (32,4 dp à 360 dp) ; en QWERTY, `↵` au bout de la rangée 2 (§5.1) |
| Saisie par glissement | Après la V1 |
| Hébergement | GitHub |
| Distribution | F-Droid et Google Play (§18) |
| Identifiant d'application | `io.github.superjojo79.nextglyph` (2026-11-20), définitif dès la première publication |

### 17.2 Questions ouvertes

Aucune pour l'instant (l'identifiant d'application est tranché au §17.1).

---

## 18. Hébergement et distribution

### 18.1 Contraintes communes

- **Un même code, deux variantes** (dimension de produit `distribution`) : `fdroid` (aucune permission réseau) et `play` (permission `INTERNET` déclarée par `src/play/AndroidManifest.xml`, pour la seule mise à jour des dictionnaires, §10.7). Même `applicationId`, même `versionCode`, même clé de signature : on passe de l'une à l'autre sans désinstaller. Seul le code réseau de `src/play/` diffère. Aucune dépendance propriétaire : ni Google Play Services, ni Firebase, ni SDK d'analyse ou de publicité. C'est une condition d'entrée sur F-Droid, et c'est cohérent avec le §12.
- **Builds reproductibles.** Le même code source doit produire un APK identique à l'octet près (versions de Gradle et du JDK figées, pas d'horodatage ni de chemin absolu dans l'APK). F-Droid peut alors publier l'APK signé par le projet au lieu de le re-signer avec sa propre clé. Résultat : une même signature sur F-Droid, Google Play et GitHub, et des utilisateurs qui peuvent passer d'une source à l'autre sans désinstaller.
- **Clé de signature** : générée une seule fois, conservée hors du dépôt, avec une sauvegarde hors ligne. Le build la lit dans l'environnement (`NEXTGLYPH_KEYSTORE` et trois variables associées) ; sans elle, l'APK de release n'est pas signé. Sur Google Play, l'inscription à Play App Signing doit utiliser cette même clé comme clé d'application (et non une clé générée par Google), sinon les signatures divergent.
- **Versionnage** : `versionName` sémantique (`1.2.0`) et `versionCode` strictement croissant, identiques dans les trois canaux.

### 18.2 GitHub

- Dépôt public ; fichiers `LICENSE` (Apache-2.0), `NOTICE` (attributions des données, cf. §10.2), `README`, `CONTRIBUTING`, `SECURITY`.
- **Intégration continue** (GitHub Actions) : tests du module `engine`, lint et tests des deux variantes, build des APK de debug, vérification de la reproductibilité (deux builds de l'APK de release non signé de la variante `fdroid`, depuis deux dossiers et sans cache, le second avec le JDK 21 de la recette F-Droid, comparés à l'octet : `scripts/check-reproducible.sh`).
- **Publication** : chaque tag `vX.Y.Z` produit une release GitHub avec les APK signés `nextglyph-X.Y.Z.apk` (variante `fdroid`, référence du build reproductible) et `nextglyph-X.Y.Z-play.apk`, leurs empreintes SHA-256 et leurs attestations de provenance (SLSA, Sigstore). Les paquets de dictionnaires (§10.7) ont leur propre workflow et leur propre release `dictionnaires`.
- Les lexiques binaires sont générés par `tools/` pendant le build, pas versionnés. Seules les sources de données (ou un script de téléchargement avec sommes de contrôle) sont dans le dépôt. Chaque source a un miroir figé dans une release du dépôt (`mirrors` dans `tools/data/sources.json`), essayé avant l'URL officielle : un fichier écrasé en place par son auteur ne casse pas le build.
- Procédure complète (clé, secrets, tags, F-Droid, Play) : [PUBLISHING.md](PUBLISHING.md).

### 18.3 F-Droid

- Métadonnées dans le dépôt au format fastlane : `fastlane/metadata/android/<locale>/` (titre, descriptions, captures, notes de version), en `fr-FR` et `en-US`.
- La recette de build F-Droid ([`docs/fdroid/`](fdroid/io.github.superjojo79.nextglyph.yml), à copier dans fdroiddata) construit la variante `fdroid` (`gradle: [fdroid]`) et doit pouvoir construire l'APK depuis les sources, y compris les lexiques. Les sources de données doivent donc être accessibles et sous licences libres (§10.2).
- Objectif : aucune « anti-fonctionnalité » signalée par F-Droid. Les dictionnaires s'y mettent à jour par fichier signé importé à la main (§10.7).

### 18.4 Google Play

- **Cible SDK** : Google Play impose de cibler une version récente d'Android (`targetSdk`), relevée chaque année. La règle exacte est à vérifier à chaque publication.
- **Variante `play`** : seule à déclarer `INTERNET`, pour la recherche de mise à jour des dictionnaires (opt-in, à la demande, §10.7).
- **Section « Sécurité des données »** : déclarer qu'aucune donnée n'est collectée ni partagée (réponses détaillées de tous les formulaires : [PLAY-CONSOLE.md](PLAY-CONSOLE.md)). Les données traitées uniquement sur l'appareil (texte saisi, contacts, dictionnaire personnel) ne sont en principe pas considérées comme collectées. À confirmer avec la politique en vigueur au moment de la publication.
- **Contacts** : la permission `READ_CONTACTS` impose une explication claire avant la demande (écran de réglages, §6.1) et une politique de confidentialité publiée.
- **Politique de confidentialité** : requise par Google Play ; une page courte qui reprend le §12, en français et en anglais : [PRIVACY.md](PRIVACY.md), publiée par le dépôt (ou GitHub Pages).
- **Format** : Google Play exige un app bundle (`.aab`) pour une nouvelle application ; le workflow de release le produit pour la variante `play`, signé avec la même clé que les APK. Play App Signing doit être configuré avec cette clé (« fournir votre propre clé »).
- Fiche du store en français et en anglais, générée à partir des mêmes textes que les métadonnées fastlane.

---

## Annexe — Projets de référence

| Projet | Licence | Intérêt |
|---|---|---|
| FlorisBoard | Apache-2.0 | Architecture Kotlin moderne, gestion des profils de champ. |
| HeliBoard | GPL-3.0 | Dérivé d'AOSP LatinIME : dictionnaires, correction, bigrammes. |
| AnySoftKeyboard | Apache-2.0 | Dispositions, packs de langues. |
