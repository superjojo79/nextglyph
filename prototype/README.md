# Prototype web du clavier NextGlyph

Prototype HTML/JavaScript pour **tester au doigt, sur un vrai téléphone**, le ressenti des modes d'adaptation (SPEC §5) avant d'écrire l'IME Android. Il n'est pas livré aux utilisateurs.

- Aucune étape de build, aucune dépendance, aucun CDN : HTML + modules JavaScript (ES2022) + CSS.
- Aucune donnée n'est envoyée sur le réseau. Le journal des frappes et les réglages restent dans le navigateur.

## Ouvrir le prototype

Les modules ES et le chargement des lexiques (`fetch`) exigent un serveur HTTP : l'ouverture directe de `index.html` (`file://`) ne fonctionne pas.

Depuis le dossier `prototype/` :

```sh
python -m http.server 8000
```

(Sans Python : `php -S 0.0.0.0:8000`, ou tout autre serveur de fichiers statiques déjà installé. Ne pas utiliser `npx`.)

- Sur l'ordinateur : <http://localhost:8000>.
- Sur le téléphone, connecté **au même réseau local** (Wi-Fi) : `http://<adresse IP de l'ordinateur>:8000`, par exemple `http://192.168.1.20:8000`. L'adresse se lit avec `ipconfig` (Windows) ou `ip addr` / `ifconfig` (Linux, macOS). Si la page ne s'ouvre pas, autoriser le port 8000 dans le pare-feu de l'ordinateur. Par défaut, `python -m http.server` écoute sur toutes les interfaces ; ajouter `--bind 127.0.0.1` pour le limiter à la machine locale.
- Arrêter le serveur (Ctrl+C) quand le test est terminé.

Tests de la logique pure (Node 24) :

```sh
cd prototype
node --test
```

## Utilisation

Le clavier occupe le bas de l'écran. Le texte tapé s'affiche en haut (mot en cours souligné). Le bouton **Réglages** ouvre le panneau ; chaque réglage agit en direct et est conservé dans le navigateur (`localStorage`).

- Barre de suggestions : 3 mots (le candidat dominant, s'il existe, est au centre et surligné) ; juste après une validation, la barre de ponctuation `, . ? ! : … '`.
- Espace : affiche la langue estimée (`FR`/`EN`) et, si un candidat domine, `␣ mot` (le mot qu'elle va insérer). Un `⌫` immédiatement après une insertion automatique rétablit le texte tapé.
- Double espace : remplace l'espace automatique par `. ` et active la majuscule.
- La touche `?123` n'est pas implémentée dans le prototype (pas de couche symboles).

## Réglages

Les noms sont ceux de la spécification.

### Clavier

| Réglage | Rôle |
|---|---|
| Disposition | AZERTY ou QWERTY (§5.1). |
| Hauteur des rangées | Hauteur d'une rangée en pixels (la spec vise 38 dp). |

### Adaptation (§5.2)

| Réglage | Rôle |
|---|---|
| Mode | Désactivé ; Calme (opacité légère seulement) ; Calme renforcé (opacité, taille du libellé, largeur plafonnée faible, défaut) ; Élastique (opacité forte, libellé, largeur plafonnée à `adapt.maxDisplacement`). |
| `adapt.minOpacity` | Opacité d'une lettre sans continuation possible (r = 0). |
| `adapt.minWidth` | Largeur (en u) d'une lettre sans continuation, avant normalisation de la rangée. |
| `adapt.gain` | Pente de la largeur : `largeur = 0,8 + gain·√r`. |
| `adapt.spaceGain` | Élargissement de l'espace : `repos + spaceGain·P(fin)`. |
| `adapt.maxDisplacement` | Plafond du déplacement du centre d'une touche, en fraction de sa largeur au repos (défaut 0,5). |
| `adapt.fastTypingMs` | Si deux frappes sont séparées de moins que cette durée, la mise à jour visuelle est différée jusqu'à une pause. Le décodage reste actif. |
| Animation | Durée de la transition (100 ms par défaut ; 0 si l'utilisateur demande moins d'animations). |

La disposition est toujours **gelée tant qu'un doigt est posé** : elle ne change qu'après le relâchement. Au début d'un mot, l'adaptation est atténuée de moitié. Un préfixe inconnu (même après correction à distance 1) ramène le clavier à l'état neutre.

### Décodage du tap (§5.3)

`score(c) = P(point | c) · P(c | p)^λ`, avec `P(point | c)` mélange de la position affichée et de la position de repos.

| Réglage | Rôle |
|---|---|
| `decode.alpha` (α) | Part de la position affichée (utilisateur qui vise ce qu'il voit) contre la position de repos (vise de mémoire). |
| `decode.lambda` (λ) | Poids du modèle de langue. 0 = décodage purement spatial. |
| `decode.sigma` (σ) | Dispersion du tap, en unités de touche (u). Plus il est petit, plus un tap précis sur une touche atténuée l'emporte. |

La lettre produite est flashée brièvement : c'est celle de score maximal, pas forcément la touche sous le doigt.

### Validation par espace (§5.5)

| Réglage | Rôle |
|---|---|
| Validation par espace | Active le cas 2 (remplacement par un candidat dominant). |
| `autocommit.minProb` | Probabilité minimale du candidat dominant (0,60). |
| `autocommit.minRatio` | Rapport minimal entre le 1er et le 2e candidat (2,0). |
| `autocommit.rejectLimit` | Nombre d'annulations (⌫) d'une même correction avant de ne plus la proposer automatiquement. |

### Texte (§5.6, §5.7)

| Réglage | Rôle |
|---|---|
| Typographie française | Espaces fines insécables (U+202F) avant `; ! ?`, insécable (U+00A0) avant `:`, uniquement quand la langue estimée de la phrase est le français. |
| Double espace → point | Active le remplacement décrit plus haut. |
| Majuscules automatiques | Début de champ et après `. ? ! …`. |

### Langues (§10.6)

| Réglage | Rôle |
|---|---|
| Langues actives | Français, anglais ou les deux (mélange selon le score de langue). |
| Langue préférée de départ | Point de départ du score. |
| Verrouillage | Force FR ou EN (équivalent du menu de l'espace) ; « Automatique » laisse le score décider. |
| Fenêtre du score | Nombre de mots validés pris en compte (8). |

### Débogage

Affiche `r(c)` sur chaque touche, `P(fin)`, la langue estimée (π en %) et la langue de la phrase.

### Journal des frappes

Chaque tap (position x, y en unités u sur la largeur du clavier = 10 u ; touche sous le doigt ; touche décodée ; préfixe ; temps en ms ; disposition ; mode) est conservé en mémoire (20 000 maximum). **Exporter le journal (JSON)** télécharge un fichier local ; **Effacer le journal** le vide. Il est perdu au rechargement de la page.

## Mode extrême (étape X2)

Prototype du « mode extrême » décrit dans le cadrage (`mode-extreme.md`, §2.5, §3, §12) : grille alphabétique **fixe** 3 × 9 (`abcdefghi` / `jklmnopqr` / `stuvwxyz'`) et 4ᵉ rangée fixe (`?123`, `✦`, espace, `↵`, `⌫`). C'est une page à part, qui réutilise le moteur du prototype normal (lexiques, distribution, langue, validation, éditeur, réglages).

### Ouvrir

Même serveur que ci-dessus, puis <http://localhost:8000/extreme.html> (lien « mode extrême » en haut de `index.html`, et « mode normal » depuis `extreme.html`).

### Principe

- **Lettres actives** : plus petit ensemble de lettres dont la masse atteint `1 − ε` (ε = 0,1 / 0,2 / 0,5 % selon la Prudence, ou 1 %). La position 1 n'est jamais filtrée (sauf réglage), les lettres menant à un mot du dictionnaire personnel sont protégées, un préfixe inconnu ou un ensemble vide rend toutes les cases actives. L'apostrophe est active quand une forme du lexique la suit (`l'`, `qu'`, `aujourd'hui`). La touche de l'apostrophe est une touche de ponctuation dynamique (`'`, `-` ou `,` selon le mot ; appui long pour les autres signes), jamais désactivée ; les élisions non tapées (`cest` → `c'est`) comptent dans les lettres actives et les suggestions.
- **Lettres inactives** : estompées (contraste réglable, 3:1 par défaut, calculé d'après les couleurs réelles du thème) et **non tapables**. Les actives grossissent façon Calme renforcé (opacité, libellé, débordement ≤ 0,15 case dans les cases inactives voisines). Rien ne se déplace.
- **Zones de frappe** : un tap dans le noyau (0,5 de la case) d'une case active donne toujours cette lettre ; ailleurs, la lettre active qui maximise `N(point ; centre, σ) · P(c)^λ` (Voronoï pondéré restreint aux actives), ou le plus proche voisin simple. Toute la grille est couverte. Le décodage utilise l'état logique du préfixe ; l'affichage est gelé pendant le toucher.
- **Touche ✦** : un appui = toutes les lettres libres pour un mot (décodage spatial pur `λ = 0`, saisie littérale, mot inconnu **adopté au dictionnaire personnel** sauf annulation par `⌫`) ; double appui (≤ 300 ms) ou appui long = **verrouillé** (comportement normal sur grille complète) ; un appui lève le verrou. Le mode « un mot » retombe à l'espace, à la ponctuation, à une suggestion ou à `↵` ; le verrou tombe à « Vider » et à chaque nouvelle phrase de la session.
- **Accents** : par la correction (restitution à la validation) ; en composition, l'orthographe accentuée dominante s'affiche (`écol`, règle des 95 %) ; option : touche `´` dans la barre (cycle `e → é → è → ê → ë → e`, la plus probable d'abord).

### Réglages (panneau « Réglages », conservés dans `localStorage`)

**Disposition** : sélecteur visible en haut de `extreme.html` (et dans les réglages) : Alphabétique (3 × 9), AZERTY ou QWERTY compacts, avec leurs décalages de rangées (AZERTY : rangée 3 décalée de 1,5 touche ; QWERTY : rangée 2 décalée d'une demi-touche, rangée 3 d'une touche) ; l'apostrophe ferme la rangée 3. La logique est identique dans les trois cas : les touches ne bougent jamais, les inactives sont estompées et non tapables, les zones de frappe (Voronoï pondéré avec noyau) couvrent toute la zone des lettres, marges des rangées décalées comprises ; la rangée de fonctions et ✦ sont inchangées, l'adjacence de la correction suit la disposition. Le choix (valeur d'énumération seulement) est conservé dans `localStorage`. Au premier lancement : AZERTY si la langue active est le français, sinon la disposition du mode normal du prototype. Le panneau « Session chronométrée » est replié par défaut.

Réglages du cadrage §12.2 : ε, filtrage de la position 1, croissance (Calme renforcé / plus forte / aucune), débordement 0 à 0,3 case, contraste des inactives, contour pointillé, zones (Voronoï / plus proche voisin), λ et σ (réglages du décodage), noyau 0,3 à 0,6, animation 0 / 60 / 100 / 150 ms (0 si l'utilisateur demande moins d'animations), gel pendant le toucher, saisie rapide, position et libellés de ✦, indice « mot bloqué » (✦ clignote après un `⌫` qui efface un tap redistribué), accents, **superposition de débogage** (zones de frappe colorées par lettre, noyaux, V(p) et probabilités).

### Session chronométrée (mesure)

Panneau « Session chronométrée », présent dans **les deux pages** (`index.html` sert de référence « mode normal » avec la même mesure). Choisir la langue et la durée (1, 2, 5 ou 10 min), « Démarrer » : une phrase imposée (6 mots courants tirés de `data/sample-fr.json` / `sample-en.json`, mêmes phrases dans les deux modes) s'affiche ; on la tape puis `↵`. Le chrono d'une phrase court du premier tap à `↵` ; la session se termine à la fin de la phrase en cours une fois la durée écoulée. `↵` change de phrase et vide le champ.

Résultats : mots/min (5 caractères par mot), erreurs non corrigées (distance d'édition à la phrase imposée), part de `⌫` et, pour le mode extrême, taps redistribués (et part effacée aussitôt par `⌫`), mots libres, usages de ✦, taps dans/hors noyau, histogramme du nombre de lettres actives. Le panneau affiche le gain de vitesse extrême / normal.

**Confidentialité** : seuls des agrégats numériques sont écrits dans `localStorage` (`nextglyph-measures`) : un enregistrement de compteurs par session (le rang dans la liste suffit à tracer la progression ; 50 sessions maximum par mode). Jamais de texte, de séquence de frappes ni d'horodatage. `log.js` n'est pas utilisé par le mode extrême. Export manuel : « Exporter les agrégats (JSON) » ; « Effacer les agrégats » vide tout. Le dictionnaire personnel reste **en mémoire** (il disparaît au rechargement) pour la même raison.

Fichiers : `extreme.html`, `extreme.css`, `src/extreme-grid.js` (logique pure), `src/extreme-app.js` (rendu et événements), `src/measure.js` (session et agrégats, purs), `src/measure-ui.js` (panneau partagé).

### Écarts connus (mode extrême)

- Variante à 3 rangées, case accentuée adaptative et couche `?123` : non implémentées. Pas d'appui long sur les voyelles ni de majuscule manuelle.
- Les phrases de session sont des suites de mots courants (l'exemple versionné est une liste de mots) : sans ponctuation, comparées sans tenir compte de la casse.
- Accents de composition et apostrophe : calculés sur les meilleures formes du sous-arbre (approximation) ; l'apostrophe tapée valide le radical comme mot littéral.
- La correction utilise l'adjacence de la grille alphabétique (voisines, diagonales comprises) ; le cas « espace tapée sur les touches voisines » n'existe pas dans le prototype.
- Un mot libre déjà connu du lexique est quand même restitué avec ses accents à la validation (seuls les mots inconnus sont strictement littéraux).

## Données

Format : `[{"w": "école", "f": 12345}, ...]` (mot avec accents, apostrophes et traits d'union ; fréquence relative).

Au démarrage, pour chaque langue, le prototype charge `data/<langue>.json` **s'il existe**, sinon le petit lexique d'exemple versionné `data/sample-<langue>.json` (environ 1 000 mots, fréquences plausibles de type loi de Zipf). Une ligne sous la zone de texte indique ce qui est chargé : `Lexiques — FR : 100000 mots (générés) ; EN : 100000 mots (générés)`, ou `(exemple)` avec un renvoi à cette section.

### Générer les vrais lexiques

Depuis la racine du dépôt (télécharge les sources la première fois, environ 95 Mio, puis construit les listes de mots ; JDK requis) :

```sh
./gradlew :tools:exportPrototypeData                          # 100 000 formes les plus fréquentes par langue
./gradlew :tools:exportPrototypeData -PprototypeWords=50000   # autre limite
```

Cela écrit `prototype/data/fr.json` et `en.json`, puis il suffit de recharger la page. Ces fichiers (environ 2,5 Mo chacun pour 100 000 formes) ne sont **pas versionnés** (ignorés par le contrôle de version) : ils dérivent de Lexique 4.10 (CC BY-SA 4.0), de Dicollecte (MPL-2.0), de SCOWL et de Tatoeba (CC BY 2.0 FR), voir `docs/DATA.md`. Pour revenir aux exemples, supprimer ces deux fichiers. Le prototype supporte 100 000 mots par langue (trie construit au chargement ; voir `test/lexicon.test.js`).

Les formes avec apostrophe ou trait d'union (`j'ai`, `peut-être`, `don't`) sont indexées sous leur clé de lettres (`jai`, `peutetre`, `dont`) : c'est ainsi que la validation les restitue (§5.5, cas 2).

## Organisation

```
prototype/
  index.html, style.css      page et styles (clair / sombre)
  extreme.html, extreme.css  prototype du mode extrême
  data/                     sample-*.json (exemples versionnés) ; fr.json, en.json générés, non versionnés
  src/
    normalize.js            normalisation (§5.8)
    datasource.js           choix du fichier de lexique (généré, sinon exemple)
    lexicon.js              trie de lexique (§10.1)
    language.js             score de langue (§10.6)
    distribution.js         P(c | p), P(fin | p), candidats, corrections (§5.2, §10.4)
    layout.js               dispositions §5.1 et solveur d'adaptation §5.2
    freeze.js               gel pendant le toucher, saisie rapide
    decoder.js              décodage du tap (§5.3)
    validation.js           validation par espace (§5.5)
    punctuation.js          ponctuation, typographie, majuscules (§5.6, §5.7)
    session.js              texte, mot en cours, annulation, barre de suggestions
    settings.js, log.js     réglages, journal
    engine.js               assemblage de la logique pure
    app.js                  affichage, Pointer Events, panneau de réglages
    extreme-grid.js         mode extrême : ensemble actif, Voronoï pondéré, ✦, accents (pur)
    extreme-app.js          mode extrême : rendu, événements, débogage des zones
    measure.js, measure-ui.js  session chronométrée et agrégats (pur / panneau partagé)
  test/                     tests `node --test` (trois blocs par fichier)
  testkit/                  données de test partagées
```

## Écarts connus par rapport à la spécification

- Le mélange bilingue pondère π par la masse du préfixe dans chaque lexique (a posteriori bayésien) : un préfixe présent seulement en anglais pousse vers l'anglais.
- Corrections : distance d'édition 1 seulement (pas de distance 2 à la validation), pénalités fixes selon le type d'édition et la proximité des touches.
- Pas d'apprentissage du modèle spatial (σ unique réglable), pas de contacts, pas de dictionnaire personnel, pas de bigrammes.
- Pas de couche `?123`, de majuscule manuelle, de variantes accentuées par appui long ni de menu de l'espace (le verrouillage de langue passe par les réglages).
- Largeurs : la formule `0,8 + gain·√r` est appliquée telle quelle puis mélangée vers le repos selon le mode ; l'espace est élargi de `spaceGain·P(fin)`, les lettres de la rangée absorbent la différence.
- Le décodage s'effectue au relâchement, avec la disposition affichée au moment du toucher (gelée).
- Les touches `↵`/`⌫` et `?123` ne sont jamais adaptées.

Ponctuation du mode extrême : inversions (`peuton` → `peut-on`, `atil` → `a-t-il`), `?` proposé sur la touche dynamique dans une question, menu classé selon les signes tapés (en mémoire seulement) et apostrophes révélées par le mot suivant (`sil vous` → `s'il vous`).
