# Journal des décisions

Chaque entrée consigne une décision d'architecture : contexte, décision, mesures, alternatives écartées. Les entrées ne sont pas réécrites ; une décision remise en cause fait l'objet d'une nouvelle entrée.

---

## 2026-11-19 — Structure et format binaire du lexique

### Contexte

Le lexique (spec §10.1) doit répondre, pour un préfixe normalisé `p`, à `P(c | p)` pour chaque lettre, à `P(fin | p)` et aux meilleures complétions, en moins de 1 ms pour 500 000 clés (§11.3), avec un fichier de 8 Mo au plus par langue, chargé par `mmap` sans reconstruire de graphe d'objets. Une clé peut porter plusieurs formes d'affichage (`a`/`à`, `ou`/`où`), chacune avec sa fréquence.

### Décision

**Trie compact (arbre radix) sérialisé en ordre postfixe**, lu directement dans le `ByteBuffer` (package `nextglyph.engine.lexicon`, format détaillé dans `LexiconFormat.kt`).

- **Radix** : les chaînes de nœuds à un seul enfant et non terminaux sont fusionnées en une étiquette. Sur un lexique synthétique de 500 000 clés, cela ramène environ 910 000 nœuds de trie à 560 000 enregistrements.
- **Un enregistrement par enfant**, rangé dans le bloc de son parent : un octet d'en-tête (index du premier caractère sur 5 bits, drapeaux `HAS_CHILDREN`, `TERMINAL`, `LONG_LABEL`), l'étiquette, puis selon les drapeaux :
  - nœud interne : masse du sous-arbre (16 bits), fréquence maximale d'une forme du sous-arbre (varint exact), distance vers le bloc enfant (varint) ;
  - nœud terminal : les formes, en ligne (fréquence varint, longueur UTF-8, octets ; longueur 0 quand la forme est identique à la clé, cas le plus fréquent).
- **Ordre postfixe** : les blocs enfants sont écrits avant leur parent. Les distances sont donc positives et petites pour les nœuds profonds (les plus nombreux), et toute descente progresse vers le début du fichier. Le lecteur vérifie qu'un bloc enfant se termine avant son parent : même un fichier corrompu ne peut pas faire boucler une requête.
- **Calcul de la distribution** : descente sur `p` (au plus 28 enregistrements lus par niveau), puis lecture des enfants du nœud atteint ; `P(c | p) = masse(c) / (masse_fin + Σ masses)`. Les probabilités et `P(fin)` somment donc à 1 par construction. Un préfixe au milieu d'une étiquette a une seule continuation, de probabilité 1.
- **Complétions** : recherche best-first ; la file de priorité ordonne nœuds et formes par fréquence (borne exacte pour un nœud : fréquence maximale stockée), puis par clé. Seuls les sous-arbres susceptibles de contenir un résultat sont ouverts.

**Représentation des fréquences.**

- Fréquence d'une forme : `Long` dans `[1, Long.MAX_VALUE]`, stockée exactement (varint, 9 octets au plus). Les doublons exacts s'additionnent avec saturation à `Long.MAX_VALUE`.
- Masses (sommes de fréquences) : calculées en `Double`, donc sans dépassement de capacité (500 000 × `Long.MAX_VALUE` ≈ 4,6·10²⁴). Celle d'une feuille est recalculée exactement à partir de ses formes ; celle d'un nœud interne est stockée quantifiée sur 16 bits, en échelle logarithmique (`round(log2(m) · 512)`, plage `[1, 2¹²⁸]`, erreur relative ≤ 0,07 %, calcul par `StrictMath` pour un codage identique sur toutes les plateformes). Cette erreur est sans effet visible sur l'adaptation du clavier.
- Fréquence maximale d'un sous-arbre : exacte (varint), pour que l'ordre des complétions soit exact, y compris près de `Long.MAX_VALUE`.

**En-tête** : magic `NGLX`, version (u16), étiquette de langue BCP 47, nombres de clés et de formes, position du bloc racine, taille des données. Le chargement vérifie l'en-tête et la taille exacte du tampon en O(1) ; chaque lecture de nœud est bornée et toute incohérence lève `LexiconFormatException`.

**Lexique en mémoire = lexique sérialisé** : `LexiconBuilder.build()` sérialise puis charge le résultat. Il n'existe qu'une implémentation de lecture, et l'aller-retour binaire est identique par construction.

**Formes invalides** : `LexiconBuilder(tag, InvalidFormPolicy.REJECT | SKIP)`. Par défaut, une forme non indexable lève une `IllegalArgumentException` qui la cite ; en mode `SKIP`, elle est ignorée et consignée dans `skippedForms`, pour que les outils d'import (`tools/`) publient ce qu'ils ont écarté.

### Mesures

Lexique synthétique de 500 000 clés (`SyntheticLexicon` : radicaux syllabiques, familles de flexions verbales, nominales et adjectivales, 514 917 formes dont 148 356 accentuées, fréquences de Zipf), programme `LexiconBenchmark.kt`. Poste de développement Windows 11, JDK 25 (HotSpot), lexique chargé par `mmap`.

| Mesure | Résultat | Budget |
|---|---|---|
| Taille du fichier | 6 351 172 octets (6,06 Mio, 12,7 octets par clé) | ≤ 8 Mo |
| Chargement (`mmap` + en-tête) | 16 ms | ouverture < 150 ms |
| Construction (hors `tools/`) | 1,2 s | — |
| `distribution` (200 000 préfixes aléatoires) | moyenne 1,7 µs, p99 3,5 µs | < 1 ms |
| `completions(p, 5)` (50 000 préfixes) | moyenne 13 µs, médiane 7 µs, p99 41 µs | — |
| `completions("", 5)`, pire préfixe | moyenne 32 µs, p99 45 µs | — |

Les maxima isolés de quelques millisecondes relevés par le programme correspondent à des pauses du ramasse-miettes ou du compilateur JIT : répéter 20 000 fois le préfixe concerné donne un p99 inférieur à 50 µs. Ces mesures restent à refaire sur un téléphone de milieu de gamme ; la marge sur le budget de `distribution` est d'environ 300× au p99.

### Alternatives écartées

- **DAWG minimal** (suggéré par §10.1) : le partage des suffixes empêche de stocker sur un nœud la masse et la fréquence maximale de son sous-arbre, puisqu'un même nœud appartient à des mots de fréquences différentes. Il faudrait des sorties pondérées sur les arcs (FST), plus complexes à construire et à lire, pour un gain de taille non nécessaire : le trie radix tient déjà dans le budget. À reconsidérer si les vrais lexiques dépassent 8 Mo.
- **Trie non compressé** : environ 910 000 nœuds au lieu de 560 000, environ 9 Mo estimés avec le même encodage, hors budget.
- **Masses exactes sur 64 bits** : déborderaient avec des fréquences proches de `Long.MAX_VALUE` et coûteraient 2 à 6 octets de plus par nœud interne. Masses en `float` 32 bits : 450 Ko de plus pour une précision inutile.
- **Fréquences des formes quantifiées** : gagnerait environ 1 Mo, mais les complétions et `displayForms` ne restitueraient plus les fréquences fournies.
- **Formes d'affichage dans une table séparée** : un pointeur de 3 à 4 octets par mot (environ 1,7 Mo) au lieu de formes en ligne.
- **Ordre préfixe (parent avant enfants)** : les distances vers l'avant dépendent de la taille des sous-arbres encore à écrire, ce qui impose deux passes ; l'ordre postfixe s'écrit en une passe.
- **Validation complète au chargement, ou somme de contrôle** : coûte un parcours de tout le fichier (plusieurs millisecondes) à chaque ouverture du clavier. La vérification paresseuse à chaque lecture suffit à garantir qu'aucune requête ne plante ni ne boucle.
- **Distribution de la lettre suivante précalculée par nœud** (28 probabilités) : multiplierait la taille par 10 pour gagner quelques microsecondes.

---

## 2026-11-19 — Validation par espace : correction des préfixes connus

### Contexte

Le §5.2 ne prévoit la correction à distance d'édition que pour un préfixe inconnu, et le §5.5 ne précisait pas si les candidats de la validation par espace comprennent des corrections quand le texte tapé est un préfixe valide. L'analyse M0 (`docs/analysis/M0-corpus.md`, partie 2) simule un utilisateur qui tape les mots des corpus de test Tatoeba avec 0, 2 ou 5 % de fautes de substitution par une touche voisine et appuie sur espace dès que la touche espace affiche le mot voulu.

### Décision

À la validation par espace, les candidats comprennent les corrections à distance 1 (pondérées par l'adjacence) **même si le texte tapé est un préfixe connu**, dès lors que ce n'est pas un mot du lexique (§5.5, §10.4). L'adaptation visuelle (§5.2) n'est pas modifiée.

### Mesures

Fausses validations (part des validations automatiques), 5 % de fautes, `minProb = 0,7` : français 4,83 % → 2,10 %, anglais 3,74 % → 1,62 %. Sans cette correction, aucun réglage de la grille testée (`minProb` 0,4 à 0,9, `minRatio` 1,5 à 10, longueur minimale 1 à 3) ne passe sous 3 % en français (minimum 3,26 %) : les fausses validations viennent de fautes qui forment un autre préfixe valide (`ke` pour `le`), surtout sur les mots de 2 à 4 lettres. Coût sans faute de frappe : 18,3 → 17,3 % de mots complétés en français, KSPC 0,940 → 0,944.

### Alternatives écartées

- **Longueur minimale avant validation automatique** (2 ou 3 lettres) : réduit les fausses validations sans les ramener sous 3 % en français ; sans effet une fois la correction étendue.
- **Seuils plus élevés seulement** (`minProb` 0,8 ou 0,9) : les fausses validations dues aux fautes ont une confiance élevée ; 4,76 % au mieux en français à 5 % de fautes, et beaucoup moins de complétions.

---

## 2026-11-19 — Seuils de la validation par espace

### Contexte

Le §5.5 fixait `autocommit.minProb = 0,60` et `autocommit.minRatio = 2,0` à titre provisoire, à recalibrer par l'analyse du §15.1. Objectif du §15.2 : moins de 3 % de validations automatiques annulées, approximé par le taux de fausses validations simulé.

### Décision

`autocommit.minProb = 0,70` (au lieu de 0,60) ; `autocommit.minRatio = 2,0` inchangé. Réglage « Prudence de la validation » (§14) : Prudente 0,80, Normale 0,70, Audacieuse 0,60. Pas de longueur minimale.

### Mesures

Avec la correction des préfixes connus (entrée précédente), fausses validations sur les corpus de test :

| `minProb` | FR 0 / 2 / 5 % de fautes | EN 0 / 2 / 5 % | Mots complétés ou corrigés, FR / EN sans faute | KSPC FR / EN |
|---|---|---|---|---|
| 0,60 | 0,73 / 1,41 / 2,59 % | 1,01 / 1,15 / 1,61 % | 19,3 / 24,2 % | 0,936 / 0,928 |
| **0,70** | **0,67 / 1,17 / 2,10 %** | **1,11 / 1,19 / 1,62 %** | **17,3 / 20,9 %** | **0,944 / 0,939** |
| 0,80 | 0,57 / 0,98 / 1,76 % | 1,03 / 1,09 / 1,47 % | 14,7 / 17,1 % | 0,953 / 0,951 |

0,60 respecte aussi l'objectif, mais avec une marge faible (2,59 %) pour un modèle de fautes optimiste (substitutions seulement, que la correction sait traiter) ; 0,70 garde une marge d'environ un tiers pour un coût de 2 à 3 points de mots complétés. `minRatio` n'a pas d'effet mesurable dès que `minProb ≥ 0,67` (la condition est alors toujours remplie) ; il est conservé comme garde-fou et pour le réglage Audacieuse.

### Alternatives écartées

- **0,60 (valeur initiale)** : marge trop faible à 5 % de fautes en français.
- **0,80 et plus** : gain de 0,3 point sur les fausses validations pour 2,6 points de mots complétés en moins (FR) ; retenu pour le réglage Prudente.

---

## 2026-11-19 — Score de langue : fenêtre de 4 mots, indice par fréquence relative

### Contexte

Le §10.6 fixait une fenêtre glissante de 8 mots, et comptait les mots communs aux deux langues « pour les deux langues ». L'analyse M0 (partie 3) mesure, sur le corpus mixte étiqueté (1,1 million de mots, 32 501 changements de langue), la part des mots dont la langue dominante avant la frappe est la bonne, le délai pour suivre un changement de langue et les fausses validations attribuables à la langue.

### Décision

Fenêtre de **4 mots**. Chaque mot validé apporte un indice **proportionnel à sa fréquence relative** dans chaque lexique, `(f_FR, f_EN) / (f_FR + f_EN)`, au lieu d'un simple test d'appartenance.

### Mesures

| Indice, fenêtre | Langue dominante correcte | Délai moyen | Changements non rattrapés |
|---|---|---|---|
| appartenance, 8 (ancienne règle) | 86,9 % | 4,41 mots | 1 103 |
| appartenance, 4 | 91,1 % | 2,53 mots | 228 |
| fréquence, 2 | 94,1 % | 1,47 mot | 31 |
| **fréquence, 4** | **92,6 %** | **2,48 mots** | **179** |

Les fausses validations du corpus mixte dépendent peu de la fenêtre (< 0,02 point) : 0,58 % sans faute et 0,90 % à 2 % de fautes (`minProb = 0,7`), contre 0,54 % et 0,84 % si la langue de la phrase est connue ; environ un quart d'entre elles sont attribuables à la langue (22 à 26 % avec l'indice par fréquence, 26 à 30 % avec l'appartenance).

### Alternatives écartées

- **Fenêtre de 2 ou 3 mots** : légèrement meilleure sur ce corpus (+1,1 à +1,5 point), mais le corpus mixte change de langue tous les 34 mots en moyenne, ce qui favorise la réactivité, et la stabilité sur un long texte monolingue n'est pas mesurée ; une fenêtre de 2 mots bascule sur un seul mot ambigu, contraire à l'exigence « pas de bascule brutale » du §10.6. À réévaluer sur des textes réels (M5).
- **Appartenance aux lexiques** : les mots courts communs (`a`, `on`, `son`, `plus`) tirent le score vers 50/50 ; moins précise à toutes les tailles de fenêtre.

## 2026-11-19 — Cœur adaptatif du moteur : poids, solveur, animation, décodeur

### Contexte

Le profil Texte adapte la disposition après chaque frappe (spec §5.2) et décode les taps avec le modèle de langue (§5.3), sous les invariants du §2 (topologie immuable, déplacement plafonné, gel pendant le toucher, atténuer sans désactiver) et en moins de 1 ms par frappe (§11.3). Le package `nextglyph.engine.adapt` (Kotlin pur) fournit ce cœur à l'IME.

### Décision

**API.** Tampons mutables réutilisables, sans allocation dans les chemins appelés à chaque frappe : `KeyWeightCalculator` remplit des `KeyWeights` (`r(c)`, `P(fin)`, intensité, origine), `LayoutSolver` en déduit une `AdaptedLayout` (largeur, opacité, échelle du libellé par touche ; `widthsByRow()` se passe à `KeyboardGeometry.compute`), `AdaptiveLayoutState` applique gel, report et animation, `TapDecoder` remplit une `TapDecoding`. Toutes les constantes réglables sont dans `AdaptationConfig` / `TapDecoderConfig` (immuables), pour qu'une recalibration ne touche qu'un endroit.

**Poids.** `r(c) = P(c | p) / max`, le maximum étant pris sur les lettres de la disposition (l'apostrophe et le trait d'union ne sont pas des touches du profil Texte). Début de mot : intensité 0,5. Préfixe inconnu : correction à distance d'édition 1 (substitution par une touche voisine pondérée par `exp(−d² / 2σ²)` sur la distance entre centres au repos, lettre en trop, lettre manquante), des positions proches de l'endroit où le préfixe devient inconnu vers le début, au plus 96 candidats ; la distribution retenue mélange celles des candidats connus, pondérées par poids d'édition × masse ; intensité 0,5 ; sans candidat, état neutre. La transposition (distance 2 au sens de Levenshtein) n'est pas tentée.

**Solveur.** Les largeurs cibles suivent les formules du §5.2, normalisées sur les lettres de la rangée (les touches de fonction gardent leur largeur ; l'espace vise `repos + spaceGain · P(fin)` et ne descend jamais sous son repos), puis sont mélangées avec le repos selon l'intensité. Le respect des contraintes est exact et en O(n) : chaque bord intérieur d'une rangée est une variable ; une passe de droite à gauche calcule l'intervalle des positions admissibles de chaque bord (largeur minimale, largeur fixe, somme des deux bords bornée par le plafond de déplacement du centre) ; la disposition au repos est toujours admissible, donc aucun intervalle n'est vide ; une passe de gauche à droite place chaque bord au plus près de sa cible dans son intervalle. Le plafond est appliqué avec une marge de 10⁻⁵ u, si bien qu'il tient aussi pour les centres recalculés à partir des largeurs `Float` (testé sans tolérance sur 3 000 distributions aléatoires).

**Modes.** Le plafond est par touche, en fraction de sa propre largeur au repos (0,5 × 0,9 u pour une lettre de la rangée 3). Calme : opacité seule. Calme renforcé (défaut) : opacité, libellé, plafond 0,15. Élastique : tout, plafond `adapt.maxDisplacement` = 0,5.

**Décodeur : règles de frontière.**
- La nature de la touche est celle de la touche *affichée* sous le doigt : un tap sur espace, ⌫, ↵ ou `?123` produit toujours cette touche, et un tap sur une lettre produit toujours une lettre, même tout près de l'espace. Le décodage probabiliste ne départage que des lettres. Une faute « lettre au lieu d'espace » relève de la correction à la validation (§10.4), pas du décodeur.
- **Noyau garanti** : un tap dans la moitié centrale (en largeur et en hauteur) d'une lettre affichée produit cette lettre, quel que soit `λ`. Avec le mélange de gaussiennes, le centre *affiché* d'une lettre atténuée peut être à 0,5 u de son centre de repos en mode Élastique, et la formule seule ne garantit plus le §5.3 (« un tap franchement au centre d'une touche atténuée doit produire cette lettre ») ; le noyau le garantit dans tous les modes et rend le clavier prévisible (§2.5). Le modèle de langue n'agit qu'en périphérie des touches.
- `P(c | p)` est remplacé par `max(r(c), 0,05)` : même ordre des scores, et une lettre de poids nul reste décodable hors du noyau.

**Animation et gel.** Interpolation linéaire après une courbe `1 − (1 − t)²` ; toute image intermédiaire entre deux dispositions valides est valide (les centres dépendent linéairement des largeurs). L'animation est gelée, image comprise, tant qu'un pointeur est posé, et reprend au relâchement du dernier. En saisie rapide (intervalle < 120 ms), la disposition attend 120 ms sans frappe.

**Valeurs choisies** (non fixées par la spec, à recalibrer par l'analyse de corpus) : `adapt.gain` 0,4 ; `adapt.spaceGain` 0,6 u ; plafond du Calme renforcé 0,15 ; libellé minimal 0,7 ; intensités d'opacité 0,5 / 0,8 / 1 et de libellé 0 / 0,4 / 1 (Calme / Calme renforcé / Élastique) ; intensité après correction 0,5 ; voisinage de correction 1,5 u, σ 1,0 u, poids de suppression et d'insertion 0,3, 96 candidats ; décodeur `σ` 0,35 largeur de touche, plancher d'a priori 0,05, noyau 0,5 ; courbe ease-out d'exposant 2.

### Mesures

Programme `AdaptationBenchmark.kt`, lexique français réel (`tools/build/lexicons/fr.nglx`, 454 057 clés), AZERTY, 81 097 frappes issues de 20 000 mots tirés selon leur fréquence, puis 20 000 préfixes avec une faute de touche voisine (10 601 inconnus du lexique). Poste de développement Windows 11, JDK 25 (HotSpot).

| Mesure (µs) | moyenne | médiane | p99 | p99,9 |
|---|---|---|---|---|
| Poids, préfixes corrects | 2,0 | 1,8 | 4,0 | 8,4 |
| Solveur | 0,44 | 0,40 | 0,60 | 1,9 |
| Décodage | 0,64 | 0,60 | 1,0 | 3,0 |
| **Total poids + solveur + décodage**, préfixes corrects | 3,1 | 2,9 | 5,5 | 12 |
| **Total**, préfixes avec faute (correction) | 75 | 76 | 259 | 453 |

Mêmes ordres de grandeur en mode Élastique. Les maxima isolés de 2 ms correspondent à des pauses du ramasse-miettes ou du compilateur JIT (cf. entrée précédente). Le budget de 1 ms est tenu avec une marge d'environ 180× au p99 sur les préfixes corrects et de 4× sur les préfixes à corriger ; ces mesures restent à refaire sur un téléphone de milieu de gamme.

Indication de calibrage : des taps tirés uniformément dans la touche visée sont décodés sur cette lettre dans 95,8 % des cas en Calme renforcé et 92,9 % en Élastique ; les autres sont attirés hors du noyau par une voisine plus probable. `λ`, `σ` et le noyau sont à recalibrer avec des données de frappe réelles.

### Alternatives écartées

- **Mise à l'échelle uniforme de l'écart au repos** (plus grand `t ≤ 1` tel que `repos + t · (cible − repos)` respecte le plafond) : exacte et simple, mais une seule touche contrainte écrase l'adaptation de toute la rangée.
- **Projection par moindres carrés** (programme quadratique, ou projections alternées) : optimale mais itérative, au coût et à la précision variables ; la méthode par intervalles admissibles est exacte, déterministe et en O(n).
- **Formule de décodage seule, sans noyau** : ne garantit pas le §5.3 quand le centre affiché s'écarte du centre de repos ; il faudrait `σ` très petit ou `λ` faible, au détriment de la correction en périphérie.
- **Laisser le décodeur convertir une lettre en espace (ou l'inverse)** près des frontières : imprévisible, et l'espace valide un mot (§5.5) ; une erreur coûterait cher.
- **Transposition dans la correction du préfixe** : relève de la distance 2 (§10.4), à la validation du mot.

---

## 2026-11-19 — Cœur adaptatif dans l'IME : lexiques embarqués, mot en cours, taille minimale des touches

### Contexte

Fin du périmètre M1 : l'IME charge les lexiques, suit le mot en cours, adapte la disposition affichée et décode les taps avec `TapDecoder`. Le §13 impose des zones de tap d'au moins 32 × 32 dp après adaptation (hors mode Élastique) ; or le solveur ne bornait les largeurs que par rapport au repos (`adapt.minWidth` = 0,6 u).

### Décision

**Lexiques.** `fr.nglx` et `en.nglx`, produits par `:tools:buildLexicons`, sont des assets non compressés (`noCompress`) projetés en mémoire (`AssetFileDescriptor` + `FileChannel.map`) en arrière-plan par `LexiconLoader` ; tant que le chargement n'est pas terminé, ou s'il échoue, le clavier est neutre (repos, `λ = 0`). Une seule langue est active (M1), choisie d'après le sous-type de méthode de saisie courant, puis la locale système, puis l'anglais (`LexiconLanguage`). Côté Gradle, `tools` expose `build/lexicons` par une configuration sortante (`lexiconElements`, attribut d'usage `nextglyph-lexicons`) et `ime` la consomme par une configuration résolvable ; la tâche `copy<Variante>Lexicons` alimente les assets, donc `:ime:assemble*`, `lint*` et `build` construisent les lexiques sans copie manuelle (compatible cache de configuration). Modification de `tools/build.gradle.kts` indispensable : `buildLexicons` ne déclarait ni entrées ni sorties (« toujours exécutée ») et n'exposait rien ; elle déclare maintenant ses entrées (listes de mots, corpus de test) et sa sortie, si bien qu'un second assemblage la trouve à jour. `fetchData` et `buildWordLists` restent inchangées.

**Mot en cours.** `WordPrefix.of(textBeforeCursor, selectionLength, language)` (engine, pur) : dernière suite de lettres avant le curseur, apostrophe et trait d'union entre lettres compris, normalisée par `TextNormalizer`. Une élision française (`l'`, `qu'`...) est un mot à part entière (§5.8, comme dans le découpage des lexiques) : le préfixe repart de vide. Chiffre, caractère hors de l'alphabet du lexique, plus de 64 caractères ou texte indisponible : `null`, clavier neutre. Une sélection donne le préfixe vide (la frappe suivante la remplace). L'IME relit le texte (66 caractères) après chaque frappe et à chaque `onUpdateSelection` ; `AdaptiveKeyboard.onPrefix` ignore un préfixe inchangé, si bien que les deux appels ne comptent qu'une frappe. Pas de lecture du texte, ni d'adaptation, dans les champs mot de passe, e-mail, adresse web, numériques, téléphone et date/heure (`AdaptationPolicy`, §2.8, §12).

**Rendu et accessibilité.** `AdaptiveKeyboard` (engine) assemble poids, solveur, `AdaptiveLayoutState` et décodeur ; `KeyboardView` lui transmet les pointeurs réels et l'horloge (`SystemClock.uptimeMillis`), lit `ANIMATOR_DURATION_SCALE` et dessine l'image courante sans allocation (`postInvalidateOnAnimation` pendant l'animation, `postInvalidateDelayed` jusqu'à l'échéance d'une mise à jour différée, aucun redessin pendant le gel). Mode par défaut : Calme renforcé. Avec TalkBack (exploration tactile), disposition au repos et décodage purement spatial. L'opacité du libellé ne descend pas sous 0,55 (`KeyStyle`) : à l'opacité de la touche seule (0,30 en Élastique, 0,44 en Calme renforcé pour une lettre de poids nul), le contraste clair tombe sous 3:1 ; avec ce plancher il reste supérieur à 3:1 sur les deux thèmes, ce que `KeyStyleTest` calcule à partir des couleurs des ressources.

**Taille minimale des touches (§13).** Mesure sur AZERTY et QWERTY, 300 000 préfixes réels (FR et EN, lexiques de production) et 20 000 jeux de poids aléatoires, avant correction :

| Largeur de l'écran | Lettre de la rangée 3 au repos | Plus petite lettre après adaptation (Calme renforcé, comme Élastique) |
|---|---|---|
| 360 dp | 30,6 dp | 18,4 dp (rangée 3) ; 21,6 dp (rangées 1 et 2) ; 20,5 dp (rangée 2 QWERTY) |
| 411 dp | 34,9 dp | 21,0 dp (rangée 3) ; 24,7 dp (rangées 1 et 2) ; 23,4 dp (rangée 2 QWERTY) |

La contrainte de 32 dp était donc violée, à l'écran de 360 dp déjà au repos pour la rangée 3, et après adaptation partout, y compris en Calme renforcé (le plafond de déplacement du centre limite le décalage, pas la largeur). Solution retenue : **largeur minimale en dp dans le solveur**. `AdaptationConfig.minKeyWidthDp` (32) et `LayoutSolver.keyboardWidthDp` (renseignée par la vue) donnent un plancher `min(repos, 32 dp)` aux lettres, en plus de `minWidth × repos` ; la disposition au repos reste admissible, donc les garanties du solveur (topologie, rangées de 10 u, plafond de déplacement) sont inchangées. Le mode Élastique, explicitement choisi, en est exempté (§13). Après correction : 32 dp au minimum pour les lettres des rangées 1 et 2, aux deux largeurs ; rangée 3 : 32 dp à 411 dp, et à 360 dp la largeur de repos (30,6 dp) qu'aucune adaptation ne réduit. Vérifié par `MinimumKeyWidthTest`.

Reste ouvert : au repos, la rangée 3 fait 30,6 dp à 360 dp (0,85 u) ; corrigé par l'entrée « Rangée 3 à 0,9 u » ci-dessous.

### Alternatives écartées

- **Plancher exprimé en unités relatives seulement** (relever `adapt.minWidth` à 0,9) : supprime presque toute l'adaptation de largeur, et reste insuffisant sur un écran étroit.
- **Plancher appliqué aussi en mode Élastique** : contredit le §13 (« sauf mode élastique explicitement choisi »).
- **Copie manuelle des lexiques dans `ime/src/main/assets`** : fichiers de plusieurs Mo dans git ou étape à la main, non reproductible.
- **Lexiques compressés dans l'APK puis copiés au démarrage** : lecture complète à chaque installation, `mmap` direct impossible.
- **Calcul du préfixe par état tenu dans l'IME** (ajout et retrait de lettres) : se désynchronise à chaque déplacement du curseur ou édition par l'application ; relire le texte avant le curseur est plus robuste et reste sous le budget.

## 2026-11-19 — Rangée 3 à 0,9 u (taille minimale de 32 dp, §13)

**Contexte.** Au repos, les lettres de la rangée 3 (0,85 u) mesurent 30,6 dp à 360 dp, soit 1,4 dp sous le minimum de 32 dp du §13 ; aucune adaptation ne pouvait y remédier.

**Décision.** Les lettres de la rangée 3 passent à 0,9 u (32,4 dp à 360 dp ; 36,9 dp à 411 dp). L'espace absorbe la différence : 1,6 u en AZERTY (`?123` 1 + 6 × 0,9 + espace 1,6 + `↵` 1 + `⌫` 1 = 10 u) et 1,7 u en QWERTY (`?123` 1 + 7 × 0,9 + espace 1,7 + `⌫` 1 = 10 u ; la rangée 2 QWERTY ne change pas). L'espace continue de grandir avec P(fin) (§5.2). Mis à jour : §5.1 et récapitulatif, `KeyboardLayouts`, prototype, géométrie de l'analyse M0 (`tools`, sans relancer l'analyse complète : l'adjacence ne change pas pour l'essentiel, les chiffres du rapport restent indicatifs). `MinimumKeyWidthTest` exige désormais 32 dp au repos et après adaptation en Calme renforcé pour toutes les lettres, à 360 et 411 dp, en AZERTY et QWERTY.

### Alternatives écartées

- **Rangée 3 à 0,85 u avec exception au §13** : affaiblit une contrainte d'accessibilité pour 1,4 dp.
- **`↵` déplacée dans la barre de suggestions** : retire une touche essentielle de la zone de frappe et charge la barre.

## 2026-11-19 — Édition de texte : espace automatique, typographie, majuscules (M2, moteur)

### Contexte

Le §5.6 et le §5.7 décrivent la ponctuation, la typographie française, le double espace et les majuscules sans fixer plusieurs cas : espace tapée par l'utilisateur, `«`, texte après le curseur, signes consécutifs, début de champ, abréviations.

### Décision

Package `nextglyph.engine.edit` (pur, sans Android) : `TextEditor` (`onWordCommitted`, `onPunctuation`, `onSpace`) reçoit un `EditContext` (texte avant et après le curseur, profil, langue de la phrase, mode de majuscules, état de shift, `EditState`) et renvoie un `EditResult` (opérations, nouvel état, état de shift). Les opérations sont `EditOperation.DeleteBeforeCursor(count)` et `EditOperation.InsertText(text)` (`nextglyph.engine.input`), appliquées dans un `beginBatchEdit`. `AutoCapitalization` (pure) calcule la majuscule ; réglages et constantes dans `EditConfig` (immuable).

- **Vérification du texte réel** : l'espace automatique n'est supprimée que si `textBefore` se termine bien par une espace ordinaire ; l'état seul ne suffit jamais. L'IME remet l'état à `INITIAL` après toute autre frappe.
- **Espace tapée** (`SpaceOrigin.TYPED`) : jamais remplacée par un signe (choix de l'utilisateur) ; elle sert au double espace.
- **Espace automatique** : seulement en fin de texte ; ni après `'`, `«`, élision ou trait d'union final ; jamais dans les profils sans typographie.
- **`«`** garde l'espace qui le précède et est suivi d'une fine insécable ; `»` remplace l'espace automatique et prend une fine insécable avant.
- **Insécables** : pas en début de champ ni de ligne, pas derrière une espace existante, pas après `. , ; : ! ? …` (`?!` reste collé), sauf `»`.
- **Double espace** : espace ordinaire (automatique ou tapée) précédée d'une lettre, d'un chiffre ou d'un guillemet ou parenthèse fermant, hors champ à profil sans typographie ; donne `. `. La majuscule suivante respecte le champ : sans `CAP_SENTENCES`, aucune majuscule forcée.
- **Majuscules** : début de ligne compte comme début de phrase ; abréviations en liste courte et configurable (voir §5.7) ; un état manuel (une lettre ou verrouillé) l'emporte sur l'automatique ; plusieurs drapeaux `CAP_*` : l'application passe le plus fort.
- **Apostrophe** insérée : U+0027, comme dans les lexiques.

### Alternatives écartées

- **Remplacer aussi l'espace tapée par un signe** : surprenant pour qui a tapé l'espace volontairement.
- **Espace automatique au milieu du texte** : on ne peut pas deviner si elle est voulue.
- **Forcer la majuscule après double espace même sans `CAP_SENTENCES`** : contredit le champ (identifiant, code).

---

## 2026-11-19 — Prédiction, validation par espace et bilinguisme dans le moteur (M2)

### Contexte

M2 porte dans le moteur (`nextglyph.engine.predict`, Kotlin pur) ce que l'analyse M0 avait simulé dans `tools` : candidats de la validation par espace avec correction pondérée par l'adjacence (§5.5, §10.4), mélange bilingue et score de langue (§10.6), plus ce que M0 ne mesurait pas : élisions, apostrophes et traits d'union, restitution des accents et de la casse (§5.7, §5.8), annulation, apprentissage du refus, barre de suggestions (§5.4). L'IME appliquera les décisions via `InputConnection` ; la ponctuation et la typographie (`nextglyph.engine.edit`) sont traitées par une autre tâche.

### Décision

**API pure.** `Predictor` prend l'état (texte avant le curseur, `LanguageState`, `PredictionSettings`) et renvoie une `Prediction` (cas de l'espace, texte inséré, libellé de l'espace, candidats, barre) ; `commitSpace`, `commitBeforePunctuation`, `pickSuggestion` et `undo` renvoient des modifications abstraites (`TextEdit` : `DeleteBefore(n)`, `Insert(texte)`, drapeau « se termine par une espace automatique »), définies dans `nextglyph.engine.input` pour que `edit` produise les mêmes et que les deux se composent (`TextEdit.plus`). `LanguageState` est une valeur immuable (fenêtre, verrouillage, langue de la phrase) ; seule la mémoire des refus (`RejectionStore`, en mémoire, interface prévue pour la persistance) a un état. Constantes dans `PredictionConfig` (immuable). Un cache LRU facultatif des candidats par texte tapé sert aux simulations.

**Ensemble de lexiques (`LexiconSet`, package `lexicon`).** Plusieurs lexiques d'une même langue fusionnés à la lecture, sans copie. **Les fréquences d'une même forme s'additionnent**, comme les masses des préfixes : c'est la seule règle cohérente avec `distribution` (les masses des nœuds sont des sommes de fréquences). Les membres partagent donc une même échelle, et un fichier de couverture ne recopie pas les comptes du fichier de fréquences. `completions` est exacte quand chaque forme n'appartient qu'à un membre (fichiers découpés par source) ; sinon une forme répartie entre membres sans figurer dans les meilleures d'aucun peut manquer (la fréquence des formes renvoyées reste exacte). Ouvre la voie au découpage de `fr.nglx` par licence (Lexique / Dicollecte), au dictionnaire personnel et aux contacts.

**Candidats.** Méthode et poids de M0 sans changement (distance 1, y compris sur un préfixe connu qui n'est pas un mot ; 6 formes par préfixe ; substitution voisine 0,01, autre 0,0005, omission, lettre en trop, inversion 0,002, apostrophe ou trait d'union omis 0,5), sur l'adjacence calculée à partir de la disposition du moteur (`KeyAdjacency`, 1,5 u). Ajout : **élisions françaises omises** (`lecole` → `l'école`), absentes des clés du lexique puisque l'élision y est un mot à part (§5.8) : candidat `e'w` de score `0,5 × f(e') / masse des initiales voyelles ou h × f(w)` (probabilité de l'élision devant un mot qui l'admet, multipliée par le coût d'une apostrophe omise) ; si le mot élidé est complet, lui seul est candidat (`lami` → `l'ami`, pas `l'amis`).

**Coût.** Pour tenir 2 ms par frappe en bilingue : `Lexicon.prefixMass` (masse d'un préfixe sans lire ses enfants, pour tester les éditions) et arrêt anticipé de l'exploration des préfixes candidats, triés par la borne `poids × masse` de leurs mots (exact).

**Validation.** Les trois cas du §5.5, `minProb` selon la prudence (0,80 / 0,70 / 0,60), `minRatio` 2. Paires ambiguës : un mot d'au moins une langue active relève du cas 1, donc `its`, `well`, `a`, `ou`, et en bilingue `dont` (mot français) ne sont jamais remplacés ; la variante (`it's`, `we'll`, `à`, `où`, `don't`, ainsi que l'élision cachée : `jaime` → `j'aime`) reste dans la barre. Désactivation : profils mot de passe, e-mail, URL, numériques, `NO_SUGGESTIONS`, réglage utilisateur ; incognito et mot de passe n'écrivent aucun compteur de refus.

**Accents et casse.** Restitution « sans ambiguïté » précisée : une orthographe représente au moins **95 %** des occurrences de la clé dans chaque lexique actif qui la contient, et ces lexiques s'accordent. Sans ce seuil, les variantes rares des sources (`écolé` 3 contre `école` 20 593, `fenêtré` 1) bloquaient la restitution de la plupart des mots. L'accord entre lexiques réalise la règle du §10.6 (`resume` anglais bloque `résumé`, mais `café` est restitué : le lexique anglais l'accentue aussi). Casse : celle de la forme la plus fréquente de l'orthographe retenue, dans le lexique de la langue de la phrase (`i` → `I` en anglais seulement, `paris` reste en minuscules), sauf casse invraisemblable des sources (`daV`) ; puis la casse tapée (initiale, tout en majuscules).

**Barre.** Au centre le mot que l'espace insérera, surligné s'il diffère du texte tapé ; à gauche le texte tapé quand il serait remplacé (pour le garder) ; puis variantes et candidats. Le libellé de l'espace est le texte inséré quand il diffère du texte tapé (correction, mais aussi accent ou majuscule restitués), rien sinon.

**Bilinguisme.** Score de M0 (fenêtre de 4 mots, indice par fréquence relative, `π0` = 0,75 pour la langue préférée). Mélange des candidats `P(w) = Σ π_L score_L(w) / Σ π_L total_L` ; distribution mélangée pour l'adaptation renormalisée sur les langues où le préfixe est connu. Langue de la phrase : langue dominante du score restreint aux mots validés depuis la dernière ponctuation finale, avec pour a priori le score au début de la phrase. Les élisions sont retirées du mot en cours dès que le français a un poids non nul.

### Mesures

Détail dans `docs/analysis/M2-engine.md` (`./gradlew :tools:analyzeEngine`, échantillon déterministe de 5 % du corpus de test).

- Fausses validations, réglage Normal, 0 / 2 / 5 % de fautes : FR 0,66 / 1,10 / 2,17 %, EN 0,90 / 1,08 / 1,37 % ; pire cas toutes prudences 2,76 % (FR, 5 %, Audacieuse). Référence M0 rejouée sur le même échantillon : FR 0,63 / 1,08 / 2,14 %, EN identique ; l'écart français (≤ 0,04 point) vient des candidats d'élision.
- Corpus mixte, Normal : 0,36 % (sans faute) et 0,69 % (2 %) de fausses validations, contre 0,34 et 0,62 % avec la langue connue ; langue de la phrase correcte pour 96,7 % des mots.
- Séparateurs omis (FR) : 68,6 % des élisions restituées, 2,1 % fausses ; accents (FR seul) : 58,6 % restitués, 0,23 % faux.
- Coût de `predict` par frappe (JVM de bureau) : bilingue, moyenne 0,31 à 0,42 ms, p99 1,3 ms, p99,9 < 2 ms ; une langue : p99 < 0,9 ms.

### Alternatives écartées

- **Maximum des fréquences** entre membres d'un `LexiconSet` : incohérent avec les masses des nœuds.
- **Restitution des accents seulement si une unique orthographe existe** (lecture littérale) : bloque les mots dont les sources contiennent une variante rare (moins de la moitié des mots accentués restitués sur le corpus de test).
- **Candidats d'élision sans le facteur `f(e') / masse des initiales`** : une élision rare (`lorsqu'`) pèserait autant que `l'`.
- **Élision complétée même quand le mot élidé est complet** (`dautre` → `d'autres`) : même travers que la complétion d'un mot tapé en entier, écarté par le cas 1.
- **Distance 2 sur le mot complet** (§10.4) : non nécessaire pour l'objectif de 3 %, coûteuse ; reportée.
- **Annulation après ponctuation** : l'annulation reste réservée au ⌫ immédiatement après l'espace ; après un signe, le ⌫ efface le signe.

---

## 2026-11-19 — M3 (moteur) : profils de saisie, dispositions spécialisées, séparateur décimal

**Contexte.** Le §4 ordonne les profils, le §7.1 et le §8 décrivent les dispositions, sans fixer tous les détails de géométrie ni de résolution.

**Décision.**

- **Résolution** (`nextglyph.engine.profile.InputProfileResolver`, pure et totale). Les constantes Android sont recopiées dans `AndroidInputConstants` (valeurs vérifiées une à une, exhaustivité vérifiée par réflexion). Seule `TYPE_CLASS_TEXT` lit variations et drapeaux de texte ; `TYPE_NULL` et les classes inconnues donnent le texte ordinaire ; les drapeaux d'une classe n'ont aucun effet dans les autres (combinaisons contradictoires couvertes par un balayage de 16 classes × 256 variations × 5 jeux de drapeaux × incognito). `privateImeOptions` est accepté et ignoré (aucune option privée en V1).
- **`InputProfile`** encode les tableaux du §7.2, §8, §9 : pavés et mot de passe = pas d'adaptation, de suggestions, de lecture du texte, d'apprentissage, de majuscules ni de typographie, `λ = 0`, pas d'aperçu ; e-mail et URL = adaptation et lecture actives (§9.1), mais ni suggestions de mots (barre de raccourcis à la place), ni majuscules, ni typographie ; texte et nom de personne = tout actif (suggestions coupées par `NO_SUGGESTIONS`, majuscules selon `CAP_*`). L'incognito se lit partout et force `learning = false`. Précédence des `CAP_*` : caractères, mots, phrases. L'apprentissage reste actif pour e-mail et URL hors incognito (modificateur « tous profils texte »). L'IME actuel ne lit pas le texte ni n'adapte en e-mail/URL (`AdaptationPolicy`) : choix provisoire de l'IME ; le profil suit le §9.1 (lexique des domaines à venir).
- **Dispositions** (`SpecialLayouts`, `ProfileLayouts`). `KeyKind` gagne `CHARACTER` (chiffre, symbole), `SHIFT`, `LETTERS` (`ABC`), `DECIMAL` (texte décidé par la politique) et `EMPTY` (emplacement vide, position fixe) ; `KeyboardLayout` gagne un `role` (`LayoutRole`, `TEXT` par défaut) pour distinguer lettres, symboles, mot de passe et pavés, sans toucher à `LayoutKind` (choix AZERTY/QWERTY de l'utilisateur, sans objet pour les pavés). Les chiffres et symboles ne sont pas des `LETTER`, pour rester hors du poids des lettres, du solveur et du décodeur. Géométrie : mot de passe en 10 u par rangée (rangée 4 QWERTY : retrait 0,5 u et lettres de 19/18 u) ; pavés numérique, PIN et date/heure en 4 colonnes de 2,5 u ; téléphone en 5 colonnes de 2 u (le §8.2 énumère cinq touches de plus que ne porte une colonne de 4 rangées, d'où deux colonnes) ; touches de pavé de 44 dp (`KeyboardMetrics.PAD_ROW_HEIGHT_DP`). Aucune touche réelle sous 32 dp à 360 dp (la plus étroite : 0,9 u = 32,4 dp, rangée 3 de la couche `?123`).
- **Couche `?123` du texte** : elle n'existait sur aucune branche (`origin/main`, `origin/engine/predict`, `origin/engine/edit`). Ajoutée en 3 rangées de 10 u (§5.1) ; `*`, `"`, `;`, `=`, `[` `]` n'y figurent pas en V1 (disponibles dans la disposition classique). Couche `?123` du mot de passe ajoutée aussi (§7.1).
- **Séparateur décimal** (`DecimalSeparatorPolicy`, §8.1) : essai de `,` puis repli sur `.`, mémoire volatile bornée (256 champs, LRU) par (paquet, id). Le refus se lit à `getTextBeforeCursor` avant/après ; on n'apprend pas quand le nombre en cours a déjà un séparateur (le refus peut venir du second séparateur), ni sans accès au texte.
- **`KeyDispatcher`** : `CHARACTER` insère son libellé ; `SHIFT`, `LETTERS`, `DECIMAL`, `EMPTY` n'ont pas d'effet direct (gérés par l'appelant). L'IME n'est pas modifié dans cette tâche.

### Alternatives écartées

- **Chiffres et symboles en `KeyKind.LETTER`** : les poids, le solveur et le décodeur les traiteraient comme des lettres du lexique.
- **Valeurs `LayoutKind` supplémentaires pour chaque pavé** : mélange le choix de l'utilisateur et le rôle de la disposition.
- **Pavé téléphone à 4 colonnes** : ne porte pas `+ , ;`, `⌫` et `↵` sans perdre la position fixe des chiffres.
- **Conclure au refus du séparateur sans regarder le nombre en cours** : mémoriserait `.` à tort dès qu'un second séparateur est refusé.

---

## 2026-11-19 — Français séparé par licence ; saisie complète de M2 dans l'IME

### Contexte

`fr.nglx` mêlait Lexique 4.10 (CC BY-SA 4.0) et Dicollecte (MPL-2.0), deux licences incompatibles dans un même fichier (`docs/PROGRESS.md`, problèmes ouverts). Les packages `predict` et `edit` existaient dans le moteur, mais l'IME n'insérait encore que des lettres.

### Décision

**Un fichier par licence.** `:tools:buildWordLists` écrit en plus `fr-lexique.tsv` (toutes les orthographes de Lexique, en minuscules, fréquence × 100) et `fr-dicollecte.tsv` (toutes les formes de Dicollecte, casse comprise, au plancher 1) ; `:tools:buildLexicons` en fait `fr-lexique.nglx` (2,03 Mo) et `fr-dicollecte.nglx` (6,07 Mo), soit 7,73 Mio pour le français, dans le budget de 8 Mio par langue (vérifié sur la somme des fichiers d'une langue). Aucun fichier ne contient de données de l'autre source. `LexiconLanguage.files` décrit les fichiers de chaque langue ; `LexiconLanguage.assemble` les fusionne en un `LexiconSet`.

**Membre sans casse.** Lexique ne distingue pas la casse : ses formes sont des orthographes. À la fusion, la fréquence d'une orthographe `s` d'un membre déclaré sans casse va à la forme `s` des autres membres si elle existe, sinon à chacune de leurs variantes de casse, sinon reste à `s` : c'est exactement la règle de l'ancienne liste unique (`paris` porte la fréquence, `Paris` le plancher ; `Marseille` la porte faute de `marseille`). Les masses des préfixes ne dépendent pas de la casse et restent des sommes. `LexiconSet.completions` renvoie désormais toutes les formes fusionnées des clés vues (une forme transférée n'est la meilleure d'aucun membre). Seul écart avec l'ancienne liste : une forme présente dans les deux sources compte le plancher (1, soit 0,01 occurrence par million) en plus. Vérification par `:tools:analyzeEngine` : voir « Mesures ».

**Session de saisie dans le moteur** (`nextglyph.engine.session`, pur, testé avec un éditeur simulé) : `InputSession` reçoit les événements (touche, lettre accentuée, caractère, espace, ⌫, Entrée, case de barre, menu de langue, `⇪`, `onUpdateSelection`) et pilote un `SessionTarget` (interface au-dessus d'`InputConnection`). L'IME (`InputConnectionTarget`, `KeyboardView`, service) ne fait que câbler.

- **Composition** : le mot en cours est en `setComposingText` ; toute validation passe par `finishComposingText` puis les opérations de `TextEdit` (`deleteSurroundingText`, `commitText`), chaque événement dans un seul `beginBatchEdit`/`endBatchEdit`. Après ⌫ ou annulation, le mot qui précède le curseur est remis en composition (`setComposingRegion`).
- **Sélection** : la session tient la position attendue du curseur après chacune de ses modifications (file des positions en attente, les mises à jour pouvant arriver en retard) ; une mise à jour qui n'en fait pas partie est un déplacement externe : composition validée telle quelle, annulation et espace automatique oubliées. Position inconnue (champ sans `initialSelStart`) : toute mise à jour est acceptée.
- **Validation** : espace → `Predictor.commitSpace` ; si le mot inséré finit par une apostrophe ou un trait d'union, pas d'espace (§5.8). Signe de la barre ou de la couche `?123` pendant un mot → `commitBeforePunctuation` puis `TextEditor.onPunctuation` (typographie selon la langue de la phrase) ; `'` et `-` à l'intérieur d'un mot restent dans la composition ; chiffres insérés tels quels ; autres symboles : le mot est validé d'abord. Une espace insérée devant du texte est mémorisée comme tapée (pas de remplacement par un signe).
- **Espace absorbée** (évolution du §5.6) : après l'espace automatique d'un signe (`va ? `), une espace tapée ne double pas l'espace (une fois). Sans cela, l'habitude « signe puis espace » produisait deux espaces.
- **Barre** : 3 cases (centre : le mot que l'espace insérera) ; ponctuation `, . ? ! : … '` quand le texte finit par l'espace automatique et qu'aucun mot n'est en cours ; raccourcis permanents en e-mail et URL. Libellé de l'espace `␣ mot`, indicateur `FR`/`EN` (`[FR]` si verrouillée).
- **Profils** : `InputProfileResolver` (M3, moteur) choisit le comportement ; `SessionField` le traduit. Mot de passe et pavés : aucune lecture du texte (sauf les deux caractères du ⌫, comme en M1), chaque touche insérée telle quelle, disposition au repos. E-mail, URL : raccourcis, ni composition, ni majuscule, ni espace automatique, disposition au repos (pas encore de lexique des domaines). `NO_SUGGESTIONS` : ni barre ni validation, adaptation conservée. Incognito ou mot de passe : aucun refus mémorisé.
- **Majuscules** : automatiques par `AutoCapitalization` sur le texte lu, manuelles par glissé vers le haut sur une lettre (seuil 0,6 rangée), verrouillées par appui long sur `ABC` (la couche `?123` livrée par M3 n'a pas de touche `⇪`).
- **Menus d'appui long** (`KeyPopups`) : accents (`a e i o u y c`), ponctuation rapide sur `?123`, langues sur l'espace (verrouiller FR / EN, Auto), symboles voisins sur la couche `?123` (pour les caractères absents de ses 3 rangées), `⇪` sur `ABC`. Choix en glissant puis en levant le doigt.
- **Adaptation** : `AdaptiveKeyboard.setSource` accepte n'importe quelle `DistributionSource` ; l'IME lui donne `Predictor.distribution` (mélange bilingue, §10.6), réinstallée à chaque nouvel état de langue.

### Alternatives écartées

- **`fr-dicollecte` réduit aux formes absentes de Lexique** : plus petit, mais le choix des formes dépendrait des données de Lexique, et la casse de Dicollecte serait perdue pour les mots communs.
- **Casse recopiée de Dicollecte dans `fr-lexique`** : met des données MPL dans le fichier CC BY-SA.
- **Logique de session dans l'IME** : non testable sur la JVM ; contraire à la règle « l'IME ne fait que câbler ».
- **Deux espaces après `?` puis espace** (comportement littéral du §5.6) : surprenant pour qui tape l'espace par habitude.

---

## 2026-11-19 — Apprentissage local et contacts dans le moteur (M4)

### Contexte

M4 apporte au moteur (Kotlin pur) ce qui s'apprend : dictionnaire personnel (§10.5), mémoire des refus persistante (§5.5), modèle spatial personnalisé (§5.3), noms des contacts (§6), persistance, export et effacement (§12, §14). L'IME fournit les flux et la liste de noms ; aucune API Android dans le moteur.

### Décision

**Dictionnaire personnel (`nextglyph.engine.learn.PersonalDictionary`).** Un mot inconnu validé tel quel (cas 3 du §5.5) est mis en attente ; la `learn.minOccurrences`-ième validation (2) le promeut ; l'annulation d'une validation (`discard`) oublie le mot en attente ; `remove` le supprime (il peut être réappris). Rattachement à la langue dominante estimée au moment de la validation ; un mot n'enrichit que le lexique de sa langue. Plafonds : 2 000 mots promus (éviction du moins récemment utilisé : l'usage, par validation ou importation, rafraîchit un mot) et 500 mots en attente (éviction du moins récemment vu), 3 formes d'affichage par mot. Mots acceptés : 2 à 32 caractères, lettres, apostrophes et traits d'union, clé dans l'alphabet des lexiques ; une initiale majuscule due au début de phrase est ramenée en minuscules (la majuscule vient de la phrase, pas du mot). Politique d'apprentissage unique (`LearningPolicy`) : jamais en incognito, mot de passe, code PIN, e-mail, URL, champ numérique, ni avec `NO_SUGGESTIONS` pour les mots ; le modèle spatial apprend en texte, nom, e-mail et URL (statistiques par touche, sans texte).

**Intégration dans la prédiction : un `Lexicon` binaire reconstruit, pas une source parallèle.** Les mots promus sont construits par `LexiconBuilder` en un lexique par langue, ajouté au `LexiconSet` de cette langue (`PersonalDictionary.sets(base)`). Un lexique binaire immuable convient : le dictionnaire change rarement (une promotion par mot appris ; la reconstruction de 2 000 mots est mesurée sous la seconde par un test), et tout le reste (distribution, complétions, correction, restitution de la casse) fonctionne sans une ligne de plus dans le prédicteur. L'IME rappelle `sets` quand `lexiconRevision` change puis recrée le `Predictor` (bon marché ; le cache de candidats repart à vide, ce qui est voulu). Fréquence d'un mot : `baseShare` (1e-5) fois la masse du lexique de la langue, fois `min(4, 1 + ln validations)`. Les fréquences s'additionnant (décision du `LexiconSet`), un mot appris puis ajouté plus tard au lexique principal ne pose pas de conflit. Sans mot promu, `sets` renvoie ses arguments : comportement strictement inchangé (testé par identité et par équivalence des prédictions).

**Mémoire des refus (`PersistentRejectionStore`).** Même sémantique que `InMemoryRejectionStore`, plafonnée (2 000 paires, éviction de la moins récemment refusée, compteur plafonné à 1 000).

**Modèle spatial (`SpatialModel`, interface `adapt.TapSpatialModel`).** Estimation en ligne, par lettre, de la moyenne et de la variance du décalage de la frappe par rapport au centre de la touche au repos, en fractions de la largeur de la touche et de la hauteur de rangée (indépendant de l'écran, de la rotation et de l'adaptation). Les frappes sont mises en attente (`stage`) et intégrées à la validation du mot (`confirm`) ; une lettre effacée (`discardLast`) ou un mot annulé (`discardStaged`) les écarte. Moyenne et variance à pondération exponentielle (poids `1/min(n, 300)`), frappes hors du rectangle de leur touche ignorées (elles ont probablement été attribuées à cette lettre par le modèle de langue). Valeur exposée = valeur par défaut + (estimation − défaut) × `n / (n + 20)` : le retour vers le défaut est progressif, un modèle vide expose exactement le défaut. Bornes : décalage ≤ 0,25 touche ; facteur de `σ` dans [0,7 ; 1,6], facteur = dispersion mesurée / 0,23 (les frappes retenues étant censurées par la touche, la dispersion est sous-estimée ; la borne basse limite l'effet). `TapDecoder` reçoit le modèle en paramètre optionnel (`TapSpatialModel.NONE` par défaut) : il décale les deux centres de la gaussienne et multiplie `σ` ; le noyau et la nature de la touche ne changent pas. Avec un modèle vide, scores et décisions sont identiques bit à bit (test sur 2 000 taps aléatoires). Les constantes (0,23, 0,7, 1,6, 20, 300, 0,25) sont des valeurs choisies, à calibrer en M5 (`SpatialConfig`).

**Contacts (`nextglyph.engine.contacts`).** `ContactDirectory(contacts, bases)` indexe prénom, nom, deuxième prénom et surnom (en option), noms composés entiers, casse d'un nom propre pour les noms tout en minuscules ou en capitales (deux capitales = initiales, conservées), particules exclues. Poids de base : 1e-5 de la masse du lexique, croissant en `1 + ln n` (plafond 3) avec le nombre de contacts. Bonus de contexte discrétisé : chaque indice du §6.3 (champ nom de personne, début de message, mot déclencheur FR/EN ou nom de contact en majuscule initiale juste avant, majuscule tapée) ajoute un niveau, de 0 à 2, et multiplie le poids par 4^niveau. Un lexique binaire étant immuable, un jeu de lexiques est construit par niveau à la construction (`sets(niveau)`) et l'IME utilise le `Predictor` du niveau courant (trois instances au plus). **Garde-fous** : (1) au niveau 0, un nom qui est aussi un mot du lexique principal pèse au plus 25 % de la fréquence de ce mot, donc le mot courant garde sa forme (`rose` reste `rose`) ; (2) un mot tapé déjà valide n'est jamais remplacé par un autre (cas 1 du §5.5) ; (3) au niveau 0, aucun nom ne peut être inséré par complétion ou correction, ce qui réalise « un nom ne peut être candidat dominant que si le contexte le justifie » : paramètre `Predictor(blockedAutocommit)`, sans effet sur le cas 1 ; le nom reste proposé dans la barre.

**Persistance (`LearnedDataFile`).** Un fichier binaire pour les trois états : `NGLS`, version de fichier (u16), nombre de sections (u8), puis sections `tag, version, longueur u32, charge, CRC32`. Mots, refus et modèle spatial sont écrits du moins récent au plus récent (l'ordre d'éviction se restaure sans horloge). Lecture tolérante : chaque octet altéré ou tronqué est détecté (CRC par section, nombre de sections, octets en trop) ; la lecture s'arrête à la première section illisible en gardant les précédentes ; une section intacte mais invalide (plafonds, valeurs absurdes, doublon) est ignorée ; une version de fichier inconnue ou un en-tête invalide donne un état vide ; une section de tag inconnu est ignorée. Aucune exception : un `LoadResult` porte l'état et la liste des problèmes (sans texte de l'utilisateur). Toute taille lue est bornée par les plafonds avant allocation. Export et import du dictionnaire en TSV UTF-8 (`# Nextglyph dictionnaire personnel v1`, puis `langue<TAB>mot<TAB>utilisations`), import tolérant (lignes invalides comptées et décrites, jamais bloquantes), borné en taille et en lignes.

**Effacement.** `LearnedData.clear()` vide mots promus et en attente, refus, modèle spatial et frappes en attente (§12) ; l'IME réécrit ensuite le fichier.

### Mesure

Le dictionnaire personnel vide ne change rien : `sets` renvoie les lexiques d'origine (identité), et un test rejoue les prédictions d'un clavier après effacement et vérifie qu'elles sont celles du clavier d'origine. `:tools:analyzeEngine` n'a pas été rejoué : il construit son prédicteur sans dictionnaire personnel et ne peut donc voir aucune différence.

### Alternatives écartées

- **Source de candidats parallèle pour le dictionnaire personnel** (table de hachage consultée par le prédicteur) : double le code des complétions, de la correction et de la casse pour un contenu qui change rarement.
- **Apprendre dès la première validation** : un mot mal tapé deviendrait un mot valide ; le seuil de deux validations, la mise en attente et l'annulation filtrent la plupart des fautes.
- **Horloge pour l'éviction** : l'ordre d'insertion d'une `LinkedHashMap` suffit et se persiste sans horodatage.
- **Statistiques spatiales en pixels** : invalides après rotation ou changement d'écran.
- **Bonus de contexte continu** (une constante multiplicative par appel) : exigerait de reconstruire un lexique à chaque frappe ou de modifier le calcul des candidats ; trois niveaux préconstruits suffisent.
- **Interdire tout nom de contact au niveau 0** : priverait la barre de suggestions des noms.
- **Persister les frappes en attente** : elles n'ont de sens que dans le mot en cours.

---

## 2026-11-19 — M3 dans l'IME : profils, dispositions spécialisées, panel de champs de test

### Contexte

Le moteur fournissait depuis M3 (moteur) `InputProfileResolver`, `SpecialLayouts` et `DecimalSeparatorPolicy`, mais l'IME affichait toujours la disposition compacte, et ⌫ lisait deux caractères du champ même dans un mot de passe.

### Décision

- **Clavier du champ** (`nextglyph.engine.session.FieldKeyboard`, pur) : à chaque `onStartInputView`, le profil résolu donne la disposition principale, la couche `?123` (absente des pavés), la hauteur des rangées (44 dp pour les pavés), la barre (profils à disposition compacte seulement) et le menu de `?123`. La vue (`KeyboardView.setKeyboard`) ne reconstruit ses dispositions que si l'identifiant change. Une couche plus courte que la disposition principale (couche `?123` du mot de passe) est alignée en bas, pour que `ABC` tombe à la place de `?123` ; la hauteur du clavier ne change pas d'une couche à l'autre.
- **Mot de passe, code PIN, pavés, disposition classique : aucune lecture du champ.** `InputSession.onBackspace` envoie `KEYCODE_DEL` sans lire le texte (au lieu de lire deux caractères pour effacer un point de code entier) ; aucun autre chemin ne lit le champ dans ces profils (vérifié par un éditeur simulé qui compte les lectures). La session ne retient rien du texte tapé (ni composition, ni prédiction, ni barre).
- **`⇧` explicite** (`InputSession.onShiftKey`) : appui = majuscule simple, second appui dans le délai de double appui du système (`ViewConfiguration.getDoubleTapTimeout`, 300 ms) = verrouillage, appui sur une majuscule active = annulation. La touche est surlignée tant que la majuscule est active, libellée `⇪` quand elle est verrouillée.
- **Séparateur décimal** (`InputSession.onDecimalSeparator`) : `DecimalSeparatorPolicy` avec le séparateur de la locale (ramené à `,` ou `.`) ; c'est la seule lecture du champ dans un pavé. Le curseur est ensuite tenu pour inconnu (le champ a pu filtrer l'insertion). Quand le repli sur `.` est appris, la touche affiche `.` aussitôt. **Constat sur Android 16 (`fr-FR`) : un `EditText` `numberDecimal` refuse la virgule** ; le repli est donc le cas courant des champs natifs, et la mémoire par champ évite de tâtonner à chaque séparateur.
- **Signe moins des pavés** : la touche insère `-` (U+002D). Le libellé `−` (U+2212) du §8.1 était inséré tel quel et refusé par les champs signés d'Android (constaté sur l'émulateur).
- **Échappatoire « Disposition classique »** (§4) : case « Classique » en dernière position du menu de `?123` des profils à disposition compacte ; profil `InputProfileResolver.classic` = disposition et règles du mot de passe, type, incognito et multiligne conservés. Retour par « Adaptative » dans le menu de `?123` de la disposition classique. Le choix est oublié au champ suivant, gardé si le même champ redémarre.
- **Libellé de `↵`** (`EnterKeyLabel`) : un symbole par action d'`imeOptions` (`➤ ⌕ ➔ ⇥ ⇤ ✓`), `↵` sinon. `⇧` et `↵` sont dessinés à la taille des lettres (les flèches étaient illisibles à la taille des touches de fonction).
- **Aperçu agrandi** : l'IME n'a pas encore d'aperçu de touche ; le profil le désactive déjà (`keyPreview = false`) pour le jour où il existera. Rien à couper.
- **Panel « Champs de test »** (§15.3) dans le source set `debug` du module `ime` : activité `nextglyph.ime.debug.FieldTestsActivity` (icône de lancement « Champs de test » en debug), 25 champs, écho du texte exact et de la dernière action. `ManifestTest` lit les manifestes fusionnés des deux variantes et échoue si l'activité apparaît en release.
- **Test instrumenté** `PasswordStorageTest` (AndroidX Test et UI Automator, Apache-2.0, `androidTest` uniquement) : active NextGlyph, tape dans le champ mot de passe du panel par coordonnées (géométrie calculée par le moteur) et compare l'état de `dataDir` avant et après. JUnit 4 n'a pas de `@Nested` : classes imbriquées avec le lanceur `Enclosed`, noms sans espaces (DEX des API < 30). Non ajouté à la CI : un émulateur sur GitHub demande à lui seul plusieurs minutes de démarrage, au-delà du budget de 10 minutes du job ; lancement local décrit dans `docs/FIELD-TESTS.md`.

### Alternatives écartées

- **`deleteSurroundingText(1, 0)` dans le mot de passe** : sans lecture, il couperait une paire de substitution (émoji) ; `KEYCODE_DEL` laisse l'éditeur effacer un caractère entier.
- **Couche `?123` du mot de passe étirée sur six rangées** : touches de plus de 80 dp de haut, sans intérêt ; alignée en haut, `ABC` serait loin de `?123`.
- **Libellé « Disposition classique » en entier** : ne tient pas dans une case du menu (8 cases sur 360 dp) ; « Classique » est réduit si besoin pour tenir.
- **Garder la disposition classique pour tous les champs de l'application** : un champ correctement typé retomberait sur une disposition sans adaptation sans que la personne le demande.
## 2026-11-19 — M4 dans l'IME : apprentissage, contacts, réglages, accessibilité

### Contexte

Le moteur fournissait le dictionnaire personnel, la mémoire des refus persistante, le modèle spatial, les contacts et leur persistance, sans rien de branché dans l'IME : la session utilisait un `InMemoryRejectionStore`, aucun mot n'était appris, l'écran de réglages ne faisait qu'expliquer l'activation, et TalkBack ne voyait qu'une vue opaque.

### Décision

- **Session** (`nextglyph.engine.session`, pur, testé) : `PredictionStack` réunit les prédicteurs (lexiques des langues actives, augmentés des mots promus puis des noms, un prédicteur par niveau de contexte des contacts) ; la session choisit le niveau à chaque prédiction d'après `ContactContext.read` (texte avant le curseur, champ, majuscule tapée). `SessionLearning` relie les événements au dictionnaire personnel et au modèle spatial (voir §10.5) ; la vue transmet la position de chaque frappe de lettre relativement à la touche au repos (`TapOffset`). Les règles de `LearningPolicy` restent la seule source de vérité (rien en incognito, mot de passe, code PIN, pavés ; pas de mots en e-mail ni en URL).
- **Reconstruction en arrière-plan** : quand les mots promus, les contacts, les langues actives ou la disposition changent, l'IME copie le dictionnaire personnel sur le fil de l'interface (`PersonalDictionary.copy`, quelques millisecondes), construit la `PredictionStack` sur le fil des lexiques, puis l'installe ; une reconstruction plus récente rend les précédentes caduques. La frappe continue avec les anciens prédicteurs entre-temps.
- **Persistance** (`LearnedStore`) : état sérialisé sur le fil de l'interface (quelques dizaines de kilo-octets au plus), écrit en arrière-plan par un fil unique, de façon atomique (`AtomicFiles` : fichier temporaire, `fsync`, `Files.move` atomique), 3 s après un changement, à la sortie du champ et à l'arrêt du service. `InputStream.readNBytes` n'existant sur Android qu'à partir de l'API 33, les lectures bornées du moteur passent par `ByteCodec.readAtMost`.
- **Contacts : mémoire seulement.** Les noms sont relus du carnet (`ContactsContract.Data`, prénom, nom, deuxième prénom, surnom) au démarrage du clavier, à l'activation, et 2 s après une notification du `ContentObserver` ; ils ne sont jamais écrits sur le disque (le §6.2 prévoyait un stockage séparé : moins de données au repos, et la lecture du carnet est rapide). Permission `READ_CONTACTS` déclarée, demandée seulement depuis les réglages, après une explication ; refusée ou retirée, la fonction est coupée et les noms effacés.
- **Réglages** : activité en vues du cadre Android (pas d'AndroidX : aucune dépendance nouvelle) ; `SharedPreferences` partagées avec le service (même processus) qui les écoute et applique tout à chaud : disposition, langues, langue préférée, mode d'adaptation, hauteur des rangées, validation par espace, prudence, typographie, double espace, contacts, retour haptique. **Variante anglaise** et **aperçu agrandi** non proposés (un seul lexique anglais ; pas d'aperçu). Lecture tolérante (`KeyboardSettings.read`) : toute valeur invalide prend la valeur par défaut.
- **Retour haptique** : `performHapticFeedback` à l'appui d'une touche (`CLOCK_TICK`, `KEYBOARD_TAP`, `LONG_PRESS` selon l'intensité), aucune permission `VIBRATE`. Le réglage système « Retour tactile » reste prioritaire.
- **Accessibilité** : `AccessibilityNodeProvider` maison (cadre Android) plutôt qu'`ExploreByTouchHelper` (androidx.customview) : une centaine de lignes, aucune dépendance. Les événements d'accessibilité ne sont envoyés que si l'`AccessibilityManager` est actif (sinon Android lève une exception — constaté sur l'émulateur au premier essai). Contour du focus TalkBack ajouté (couleurs vérifiées ≥ 3:1). La validation par espace annonce « Inséré : <mot> ».
- **Suppression d'un mot appris** : appui long sur une suggestion de la barre (§10.5), confirmé par un message.

### Alternatives écartées

- **PreferenceFragment d'AndroidX** (Apache-2.0) : tire AndroidX Fragment, Core, Lifecycle… pour une quinzaine de réglages ; les vues du cadre suffisent.
- **`PreferenceActivity` du cadre** : dépréciée ; les avertissements sont des erreurs.
- **Écriture synchrone dans `onFinishInput`** : bloque le fil de l'interface sur le disque.
- **`android.util.AtomicFile`** : garde une copie de secours plutôt qu'un renommage, et n'est pas testable sur la JVM.
- **Persister le sous-lexique des contacts** : demandé par le §6.2, mais sans gain mesurable et avec des noms au repos sur le disque.
- **Annoncer les lettres probables en premier** (§13) : demanderait un ordre des nœuds qui change à chaque frappe, déroutant à l'exploration ; reporté.

---

## 2026-11-20 — Marge basse du clavier (issue #20)

### Contexte

Sur Galaxy S25 Ultra (navigation par gestes, boutons « changer de clavier » et « masquer le clavier » activés), la rangée du bas était recouverte par ces boutons et par la poignée de gestes : le clavier ne réservait aucune marge. Le padding bas ne lisait que `navigationBars() | displayCutout()`, vérifié seulement sur émulateur.

### Décision

- Padding bas = maximum des encarts du bas `navigationBars()`, `captionBar()`, `tappableElement()`, `displayCutout()` (`BottomInset`, testé sur la JVM). Quand le système dessine lui-même la barre des boutons du clavier dans la fenêtre de l'IME, il la déclare comme `captionBar()`, et non comme barre de navigation. Les encarts se superposent depuis le bord bas : maximum, pas somme.
- Réglage **Marge basse** (0–48 dp, défaut 0) ajouté au padding, appliqué à chaud : filet de sécurité pour les surcouches de constructeur qui ne déclarent aucun encart, et choix de confort (« pouvoir paramétrer le positionnement »).

### Alternatives écartées

- **`mandatorySystemGestures()`** : réserverait la zone de gestes même quand le système ne dessine rien dessus ; la marge réglable couvre ce besoin.
- **Hauteur de la barre de navigation lue dans les ressources du système** (`navigation_bar_height`) : identifiant interne, non garanti, signalé par lint.

---

## 2026-11-20 — Préparation de la publication (§18)

### Contexte

M5 démarre : publication sur GitHub, F-Droid et Google Play avec une seule signature (§18.1). Il manquait la signature de release, le contrôle de reproductibilité, la release sur tag, les métadonnées des stores et la politique de confidentialité. Les données téléchargées étaient fragiles : les exports Tatoeba sont écrasés chaque semaine, et l'empreinte de `sources.json` ne correspond plus qu'au cache de la CI.

### Décision

- **Miroirs figés** : champ facultatif `mirrors` dans `sources.json`, essayé avant `url` ; l'empreinte reste vérifiée quelle que soit l'adresse. Les copies sont des pièces jointes d'une release du dépôt (`donnees-AAAA-MM-JJ`), créée par un workflow manuel à partir du cache de la CI. Toutes les sources sont figées.
- **Clé du cache des données** calculée sur les seules empreintes de `sources.json`, avec repli sur le cache le plus récent : ajouter un miroir n'oblige pas à retélécharger.
- **Signature** lue dans l'environnement (`NEXTGLYPH_KEYSTORE`…), jamais dans le dépôt ; secrets dans un environnement GitHub `release` avec approbation. Schémas v2 et v3 seulement (`minSdk` 26).
- **Reproductibilité** : `dependenciesInfo` désactivé (bloc chiffré pour Google, signalé par F-Droid), `vcsInfo` désactivé. Job de CI : deux builds de release non signés depuis deux dossiers, sans cache de build, comparés à l'octet ; en cas d'écart, les deux APK sont publiés en artefact.
- **Release sur tag `vX.Y.Z`** : le tag doit égaler `versionName` et les notes de version `changelogs/<versionCode>.txt` doivent exister en `fr-FR` et `en-US` ; APK signé, `.sha256` et notes dans la release GitHub ; app bundle en artefact pour Play.
- **Politique de confidentialité** dans `docs/PRIVACY.md`, servie par GitHub : aucun site à maintenir.

### Alternatives écartées

- **Versionner les données dans git** : interdit au-delà de 1 Mo (CLAUDE.md), et ~100 Mo.
- **Git LFS** : quota de bande passante, et F-Droid ne le suit pas par défaut.
- **`versionCode` dérivé de `versionName`** : plus d'automatisme mais moins lisible ; un entier incrémenté à la main suffit et la release vérifie le reste.
- **Action tierce de création de release** : `gh`, présent sur les runners, évite une dépendance de plus à épingler.

---

## 2026-11-22 — Zones de frappe des touches de fonction (issue #30)

### Contexte

Le modèle spatial personnalisé (M4) n'apprenait que les 26 lettres, et la règle de frontière du décodeur (2026-11-19) fixait la nature de la touche à celle de la touche affichée sous le doigt. Or la frontière entre la rangée 3 et l'espace (`n`|espace, rangée 2 au-dessus de l'espace) et celle de `?123`, `↵` et `⌫` sont des sources fréquentes d'erreurs, que ni le score ni la correction ne rattrapent : un tap sur une touche de fonction n'est jamais redécodé. Après quelques jours d'usage, l'utilisateur constate une nette amélioration de la frappe sur les lettres ; on étend donc la même idée aux touches de fonction.

### Décision

**Apprentissage.** `SpatialModel` gagne quatre emplacements (`LEARNED_KEYS` : espace, `↵`, `⌫`, `?123`), avec le même estimateur, les mêmes bornes et le même retour vers le défaut que les lettres, relatifs à la touche au repos. Les frappes de touches de fonction ont une case d'attente unique (`stageKey`), distincte de la file des lettres, résolue par l'événement suivant (`SessionLearning.onKeyTap`) : espace et `↵` écartés si un `⌫` suit ; `?123` écarté si `ABC` ou `⌫` suit ; un `⌫` appris seulement s'il est suivi d'un autre `⌫` (un `⌫` isolé est peut-être un `n` ou un `m` manqué) ; tout abandon (champ quitté, curseur déplacé) écarte la frappe. Rien n'est appris dans la couche des symboles (géométrie différente), ni pour les glissés et gestes. `LearningPolicy` s'applique comme pour les lettres.

**Décodage : frontières personnalisées, pas de redécodage probabiliste.** La frontière entre deux touches dont l'une au moins n'est pas une lettre est déplacée de la moyenne des décalages appris des deux touches, convertis en pixels, bornée par `TapDecoderConfig.maxBoundaryShift` = 0,2 de la plus petite des deux largeurs au repos (horizontal) ou de la hauteur de rangée (vertical). Les frontières lettre/lettre ne bougent pas : le score s'en charge déjà. Si une frontière horizontale et une verticale revendiquent le point, l'horizontale l'emporte. La règle de 2026-11-19 devient : la nature de la touche est celle de la touche sous le doigt **dans les zones personnalisées**. Ce qu'elle protégeait reste vrai : le modèle de langue ne convertit jamais une lettre en espace ni l'inverse ; le déplacement est déterministe pour un modèle donné, borné et lent (fenêtre de 300 frappes, retour vers le défaut `n / (n + 20)`). Le noyau des lettres (moitié centrale) n'est jamais atteint, puisque 0,2 < 0,25.

**Stabilité.** Une frappe n'est apprise que dans le rectangle **au repos** de sa touche (`maxSampleOffset` = 0,5) : les taps captés au-delà par une frontière déplacée ne sont pas appris, donc pas d'emballement (l'estimation est censurée par une borne fixe).

**Équivalence.** Avec un modèle vide (ou `maxBoundaryShift` = 0), la touche retenue est exactement celle de `keyAt` : test d'équivalence sur toutes les arêtes de touches, AZERTY et QWERTY, espacements de rangée 0, 12 et 20 px. Un décalage appris nul laisse `keyAt` décider seul (pas d'écart d'arrondi).

**Persistance.** Section du modèle spatial en version 2 (26 lettres puis les 4 touches) ; la version 1 reste lue (touches vides). Version du fichier inchangée.

**Visibilité.** Les réglages affichent « Zones de frappe : apprises sur N frappes » (`SpatialModel.totalSamples`, somme des fenêtres).

### Mesure

Simulation déterministe (`TapKeyZonesSimulationTest`, AZERTY 1 000 × 100 px) : un utilisateur qui vise l'espace avec un biais moyen de −60 px horizontalement et −30 px verticalement (écarts types 40 et 20 px). Après 600 frappes (dont 333 apprises, celles qui tombent dans le rectangle de l'espace), décalages appris −0,23 et −0,22 ; taux de frappes manquées sur l'espace : **41,8 % → 23,8 %**. Contrepartie : pour un tap centré sur `n` (même dispersion, sans biais), le taux d'erreur passe de 27,1 % à 38,8 %. L'espace étant environ deux à trois fois plus fréquent que `n`, le bilan est nettement positif pour ce profil ; un utilisateur centré ne perd rien (testé). Les constantes (0,2, règles de validation) sont à calibrer en M5 avec `TypingStats`.

### Alternatives écartées

- **Redécoder lettre ↔ espace avec le modèle de langue** : déjà écarté (2026-11-19), l'espace valide un mot.
- **Apprendre tous les `⌫`** : un `⌫` isolé est souvent une lettre manquée, il tirerait la frontière vers la lettre et renforcerait l'erreur.
- **Score gaussien pour toutes les touches** : la normalisation favorise les petites touches et l'espace (large) perdrait sans modèle ; il faudrait recalibrer tout le décodeur, sans garantie d'équivalence pour un modèle vide.
- **Apprendre dans la couche des symboles** : autre géométrie, peu de frappes, gain marginal.

## 2026-11-23 — Classement des candidats : score spatial, accents, seuil de confiance (issue #53)

### Contexte

La validation par espace classait les corrections par `poids(édition) × fréquence`, avec un poids de substitution fixe (0,01 pour une touche voisine, 0,0005 sinon) qui ignorait où le doigt avait réellement touché, alors que l'IME connaît cette position (modèle spatial du §5.3, #30). La restitution des accents était bloquée par les sigles des sources (`CA` empêchait `ca` → `ça`) et par tout mot anglais sans accent dès que l'anglais était actif. L'issue demandait aussi un seuil d'écart avec le deuxième candidat réglable.

### Décision

**Score spatial.** `InputSession` garde en mémoire les frappes du mot en cours (`TypedTap` : lettre décodée et décalage relatif à la touche au repos, au plus 64, vidées à chaque fin de mot) et les passe à `Predictor.predict` (`WordTaps`, avec le modèle spatial appris). `SpatialSubstitution` remplace le poids d'une substitution par `clamp(0,6 × L(p | c) / L(p | t), 0,0005, 1)`, `L` étant la gaussienne de repos du décodeur (σ = 0,35, décalages et facteurs appris). Calibrage : 0,6 redonne l'ancien 0,01 pour une frappe au centre de la touche et une voisine horizontale, si bien que le moteur reste comparable à M0. Les frappes ne s'appliquent que si elles s'alignent sur la clé (même lettre à chaque position connue) ; sinon, et sans positions, les poids fixes s'appliquent et le cache des candidats sert comme avant. Rien n'est persisté : c'est la même donnée que celle déjà mise en attente pour le modèle spatial, gardée le temps du mot.

**Accents.** Les sigles (au moins deux lettres toutes majuscules) et les casses implausibles ne comptent plus dans la dominance d'une orthographe. Entre lexiques, chaque lexique vote pour son orthographe dominante avec `π_L · f_L / masse_L` et l'orthographe retenue doit porter 95 % du total : avec un seul lexique ou des lexiques d'accord, rien ne change ; un mot anglais sans accent ne bloque plus quand le français domine nettement (règle du §10.6 assouplie).

**Seuil de confiance.** Fondu dans le réglage existant « Prudence de la validation » plutôt qu'un second réglage : `Prudence` porte `minProb` et `minRatio` (3 / 2 / 1,5). La mesure montre que le rapport est déjà impliqué par `minProb` (`P(w2) ≤ 1 − P(w1)`) ; des rapports plus stricts ne changent rien de significatif (`docs/analysis/M2-engine.md`, §9.3).

### Mesure

`docs/analysis/M2-engine.md`, §9 : avec des frappes gaussiennes simulées (6,6 % de lettres fausses en français), réglage Normale, fausses validations 2,84 → 2,27 %, fautes non corrigées 14,3 → 11,1 %, mots complétés ou corrigés 20,6 → 23,7 % ; anglais 2,02 → 1,66 %. Accents restitués : 58,5 → 61,3 % (français seul), 50,4 → 56,6 % (deux langues).

### Alternatives écartées

- **Transmettre les scores du décodeur** (`TapDecoding.scores`) : ils incluent l'a priori du modèle de langue de la lettre suivante, qui serait compté deux fois avec la fréquence du mot.
- **Rapport sans facteur (0,6 → 1)** : bayésien au sens strict, mais il double le poids d'une frappe centrée par rapport à M0 et déplacerait tous les seuils calibrés.
- **Un second réglage « seuil de confiance »** : redondant avec `minProb`, il aurait ajouté un choix sans effet mesurable.
- **Restituer `à`, `où`, `là` ou les participes (`demandé`/`demande`)** : ambigus sans contexte ; relèvent de la prédiction par bigrammes (#51).

## 2026-11-23 — Erreurs d'espace : coupures et espace en trop (issue #52)

### Contexte

Une espace ratée est une faute fréquente sur un clavier compact : la barre d'espace est étroite et les touches `n`, `b`, `v`, `c` sont juste au-dessus ; une espace oubliée colle deux mots ; une espace tapée au milieu d'un mot le coupe. Le texte résultant n'est pas un mot, et la validation par espace (§5.5, cas 2) le « corrigeait » en un mot sans rapport (15 % des mots collés d'après la mesure de référence). Les bigrammes de #51 et les frappes de #53 donnent de quoi décider.

### Décision

**Candidats dans le classement existant.** Les coupures (`gauche droite`) et l'espace en trop supprimée sont des candidats de `Predictor.decide`, de score `poids × P(gauche) × P(droite | gauche)` dans l'échelle des autres, et ajoutés au dénominateur : la règle de dominance et `Prudence` s'appliquent sans second réglage. Ils ne sont jamais tentés quand le texte tapé est un mot (sauf second fragment très rare d'une espace en trop).

**Preuve spatiale pour la touche voisine.** Une lettre `n`, `b`, `v` ou `c` n'est une espace que si sa frappe est dans le bas de la touche (`minTapDy` = 0,25) : sans cela, les mots qui contiennent ces lettres seraient coupés dès que deux mots les expliquent. Sans position de frappe, ce cas n'existe pas.

**Bigrammes optionnels.** `Predictor.useNgrams` (appelé par `InputSession.setNextWordModels` et à l'installation des prédicteurs, donc sans changement de l'IME) donne `P(droite | gauche)` ; sans modèle ou pour un bigramme élagué, repli sur `0,5 × P(droite)` (unigramme seul sans modèle). Le score se calcule langue par langue : les deux mots d'une coupure sont de la même langue.

**Annulation sans état supplémentaire.** `Prediction.span` (texte remplacé : le mot en cours, ou le mot précédent, l'espace et le mot en cours) et `Candidate.replaces` suffisent à `commitSpace`, `undo` et `pickSuggestion` ; `UndoToken.typed` porte le texte tapé exact (`ordina teur`), le compteur de refus garde la paire. Une espace en trop supprimée n'adopte rien dans le dictionnaire personnel (le texte tapé contient une espace) et fait oublier le premier fragment, mis en attente à sa validation.

**Réglages** (`SpaceEditConfig`, mesures `docs/analysis/M52-spaces.md`) : choisis pour garder les fausses corrections très en dessous de 1 % (mesuré : au plus 0,013 % des mots justes, 20 000 phrases par langue) avant d'accroître le rappel.

### Alternatives écartées

- **Joindre tout couple de mots dont la concaténation est un mot** (`bon jour`) : trop de faux positifs ; seuls les fragments inconnus ou très rares sont joints, comme demandé.
- **Un fragment « trop court » pour la jonction connu de l'utilisateur** : la validation du premier fragment (`ordina`) a déjà eu lieu ; la complétion ou la correction qu'elle applique (`toujo` → `toujours`) limite le rappel de l'espace en trop (mesuré : 22 à 28 % corrigées ; environ 11 % des premiers fragments sont déjà complétés ou corrigés). Retarder la validation du premier fragment changerait l'ensemble de la validation par espace.
- **Coupure sur toute lettre voisine sans preuve spatiale** : écartée ci-dessus.
- **Seuil de score relatif au lieu d'un plancher absolu** : une coupure sans autre candidat aurait une probabilité 1 même pour un mot rare ; le plancher `minScore` borne la plausibilité en valeur absolue.

## 2026-11-24 — Contexte de la correction : confusions décidées par le mot précédent (issue #55)

### Contexte

`a`/`à`, `ou`/`où`, `la`/`là`, `du`/`dû` ont la même clé de lexique ; `ces`/`ses` et `et`/`est` sont deux mots valides. Les modèles de l'issue #51 fusionnent les formes de même clé et n'élaguent pas à l'identique : ils ne peuvent pas dire `va à` contre `va a`.

### Décision

Le format `.ngrm` passe en version 2 avec une zone des confusions (compte de chaque forme après chaque mot du vocabulaire, groupes de mots sans signe). Remplacement automatique seulement sur une part très nette (0,99 / 0,98 / 0,97 sur 50 / 30 / 20 occurrences selon la prudence), sinon proposition en premier dans la barre. Pas de remplacement d'un accent tapé ni d'une majuscule en milieu de phrase. Sigles, mots collés à `@ / _` ou à un point intérieur : aucun remplacement. Filtre et adresse postale : suggestions sans validation par espace.

### Alternatives écartées

- **Lire le bigramme du modèle existant** : impossible pour les paires à même clé, et `ses` est élagué après la plupart des mots.
- **Fichier de confusions séparé** : demandait de charger un troisième fichier dans l'IME.
- **Trigrammes pour les confusions** : plus de précision pour `et`/`est`, mais fichier plus gros ; à mesurer si le terrain montre trop de propositions manquées.
- **`on`/`ont`, `son`/`sont`, `ce`/`se`** : non mesurés, non inscrits.

## 2026-11-24 — Mise à jour des dictionnaires : deux variantes, paquet signé ECDSA (issue #62)

### Contexte

Les dictionnaires sont embarqués dans l'APK : les corriger ou les enrichir demandait une nouvelle version de l'application. L'invariant « local uniquement » (§2.7) interdit la permission `INTERNET`, condition de confiance et d'entrée sur F-Droid.

### Décision

- **Deux variantes d'un même code** (`fdroid`, `play`, dimension `distribution`), même `applicationId`, même `versionCode`, même clé : on passe de l'une à l'autre sans désinstaller. Seule `play` déclare `INTERNET` (`src/play/AndroidManifest.xml`), pour la seule recherche de mise à jour des dictionnaires, sur opt-in (désactivé par défaut) et à la demande. La variante `fdroid`, celle du build reproductible, garde le §2.7 intact : le paquet s'y obtient dans le navigateur puis s'importe depuis un fichier.
- **Paquet `.ngpk` signé** : ZIP à plat, manifeste (version `yyyyMMddHHmm`, formats binaires, tailles et SHA-256), signature ECDSA P-256 / SHA-256, vérifié puis chargé à l'essai avant toute bascule atomique (`PackStore`). Le clavier retombe sur les dictionnaires de l'APK à la moindre défaillance, par langue.
- **ECDSA P-256 plutôt qu'Ed25519** : Ed25519 n'est disponible dans `java.security` qu'à partir d'Android 13, alors que le `minSdk` est 26 (Android 8) ; P-256 l'est partout, sur la JVM comme sur Android, sans dépendance. Deux clés de confiance embarquées permettent la rotation.
- **Aucune planification** : le paquet est publié par un workflow manuel. Les sources étant figées par leurs empreintes, un nouveau paquet suit une mise à jour de ces empreintes ou des outils ; une vérification périodique côté appareil n'apporterait rien et irait contre le §2.7 (le réseau reste à la demande).
- **Réseau minimal** (`play`) : `HttpsURLConnection`, deux GET HTTPS vers la release fixe `dictionnaires`, `User-Agent: Nextglyph`, ni cookie ni cache, délais de 15 s et 30 s, réponses plafonnées. Le bouton ne s'affiche qu'après l'opt-in.

### Alternatives écartées

- **Une seule application avec `INTERNET`** : casse le §2.7 pour F-Droid et ses utilisateurs.
- **Une seconde application ou un module séparé** : deux signatures, deux listes de réglages, aucune mise à jour croisée.
- **`WorkManager` / vérification périodique** : dépendance, réveils en arrière-plan, réseau sans action de l'utilisateur.
- **Ed25519** : exclu par Android 8 à 12 ; **RSA** : signatures et clés plus grosses sans avantage.
- **Dictionnaires dans l'APK seulement** : chaque correction passe par une version complète, donc par la publication sur F-Droid.

## 2026-12-04 — Mode extrême : désactiver les lettres impossibles, en réglage facultatif (§5.15)

### Contexte

Le prototype web (X2) et la simulation hors ligne (X1, [rapport](analysis/X1-mode-extreme.md)) ont montré qu'on peut aller bien au-delà de l'adaptation « Élastique » : désactiver les lettres qui ne prolongent aucun mot connu et redistribuer leur zone de frappe aux lettres actives. Le résultat rend le clavier nettement plus tolérant à l'imprécision, au prix de trois dérogations aux invariants du §2 : les touches peuvent déborder sur leurs voisines (principe 1), les lettres impossibles ne sont plus tapables (principe 4) et la zone de frappe d'une lettre dépasse sa case (principe 2 dans son esprit). Benoit a tranché après essai du prototype : on garde les deux dispositions testées, mode facultatif.

### Décision

Un mode **expérimental, facultatif, désactivé par défaut** (§5.15), valeur « Extrême (expérimental) » du mode d'adaptation, avec un sous-réglage de disposition (Classique par défaut, Alphabétique).

- **Périmètre** : champs de prose seulement, en portrait, hors TalkBack ; ailleurs le clavier normal. Pas de bascule automatique de réglage : le mode s'éteint à la volée selon le champ, l'orientation et TalkBack.
- **Les touches ne bougent jamais** ; opacité et libellé selon les formules de Calme renforcé, lettres inactives sans fond, estompées (≥ 3:1) et cerclées de pointillés, lettres actives agrandies avec débordement de 0,15 case au plus dans les cases inactives voisines.
- **Ensemble actif** à la masse `1 − ε`, `ε` = 0,1 / 0,2 / 0,5 % selon la Prudence ; position 1 jamais filtrée ; lettres des mots appris et des contacts protégées.
- **Zones de frappe** : diagramme de Voronoï pondéré avec les paramètres de `TapDecoder` (σ, λ, plancher de `r`) et un noyau de moitié de case garanti à la lettre active ; centres fixes, **aucun apprentissage spatial** dans ce mode.
- **Touche `✦`** : un appui = libre pour un mot (inséré tel quel), double appui ou appui long = verrouillé (comportement normal), levé à chaque nouveau champ. Un mot libre validé sans annulation est adopté dans le dictionnaire personnel (mêmes exclusions).
- **Accents** par la correction ; pas de touche d'accent.
- **Pas de métriques de vitesse**, pas de compteurs propres au mode.
- Implémentation : package moteur `nextglyph.engine.extreme` (grille, ensemble actif, décodeur, clavier, disposition, état de `✦`), partagé avec la simulation `:tools:analyzeExtreme` pour éviter deux implémentations des zones (test croisé) ; rendu dans `ExtremeKeyboardRenderer` et un court branchement de `KeyboardView`.

### Alternatives écartées

- **Mode par défaut** : trop de rupture avec les principes 1, 2 et 4 sans validation terrain.
- **Désactiver sans filet** : `✦` garantit que tout mot reste tapable ; sans lui, un mot absent du lexique serait impossible.
- **Modèle spatial appris dans le mode** : les zones changent à chaque frappe, les décalages appris n'auraient plus de référence stable.
- **Touche d'accent cyclique, vitesse mesurée** : hors périmètre de cette version.

## 2026-12-05 — Mode extrême : apostrophes, traits d'union et ponctuation (§5.5, §5.8, §5.15)

### Contexte

Essai sur téléphone : en français, le mode extrême désactivait des lettres nécessaires aux corrections (`cest` → `c'est`), la ponctuation était difficile d'accès et une espace suivait `j'`.

### Décision

- L'ensemble actif compte les lectures avec apostrophe ou trait d'union omis et les élisions (`typingDistribution`).
- La case de l'apostrophe devient une **touche de ponctuation dynamique** qui ne reçoit que ses propres taps ; pas d'espace après une suggestion finissant par `'` ou `-`, forme élidée proposée en tête.
- **Inversions** verbe-pronom ajoutées par une liste fermée écrite à la main (les lexiques ne les contiennent pas).
- **`?` proposé** quand la phrase commence comme une question ; simple libellé, jamais inséré sans appui.
- **Menu classé** par des compteurs agrégés par signe, effaçables, absents en incognito et mot de passe.
- **`dun`, `sil`, `nest`, `cet`** corrigés d'après le mot suivant par des règles étroites, annulables.

### Alternatives écartées

- **Apprendre l'ordre ou le contexte des signes** : contraire au §12.
- **Correction d'après les bigrammes** : plus large, mais risque de faux positifs et dépendance au modèle de mot suivant.
- **Générer toutes les inversions de tous les verbes** : demande des catégories grammaticales que les lexiques embarqués n'ont pas.
- **« quand » dans les débuts de question** : le plus souvent une subordonnée.

## 2026-12-14 — Modèle spatial propre au mode extrême (issue #106)

### Contexte

Dans le mode extrême, les gaussiennes du décodeur sont centrées sur les cases et les frappes n'alimentent aucun modèle. La simulation NC2 (`docs/analysis/NC2-fautes-structure-modele-extreme.md`) donne 8 à 23 % de lettres fausses en moins selon l'amplitude des décalages de visée, après environ 300 mots, et aucun gain à transférer l'habitude du mode normal (dispositions différentes). Benoit a demandé de coder la v1 sans attendre de mesure sur sa propre carte (« on ajustera à l'usage »).

### Décision

- Un `SpatialModel` par disposition (classique, alphabétique), lettres `a`–`z` seulement, dans `LearnedData` et le fichier appris (sections 5 et 6, écrites seulement s'il y a quelque chose ; une version plus ancienne les ignore).
- Apprentissage à la validation du mot sans annulation (`ExtremeTapLearner`) : étiquette = lettre du mot validé, jamais la lettre décodée ; frappes informatives seulement (première lettre, ou voisine active à moins de 1,5 case), jamais redistribuées ni en mode libre ; mot aligné sur les frappes, au plus 2 lettres différentes ; positions en mémoire vive seulement.
- Décodage : seul le centre des gaussiennes est décalé ; le noyau d'ancrage reste celui de la case visible, pour qu'un tap au milieu d'une lettre active la donne toujours ; `σ` inchangé, apostrophe jamais décalée.

### Alternatives écartées

- **Partir du modèle normal** : NC2 montre que le transfert n'apporte rien.
- **Apprendre aussi depuis les zones élargies** : biais de paresse permise (le doigt n'est pas là où il vise).
- **Décaler aussi le noyau** (comme NC2) : perd la garantie « le milieu d'une lettre active donne cette lettre ».
- **Un écran d'entraînement d'abord** (#107) : NC2 ne lui donne qu'un gain de démarrage (~100 mots).

---

## 2026-12-20 — Correction automatique sûre par décodeur à canal bruité (#104)

### Contexte

NC1 et NC2 (`docs/analysis/`) montrent qu'un décodeur à canal bruité (distance ≤ 2, vraisemblance des frappes × bigramme) donne le bon mot en tête bien plus souvent que le moteur de distance 1 et corrige à 0,1-0,5 % de fautes, contre 2,3-6,2 % pour le moteur. Benoit a choisi la portée « moteur d ≤ 2, correction automatique seulement » et que le décodeur **décide seul** des fautes.

### Décision

- `engine/predict/noisy` : `NoisyTapModel` (vraisemblance des frappes avec le modèle spatial appris), `EditDecoder` (faisceau de 60 préfixes, 2 fautes, travail borné), `NoisyCorrector` (mélange des langues, bigramme, hypothèse « voulu tel quel », probabilité a posteriori). Branché dans `Predictor.decide` pour les textes tapés qui ne sont ni des mots, ni des complétions, ni des signes omis, ni des erreurs d'espace.
- Seuils a posteriori par prudence (`Prudence.noisyThreshold`) : 0,97 / 0,95 / 0,90, sans nouveau réglage. Sans position de frappe, décision du moteur inchangée.
- Coût : sur PC (JVM), médiane 0,46 ms, p95 1,8 ms par frappe de mot (0,33 et 0,73 ms sans décodeur) ; à mesurer sur le S25.

### Alternatives écartées

- **Décodeur qui s'ajoute seulement** : garde les fausses corrections du moteur, qui sont ce que NC2 veut supprimer.
- **d ≤ 3** : peu de gain en correction automatique, coût plus élevé.
- **Candidats d ≤ 2 dans la barre** : les études (Palin et al. 2019) donnent peu de gain à la barre ; hors portée de la v1.

---

## 2026-12-22 — Suites de la revue adversariale de la correction sûre (#104)

### Contexte

La revue faite après la fusion de la PR #118 n'a trouvé ni plantage ni erreur de décision majeure, mais : environ 200 ms de calibration sur le fil de frappe après chaque reconstruction des prédicteurs, des fautes laissées telles quelles apprises comme mots après deux frappes, une décision différente après ⌫, un cache de distributions non borné en pratique, des lettres d'élision supprimées, et du texte gardé après la sortie du champ.

### Décision

- Calibration à la construction des prédicteurs (`PredictionStack.build`, en arrière-plan dans l'IME), mesurée une fois et reprise par les niveaux de contacts.
- `Prediction.held` : un mot probablement fautif demande 5 validations (`learn.heldOccurrences`) au lieu de 2. On n'interdit pas l'apprentissage, pour que les mots rares proches d'un mot courant restent apprenables.
- Positions du dernier mot gardées pour le ⌫ ; `forget()` au changement de champ.
- Cache de 2 000 distributions, budget de 20 000 états (maximum mesuré : 6 755).

### Reste ouvert

Le coût par frappe (p95 d'environ 9 ms pour une faute sur la machine de revue, 3 ms sans décodeur, environ 1,4 Mo alloués) dépasse la cible de 2 ms. À mesurer sur le S25 avant #105.

---

## 2026-12-22 — Glissement : décodeur de position mesuré avant tout code clavier (#31, G1)

### Contexte

La saisie par glissement est un gros chantier. G1 mesure d'abord, sur de vrais tracés (jeu FUTO, MIT), un décodeur écrit pour le projet ([rapport](analysis/G1-glissement.md)).

### Décision

- Décodeur par la **position seule**, dans le trie du lexique. Pas de score de forme séparé : aucun gain dans la simulation préalable, et le brevet US7706616 (forme et position combinées) apparaît encore actif, sa date d'expiration restant à vérifier.
- Le code reste dans `tools` : le critère (85 % en premier choix, 94 % dans les trois premiers) **n'est pas atteint** (anglais 83,6 % / 92,6 %, français AZERTY 77,0 % / 88,0 %).

### Alternatives écartées

- **Modèles et bibliothèque de FUTO** : licence à mention obligatoire et GPL.
- **Abaisser le critère après la mesure** : il a été fixé avant.

## 2026-12-23 — Glissement : petit modèle entraîné par le projet (#31, G1b)

### Contexte

Le décodeur de position (G1) n'atteint pas le critère. Benoit a choisi d'entraîner un petit modèle sur le jeu FUTO (MIT) puis de refaire la même mesure ([rapport](analysis/G1b-glissement-appris.md)).

### Décision

- Encodeur convolutif de 417 000 paramètres (441 Ko en int8), entraîné par nos scripts (`tools/glide`), calculé en Kotlin pur. Il ne reçoit que des positions de touches : une nouvelle disposition ne demande pas de nouveau modèle.
- Critère **atteint en anglais** (93,0 % / 97,6 %), **non atteint en français** (AZERTY 80,5 % / 89,9 %). Le code et les poids restent dans `tools`, rien n'entre dans l'APK.

### Alternatives écartées

- **Ajouter le coût géométrique de G1 au modèle** : 0,2 point de gain sur le jeu de développement, pour un second calcul à maintenir.
- **Régler sur le français** : ces tracés servent à la mesure.

## 2026-12-23 — Glissement : tracés français simulés, critère atteint (#31, G1c)

### Contexte

Le premier modèle (G1b) restait sous le critère en français. Benoit a choisi un second entraînement avec du français ([rapport](analysis/G1c-glissement-francais.md)).

### Décision

- Les vrais gestes anglais du jeu FUTO sont reportés sur des mots de notre liste française. Aucun tracé ni aucune phrase française du jeu ne sert à l'entraînement.
- Critère **atteint** : AZERTY 87,3 % / 94,8 %, français QWERTY 88,1 % / 94,7 %, anglais 92,7 % / 97,7 %. Ces poids remplacent ceux de G1b.
- Chaque nouvelle langue demandera ses propres tracés simulés.

## 2026-12-23 — Juge neuronal de la correction automatique (#105)

### Contexte

Le décodeur à canal bruité (#104) départage les mots avec un a priori bigramme. L'issue #105 proposait de confier ce jugement au modèle neuronal, mesure d'abord (`docs/analysis/LM4-juge-neuronal.md`).

### Décision

- L'a priori des mots du décodeur devient `0,5 · P(mot) + 0,5 · P(mot | phrase)`. Les seuils de la prudence ne changent pas.
- « Voulu tel quel » ne peut que monter, d'après `P(texte tapé | phrase)` : sans cela le juge américanisait les graphies britanniques (`favourite` → `favorite`), trouvé par la revue adversariale.
- Seuls les mots de la langue de la phrase sont jugés.
- Le juge dépend du réglage « Prédiction neuronale (bêta) » ; pas de nouveau réglage.

### Alternatives écartées

- Reclasser les hypothèses à masse constante, comme pour la barre : gain de moins d'un point, car la confiance face à « voulu tel quel » ne peut pas monter.
- Le modèle seul (α = 1) : un peu plus de corrections, mais il abandonne la fréquence du lexique, seul garde-fou si le modèle se trompe.
- Mélanger aussi « voulu tel quel » à parts égales : plus de corrections, mais surtout parce que son a priori est divisé par deux, ce qui revient à baisser la prudence.
## 2026-12-23 — Glissement dans le clavier, option expérimentale (#31)

### Contexte

Le critère de précision est atteint hors ligne (G1c). Benoit a choisi d'intégrer le glissement au clavier, désactivé par défaut, pour l'essayer sur son téléphone (spec §5.16).

### Décision

- **Une seule lecture, après le lever du doigt**, sur le tracé entier et sans horodatage : pas de mot proposé, annulé ni effacé pendant le geste.
- **Modèle embarqué** dans l'APK (441 Ko), même code dans `engine` pour la mesure et pour le clavier.
- **Trait vers le haut** : la majuscule reste, sauf sur `de`, `ce`, `se` et semblables, où le mot l'emporte et la majuscule passe dans la barre.
- **Mode extrême** : disposition classique seulement, en début de mot ; la disposition alphabétique n'a pas été mesurée.
- **Rien n'est appris ni compté** d'un mot glissé.

### Brevets consultés (lecture technique, pas un avis juridique)

- US 7,706,616 (IBM, aujourd'hui Cerence, déposé en 2004) : ses revendications indépendantes combinent plusieurs canaux (forme, position) ou le temps. Notre lecture n'a qu'un canal appris et n'utilise pas le temps. Son expiration n'est pas confirmée.
- US 9,552,080 (Google), affiché actif jusqu'en 2033 : il met à jour des suites de lettres à chaque portion du geste et en tire un mot pour cette portion. Notre lecture se fait mot par mot sur le geste entier, une fois terminé ; c'est la raison de la première décision. Les autres brevets de la même famille n'ont pas été étudiés.
- À revoir avec un juriste avant une diffusion large aux États-Unis, ou avant d'activer l'option par défaut.

### Alternatives écartées

- **Commencer le calcul pendant le geste** pour gagner du temps : trop proche du second brevet.
- **Apprendre des mots glissés** : une lecture fausse acceptée par inattention entrerait dans le dictionnaire personnel.

## Mode extrême : seuil de l'ensemble actif divisé par 10 (2026-12-26)

**Constat.** Des mots courants étaient intapables sans `✦` : en français seul (ou verrouillé), le `s` d'`attestation` pèse 0,19 % après `atte`, sous le seuil Normale de 0,2 % ; `ajouter`, `rythme` et `avril` sont touchés de même. En français et anglais non verrouillés, l'anglais (`attest`) remontait le `s` et masquait le défaut.

**Décision.** ε = 0,01 / 0,02 / 0,05 % selon la Prudence (au lieu de 0,1 / 0,2 / 0,5 %).

**Mesure.** Mots du lexique dans le corpus de test français (Tatoeba, 517 876 occurrences), Prudence Normale, sans dictionnaire personnel : en français seul, mots bloqués 0,43 % → 0,07 %, lettres actives moyennes 7,4 → 9,2 ; en français et anglais après quatre mots français, 0,24 % → 0,03 % et 8,4 → 10,8. Simulation ponctuelle, non versionnée ; pas de mesure de vitesse ni de fautes de frappe.

**Limites.** Des mots rares restent bloqués (`✦`). Un mot connu débloqué par `✦` n'est pas protégé ensuite. Le prototype web et les simulations `tools` (`analyzeExtreme`, rapports X1 et NC1) gardent les anciens ε : ils décrivent l'état mesuré à leur date.

**Alternative écartée.** Seuil divisé par 10 plus un plancher gardant active toute lettre d'un mot courant (au moins 0,2 occurrence par million) : moins de blocages, mais plus de lettres actives et plus de code.
## Barre de suggestions : au moins deux cases pour la langue dominante (2026-12-26)

**Constat.** En début de saisie, l'anglais pèse encore 25 % et ses flexions (`attest`, `attested`, `attesting`) occupent les trois cases : `attestation` n'apparaissait qu'à `attesta`.

**Décision.** Au plus un candidat hors de la langue dominante (`PredictionConfig.foreignSlots`), tant qu'elle en a d'autres.

**Mesure** (2 000 phrases Tatoeba par corpus, mots d'au moins 3 lettres, FR + EN, sans dictionnaire personnel ni modèle neuronal ; « proposés » = mot présent dans la barre avant sa dernière lettre). L'effet global est très faible :

| Corpus | Proposés avant → après | Caractères économisés avant → après |
|---|---|---|
| français (FR préféré) | 70,17 → 70,19 % | 32,69 → 32,75 % |
| anglais (EN préféré) | 87,30 → 87,30 % | 42,39 → 42,42 % |
| anglais (FR préféré) | 86,12 → 86,11 % | 41,45 → 41,50 % |
| mixte (FR préféré) | 78,75 → 78,60 % | 36,98 → 36,85 % |
| début de saisie EN, FR préféré | 85,16 → 85,05 % | 40,23 → 39,98 % |

La règle corrige un cas visible sans dégrader sensiblement l'ensemble ; elle coûte un peu aux textes mélangés.

**Alternative écartée.** Aucune case pour l'autre langue : mixte 76,96 % proposés, début de saisie anglaise 82,51 %.

## Coût de la correction sûre : mêmes résultats, moins de calcul (2026-12-30)

**Constat.** Avec le décodeur à canal bruité, `Predictor.decide` prenait 7,1 à 8,5 ms au p95 sur PC selon la charge (7,8 à 9,6 ms après une faute), pour une cible de 2 ms.

**Décision.** Optimiser sans changer un résultat ni un seuil : masses des nœuds du lexique précalculées, index des enfants des nœuds fournis (ensemble fixe des 2 048 blocs les plus lourds, construit une fois d'après le seul lexique : rien de ce qui est tapé n'y reste, §12), préfixes du décodeur en arbre repris d'une frappe à la suivante. Un test compare l'ancien et le nouveau décodeur à 1e-9 près, un autre un décodeur gardé à un décodeur neuf après des centaines d'élagages du cache : le compteur qui marque les préfixes fusionnés appartient au décodeur et n'est jamais remis à zéro. Mesure reproductible : `:tools:analyzeCost`.

**Mesure.** p95 de 0,92 à 1,11 ms sur les deux dernières passes, machine presque au repos (1,06 à 1,25 ms après une faute), 1,2 à 2,4 ms sur les précédentes, sous charge (`docs/analysis/NC4-cout-et-mode-extreme.md`).

**Limites.** Aucune mesure sur téléphone ; sur un PC chargé, la cible est à la limite.

**Alternative écartée.** Réduire le faisceau du décodeur : plus rapide, mais d'autres résultats.

## Correction sûre en mode extrême : le décodeur ne corrige pas seul (2026-12-30)

**Constat.** Le mode extrême était exclu de la correction sûre. Appliquer la règle du mode normal corrige près de quatre fois plus de fautes, mais ajoute 42 % de corrections fausses par rapport à l'état actuel, au-delà du critère de livraison (pas plus de corrections fausses ni de mots hors lexique abîmés qu'avant).

**Décision.** Sur les deux dispositions, le décodeur part des cases de la disposition affichée et ne corrige que vers le mot que le moteur propose aussi en tête ; il peut retenir une correction du moteur. Seuils de prudence inchangés (`NoisyConfig.extremeSoloThreshold` = `null`).

**Mesure.** `:tools:analyzeExtremeCorrection`, trois échantillons : critère respecté aux 12 réglages, corrections fausses en baisse de 17 à 32 % par réglage, fautes corrigées à peu près inchangées (de -11 à +9).

**Limites.** Utilisateur simulé, aucun essai sur téléphone.

**Alternative écartée.** Laisser le décodeur corriger seul au-delà de 0,999999 : environ un tiers de fautes corrigées en plus, mais critère dépassé à 4 réglages sur 12 sur le troisième échantillon.
## 2026-12-30 — Variante britannique de l'anglais (#81)

**Choix.** `en` reste une seule langue ; la variante ne change que le fichier de lexique (`en-GB.nglx`, APK). Deux tables déduites des listes SCOWL l'accompagnent : `en-GB.variants.tsv` (réécriture de lettres ; fréquences et traduction des modèles de mot suivant et neuronal) et `en-GB.accepted.tsv` (graphies justes mais non proposées : `-ize`, `judgment`, `gray`). Le format des paquets signés ne change pas.

**Variante par défaut.** Américain pour `en` sans région, `en-US` et ses territoires, `en-CA`, `en-PH` ; britannique pour toute autre région anglophone, `en-001`, `en-150` et `en-BE` compris.

**Graphies admises.** Une graphie juste au Royaume-Uni n'est jamais corrigée en un autre mot ; la forme en `-ise` reste proposée, et une faute dans un mot en `z` va vers elle. Toute graphie américaine appariée tapée juste (`gray`, `armor`, `airplane`) est gardée telle quelle, sans être proposée : ne l'admettre que pour les noms la faisait changer en un autre mot (`armor` → `armorial`, `centered` → `entered`). Conséquence acceptée : `armor` ne devient plus seul `armour`, qui est offert dans la barre. Un mot à majuscule qui est un nom connu n'est traduit dans aucun sens (`Matt`, `Tyre`).

**Alternatives écartées.** Modèles `.ngrm`/`.nglm` britanniques : le corpus britannique est trop mince et l'APK grossirait. Table VarCon complète : absente de l'archive, ce serait une nouvelle source. Ajouter `en-GB.nglx` aux paquets : la liste de fichiers est fermée, les applications déjà installées refuseraient le paquet. Mettre les graphies admises dans le lexique à basse fréquence : elles seraient proposées et pèseraient sur les corrections.

**Conséquence.** L'appariement est partiel et le lexique britannique ne suit pas les mises à jour de dictionnaires. Mesures : `docs/analysis/GB1-anglais-britannique.md`.
## 2026-12-30 — Écran d'entraînement et calibration plafonnée (#107)

### Contexte

L'issue #107 demande un écran de recopie avec le vrai clavier, sur les trois dispositions, dont les frappes aident le démarrage à froid sans prendre le pas sur la frappe naturelle.

### Décision

- **Champ piloté par `privateImeOptions`**, accepté seulement si le paquet du champ et l'UID de l'application affichée sont les nôtres. Aucun réglage n'est modifié. Écarté : changer temporairement les réglages (à restaurer après un arrêt brutal).
- **Profil incognito dans ce champ** (`InputProfile.forTraining`), la disposition restant choisie avec le profil d'origine : tout ce qui apprend ou compte se ferme d'un coup.
- **Pas de `NO_SUGGESTIONS`** sur le champ, qui ferait sortir du mode extrême ; le soulignement du correcteur est coupé par la vue.
- **Plafond de 20 frappes par touche** (le poids a priori du modèle spatial). Au-delà, naturelles ou non, l'entraînement n'ajoute rien.

### Mesures

Utilisateurs **simulés** avec le vrai modèle spatial et le vrai décodeur, sans modèle de langue : 40 utilisateurs, 100 frappes recopiées par lettre, 40 frappes d'évaluation par lettre (code de `TrainingCapSimulationTest`, valeurs affichées par une impression temporaire, `gradlew :engine:test --tests nextglyph.engine.training.TrainingCapSimulationTest*`). Part de lettres fausses, en %, à froid / après 20 / 100 / 300 frappes naturelles par lettre :

| Plafond | Recopie fidèle | Recopie au biais inversé (pire cas) | Recopie sans biais |
|---|---|---|---|
| sans entraînement | 12,06 / 9,41 / 7,99 / 7,55 | 12,06 / 9,41 / 7,99 / 7,55 | 12,06 / 9,41 / 7,99 / 7,55 |
| 10 | 9,93 / 8,83 / 7,90 / 7,55 | 15,17 / 11,06 / 8,42 / 7,72 | 12,10 / 9,78 / 8,13 / 7,62 |
| **20** | 9,04 / 8,48 / 7,86 / 7,53 | 16,95 / 12,51 / 8,93 / 7,89 | 12,18 / 10,19 / 8,30 / 7,70 |
| 40 | 8,41 / 8,19 / 7,76 / 7,53 | 19,05 / 14,70 / 9,99 / 8,29 | 12,18 / 10,64 / 8,69 / 7,86 |
| 80 | 7,99 / 7,91 / 7,72 / 7,56 | 20,67 / 17,17 / 11,84 / 9,01 | 12,21 / 11,08 / 9,23 / 8,18 |
| aucun | 7,94 / 7,86 / 7,78 / 7,55 | 20,86 / 17,45 / 12,07 / 9,14 | 12,20 / 11,21 / 9,40 / 8,26 |

À froid, 20 garde 73 % du gain d'une recopie fidèle sans plafond (10 n'en garde que 52 %). Le prix : une recopie qui ne ressemble pas à la frappe habituelle coûte, au pire, 4,9 points à froid (8,8 sans plafond), 0,9 après 100 frappes naturelles par lettre et 0,3 après 300 ; une recopie soignée, sans le biais habituel, coûte 0,8 point après 20. Ces chiffres comparent des plafonds : ils ne mesurent pas un gain sur une personne réelle.

### Limites

- Aucune mesure sur téléphone ; écran essayé sur émulateur seulement.
- Collage : le clavier n'a plus d'outil d'insertion dans ce champ et le champ refuse le collage ; en dernier recours, tout changement ajoutant deux lettres ou chiffres d'un coup invalide la phrase. Écarté : un seuil plus haut, qui laisserait passer les mots courts. Une saisie qui écrit plusieurs lettres à la fois (dictée d'un autre service) est refusée de même.

## 2026-12-30 — Entraînement : ce que la mesure retient ou refuse (#107, revue)

- **Erreurs corrigées** : comptées comme la baisse de la distance entre le texte et le début de la phrase attendue, pas caractère par caractère, pour qu'une lettre insérée au milieu ne fasse pas recompter les fautes qui la suivent. Les fautes créées en effaçant des lettres justes au milieu du texte sont « pardonnées » quand on les répare.
- **Pauses** : chaque intervalle entre deux changements compte pour 5 s au plus (`TypingStats.PAUSE_MS`). À la différence des mesures de saisie (§15.4), l'intervalle est plafonné et non écarté.
- **Phrase incomplète** : moins de la moitié tapée, la validation est refusée. Écarté : la compter avec ses erreurs, une validation d'un seul caractère n'ayant pas de durée et sortant donc du score.
- **Disposition affichée** : le clavier dit s'il montre la disposition extrême ; sinon rien n'est compté et la phrase recommence.

## 2026-12-30 — « Bats ton record » : ce qu'est un record, ce qui est gardé (#108)

- **Un record est une course entière** : le temps par mot gardé est celui de la meilleure course, pas le minimum de chaque mot pris séparément. Le fantôme rejoue ainsi le rythme d'une seule course réelle, chaque mot étiré de la pénalité de cette course (un peu plus lent que le chronomètre d'alors s'il y avait des fautes), et la somme des mots suffit à comparer. Le joueur, lui, avance au temps brut : le bilan explique la pénalité. Écarté : les minima indépendants, qui donnent un fantôme jamais réalisé et demandent de stocker en plus le meilleur temps total.
- **Temps net** : temps mesuré divisé par la part de frappes justes (équivalent, à phrase égale, à la vitesse × (1 − part d'erreurs) de l'entraînement). La même part s'applique à tous les mots. Une course bâclée puis corrigée ne gagne donc pas. Au-delà de 10 % d'erreurs, elle ne compte pas du tout.
- **Arrêt automatique** quand le texte est juste, sans bouton « Valider » : un mot faux ne peut améliorer aucun temps.
- **Pause** : plus de 5 s entre deux changements (`TypingStats.PAUSE_MS`), ou écran quitté, disqualifie la course au lieu de plafonner l'intervalle comme à l'entraînement. La lecture de la phrase avant la première lettre est libre.
- **Rotation** : la course recommence, le clavier changeant de géométrie.
- **Pas de date** : les records sont rangés par clé ; pas de série de jours ni d'historique. Le badge de l'alphabet se déduit des records existants, sans donnée de plus.
- **Stockage** : une chaîne dans les préférences d'entraînement, déjà exclues des sauvegardes et vidées par « Effacer les données apprises ».
- **Empreinte de la phrase** : chaque record porte le CRC-32 du texte. Un fichier de phrases révisé qui réutilise un numéro ne fait pas courir contre le temps d'un autre texte. Toute retouche, même de ponctuation, oublie le record : plus simple et plus sûr que de décider ce qui change la frappe. Les records périmés sont purgés à l'ouverture du jeu.
- **AZERTY et QWERTY** entrent dans la clé, sauf en grille alphabétique : les temps d'un ordre des lettres ne disent rien de l'autre.
- **Clavier physique refusé** dans le champ d'entraînement et de jeu, sur les seuls périphériques non virtuels : sans cela, un record « grille alphabétique » se taperait sur un clavier Bluetooth.
- **Socle commun** : `PracticeActivity` porte le champ protégé, le choix du clavier et les règles de disposition, partagés par l'entraînement et le jeu.
## Phrases d'entraînement : sélection gloutonne sur la couverture des touches (2026-12-30)

**Constat.** L'écran d'entraînement (issue #107) fait recopier des phrases pour calibrer les frappes et mesurer la vitesse par disposition ; d'après NC2, l'entraînement ne sert qu'au démarrage à froid (une centaine de mots). L'ordre des phrases compte donc : les premières doivent couvrir le clavier au plus vite.

**Décision.** 200 phrases par langue (fr, en, es, nl) tirées des corpus Tatoeba déjà gérés par `tools/` et versionnées dans `ime/src/main/assets/training/<langue>.tsv` (une ligne `identifiant<TAB>phrase`, ordre de sélection, CC BY 2.0 FR, attribution dans `NOTICE`). Sélection gloutonne : gain d'une phrase = 10 × somme des poids de rareté des lettres a–z nouvelles + 100 × nombre de paires de touches voisines nouvelles sur les trois grilles (AZERTY, QWERTY du moteur, grille alphabétique du mode extrême, géométrie lue dans `engine`, jamais copiée) ; poids de rareté = 100 + 900 × (fmax − f) / fmax sur la présence dans le bassin ; départage par plus petit identifiant ; bassin trié par identifiant. Voisinage : mêmes rangées aux rectangles qui se touchent, ou rangées adjacentes avec chevauchement horizontal strictement positif (ε = 10⁻⁴). Filtres structurels : 4 à 9 mots, 20 à 60 caractères, phrase complète, ponctuation simple, sans chiffre ni URL, sans nom propre probable (majuscule hors début de phrase, « I » anglais excepté), mots connus de la liste de la langue ; sujets sensibles (sexe, violence, insultes, mort, religion, politique) exclus par des listes de mots par langue dans le code (`BannedWords`) ; 60 phrases exclues après relecture manuelle, par identifiant motivé (`ExcludedSentences`). Anti quasi-doublons : un même mot d'au moins 4 lettres ne peut apparaître que dans 2 phrases choisies (`MAX_WORD_REPEATS`, repli déterministe si le bassin est épuisé). Le texte distribué est celui du corpus, apostrophes et espaces normalisées par `PhraseRules.clean`.

**Mesure** (rapport complet : `docs/analysis/E1-phrases-entrainement.md`). Les 26 lettres sont couvertes dès les 10 premières phrases dans les quatre langues. Paires voisines couvertes après 10 / 50 / 200 phrases : fr 26→35/44 (AZERTY), en 28→40/44, es 22→26/44, nl 27→36/44 ; la couverture plafonne dès 50 phrases car les paires restantes n'apparaissent dans aucune phrase admissible (lettres rares de la langue) ou seulement dans des phrases bloquées par le plafond anti quasi-doublons, qui coûte au plus 2 paires sur les 50 premières mais environ 9 paires à 200 (fr AZERTY 44→35) : compromis assumé, les sessions réelles sont courtes. Deux exécutions de `:tools:buildTrainingPhrases` donnent des fichiers identiques octet pour octet.

**Limites.** Le plafond des paires dépend du bassin filtré, pas de la sélection ; la rareté est mesurée sur la présence dans le bassin, pas dans la langue en général. Les filtres de mots interdits sont imparfaits par nature (formes fléchies manquantes) ; la relecture manuelle corrige ce qui passe entre les mailles, au prix d'une itération à chaque ajout de mot.

**Alternatives écartées.** Tirage aléatoire pondéré (couverture des 10 premières phrases non garantie) ; sélection par programmation linéaire (dépendance nouvelle interdite, gain marginal) ; phrases synthétiques (hors licence Tatoeba, moins naturelles).

## 2026-12-30 — « Mots qui tombent » : partie courte, une seule allure, peu de données (#109)

- **Mots des phrases du projet**, déjà relues : ni dictionnaire personnel, ni contacts, ni nouvelle liste à filtrer. Apostrophes, traits d'union, chiffres et noms propres reconnaissables sont écartés pour que « les lettres à taper » soient sans ambiguïté.
- **Premières lettres distinctes** à l'écran : la première frappe désigne la cible, sans choix à faire ni curseur.
- **Rareté** : poids d'un mot = moyenne de la racine de (lettres du lot / occurrences de la lettre). La racine évite que trois mots en w ou k reviennent sans cesse ; les huit derniers mots sont évités.
- **Une seule allure pour tous les mots** : deux mots ne se rattrapent pas, et l'adaptation reste douce (+0,04 par réussite, −0,15 par mot manqué, bornes 0,7 à 1,5). Écarté : une vitesse par mot.
- **Validation automatique** dès la dernière lettre ; l'espace sert à abandonner un mot entamé. Plusieurs lettres d'un coup sont refusées, comme à l'entraînement.
- **Pas de temps réel dans le moteur** : pas de temps injecté, plafonné à 100 ms, et graine injectée. Une application figée ou un écran éteint ne coûte pas de vie.
- **Sans chute** quand les animations sont coupées ou sous TalkBack, plutôt qu'un délai à tenir : pas de score gardé, faute de pouvoir le comparer.
- **Vitesse non mémorisée** (lente par défaut) : une donnée de moins ; elle survit à la rotation.
- **Stockage** : un entier par disposition, langue et vitesse, et les badges ; ni mot, ni temps, ni date, ni historique. Même fichier que l'entraînement, donc déjà effacé avec les données apprises.
- **Paysage** : compteurs sous les boutons dans la colonne latérale, pour que « Pause » et « Quitter » restent au-dessus du clavier.

## 2026-12-30 — « Mots qui tombent » : corrections de revue (#109)

- **Langue du système** lue par `SystemLocales` seulement. Depuis Android 13, `Resources.getSystem()` peut porter la langue d'application et changer pendant la vie du processus : disposition affichée et clé des scores pouvaient différer. Les scores sont rangés sous la disposition que le service publie.
- **Décompte** : les lettres y sont ignorées. Sinon, enchaîner pause et reprise permettait de finir une partie sans qu'aucun mot ne tombe.
- **Après un mot visé manqué** : saisie ignorée 400 ms de temps de jeu, avec un message. Écarté : attendre une espace, que le jeu ne demande pas.
- **Frappe suivant un mot détruit** : le clavier compose encore ce mot tant que la position du curseur ne lui est pas revenue. Le moteur retire ce préfixe plutôt que de redémarrer la saisie (asynchrone aussi, et qui remettrait le clavier à zéro). Constaté à la lecture du code, non reproduit sur appareil.
- **Place** : sous 2,4 lignes visibles, passage sans chute plutôt que blocage du paysage ou défilement. Les mots en trop sont retirés et décomptés, pour que la partie garde 20 mots.

## 2026-12-30 — « Mots dictés » : voix hors ligne, homophones écartés, accents non exigés (#110)

- **Synthèse vocale du système**, voix installée et sans réseau uniquement : ni dépendance, ni permission, ni téléchargement par nous. Android 11+ exige l'élément `<queries>` `TTS_SERVICE` pour voir le moteur ; `ManifestTest` vérifie qu'il est seul.
- **Homophones écartés** plutôt qu'acceptés : accepter les homophones demande de savoir lesquels conviennent à la phrase, et récompenserait « verre » pour « vert ». Une liste par langue, courte et large, non exhaustive ; la phrase dite et affichée lève le reste. Écarté : un dictionnaire phonétique (nouvelles données, licence à classer).
- **Mot, phrase, mot** : le premier pour commencer à écrire, la phrase pour le sens, le dernier pour se souvenir duquel il s'agit. Le mot est masqué à l'écran, et un mot présent deux fois dans la phrase n'est pas dicté.
- **Accents non exigés** : la correction est coupée dans ce champ ; la bonne orthographe est montrée. Cela vaut aussi pour « ñ ».
- **Chronomètre** à partir de la fin de la prononciation (`UtteranceProgressListener` sur la dernière partie). Répondre avant donne le bonus entier.
- **TalkBack** : pas de voix automatique, et 0,9 s après « Réécouter », pour que les deux voix ne se couvrent pas. Délai choisi, non mesuré sur appareil.
- **Gardes** : 8 s au démarrage du moteur, 30 s par prononciation, pour qu'un moteur muet ne laisse pas l'écran en attente.
- **Pas d'alternative écrite** au son : afficher le mot en ferait un autre exercice ; « Bats ton record » est proposé à la place.
- **Aides du clavier** conservées : le jeu s'écrit avec le vrai clavier, même si son adaptation peut souffler une lettre.
## 2026-12-30 — « Mots qui tombent » : seconde revue (#109)

- **Paysage** : une seule ligne réservée aux messages, et le manque de place est mesuré jusqu'au champ. À 100 % sur l'émulateur, la chute et le score passent ; à 200 %, repli sans chute. « Pause » et « Quitter » côte à côte, sinon « Manqué : … » passe sous le clavier.
- **Pause** : mots masqués. « En pause » les recouvrait quand la surface est basse, et une pause longue permettait de les lire.
- **Rotation** : la partie n'est pas perdue d'office ; l'avertissement précède « Reprendre », et revenir en portrait conserve le score.
- **Locale du système** : suivie en entier (`SystemLocaleTracker`), au même endroit pour le changement de configuration et l'ouverture d'un champ. L'espagnol et le néerlandais ne deviennent jamais la langue de départ par la seule langue du système (règle existante de `LexiconLanguage.choose`), inchangé ici.
- **« Bats ton record »** : même règle que le jeu (`PlayedLetters`).

## 2026-12-30 — Langues du système : une seule voie (#109, fusion de #81)

- `followSystemLocale()` compare toute la liste des langues du système, et non la seule première : la variante anglaise suit la première locale anglaise, qui peut être secondaire.
- Les lectures de #81 (`englishVariant()`, `englishVariantChoice()`) passent par `SystemLocales` ; `Resources.getSystem()` peut porter la langue d'application depuis Android 13.

## 2026-12-30 — « Mots dictés » : corrections de revue (#110)

Remplace, dans la première entrée #110, le chronomètre « à partir de la fin de la prononciation » et son bonus entier avant la fin.

- **Voix revérifiée avant chaque prononciation** : le choix fait au démarrage ne tient pas si le moteur est remplacé, et il parlerait alors avec sa voix par défaut. `tts.voice` doit porter le nom choisi, installée et sans réseau ; sinon nouveau choix, sinon échec expliqué. La promesse reste bornée par ce que le moteur déclare.
- **Chronomètre** à la fin du mot seul (première partie de la prononciation) ou à la première écoute coupée : « Réécouter » avant la fin donnait un temps illimité avec bonus entier.
- **Volume nul** : rien n'est dit, pas de chronomètre. Un mot dont le chronomètre n'est pas parti vaut 100 points, sans bonus, sans quoi couper le son rendait le temps illimité.
- **Accords inaudibles** (phrases françaises 3459 et 3177) : mots écartés de la dictée plutôt que deux formes acceptées ; le corpus (#107) n'est pas touché. Relevé à la main sur les 200 phrases.
- **Graphies US et UK** acceptées en anglais avec la table de #81 ; table illisible, seule la graphie de la phrase vaut.

## 2026-12-30 — « Mots dictés » : départ du chronomètre au début du mot (#110)

Remplace, dans l'entrée « corrections de revue », le départ à la fin du mot seul.

- **Début du mot** (`onStart` de la première partie) : partir à sa fin donnait 100 points à 699 ms et 200 à 700 ms, un joueur rapide était puni. La base passe de 2 s à 3 s pour compenser la durée du mot (sur émulateur API 36, voix anglaise de Google, le mot dure de 0,66 à 0,96 s sur 10 mots, médiane 0,80 s ; non mesuré sur téléphone ni en français). Fin du mot puis fin de la prononciation en repli ; un seul départ par mot.
- **Message d'avant la sortie** (volume nul, son pris) : effacé au retour, sinon le chronomètre repartait avant la voix (vu sur émulateur).
- **Aucun son, aucun bonus**, même si une coupure a fait partir le chronomètre.
- **Retour pendant le mot** : le chronomètre attend la voix, qui le redit ; il repart aussi à son échec ou à la première lettre tapée, pour que l'attente ne donne pas un temps illimité. Le temps compté avant la sortie reste acquis. Limite admise : quitter et revenir laisse, à chaque fois, le court délai du démarrage de la voix pour réfléchir sans écrire.
- **Graphies indécises** : « cafté » (829656), « elle » (3300) et « explication » (12752851) écartées à leur tour.

## 2026-12-30 — Anglais britannique : quatre phrases américaines écartées, rechargement seulement si l'anglais sert (#143)

- **Phrases** : les quatre phrases à graphie américaine (`11956622`, `1399`, `1404`, `2079`) sont écartées en variante UK seulement, par `TrainingSentences.served`, sur la liste servie par l'entraînement et la course avec la variante du moment (`englishVariantFor(locales)`), pas au chargement. `en.tsv` reste inchangé (200 phrases US, records US intacts) ; `TrainingAssetsTest` vérifie que les numéros existent et portent la graphie attendue. « Mots qui tombent » et « Mots dictés » gardent la liste brute ; la dictée admet déjà les deux graphies (#110). Écarté : retirer les phrases du corpus (changerait la variante US et ses records), ou accepter la graphie américaine en UK (hors #107).
- **Records** : la clé d'un record (`g1`) porte la langue `en`, pas la variante ; en UK, les records des quatre phrases ne sont plus relus (choix des phrases, fantôme, meilleure course, badge ALPHABET calculé sur la liste servie) mais ne sont ni supprimés ni purgés (`purgeRecords` garde la liste brute), pour rester valables en US. Les records UK des autres phrases valent toujours ; les badges acquis ne sont pas retirés. Écarté : ajouter la variante à la clé ou purger en UK (perdrait les records US, changerait le format).
- **Rechargement** : `LoadedVariant.usesEnglish` reproduit le choix de base de `rebuildPredictors` (langue active chargée, sinon repli sur `fr`/`en`) ; `isOutdated(voulue, englishUsed)` ne juge la variante périmée que si l'anglais sert. `applySettings` vérifie la variante avant de reconstruire et n'appelle pas `rebuildPredictors` tout de suite si un rechargement part : le rappel de `loadDictionaries` reconstruit avec les nouveaux lexiques, sans installer un anglais d'ancienne variante (activé ou en repli). Avant le premier chargement, l'anglais est supposé pouvoir servir le repli s'il est actif ou si aucune langue active n'est embarquée. Écarté : rechargement inconditionnel (coût en frappe quand l'anglais est inactif), ignorer le repli (anglais chargé incohérent).
- **Limites** : non testé sur appareil ; le câblage Android (`PracticeActivity`, `NextglyphInputMethodService`) n'est couvert que par la compilation et les tests d'assets ; la règle de rechargement l'est par tests moteur.
- **Constat** : à 200 % (taille de texte du système), `drawKey` dessinait le libellé à sa taille en `sp` sans vérifier la largeur disponible. « ?123 » plus large que sa touche sortait de l'écran à gauche et passait sous la touche voisine ; les indices et verrous en coin (`smallPaint`) n'étaient pas ajustés non plus. `drawFittedLabel` (menus, disposition classique) et `drawSpace` réduisaient déjà leur texte avec un plancher `MIN_BAR_SCALE` de 0,6.
- **Réduction sans plancher pour les touches** : `LabelFit.scale(largeur disponible, largeur mesurée, plancher)` calcule le facteur dans `[0, 1]`. Le libellé principal (lettres, chiffres, symboles, `?123`, `ABC`, pavés, disposition classique) et le mot proposé sur l'espace n'ont pas de plancher : à 200 %, un plancher de 0,6 laisserait encore déborder `?123` sur une touche étroite. La largeur utile du libellé principal est celle de la touche moins 1 dp de chaque côté (`KEY_LABEL_MARGIN_DP`, en plus du retrait de 2 dp) ; celle du mot de l'espace est la largeur de la touche moins 3 dp de chaque côté (`SMALL_MARGIN_DP`) et celle des coins la largeur de la touche moins 9 dp au total (le coin garde sa marge droite d'origine de 6 dp, 3 dp restent à gauche). Les suggestions de la barre et les libellés des menus gardent le plancher de 0,6 (comportement existant).
- **Libellés en coin alignés à droite** : un seul helper `drawCornerLabel` sert au cadenas de saisie libre, au `⇪` de majuscule verrouillée et aux indices d'appui long ; `smallPaint` est remis à sa taille de base, mesuré, réduit au besoin, puis `drawSpace` rétablit l'alignement centré et la taille de base avant l'indicateur de langue.
- **Facteur animé et ligne de base** : pour une lettre, le facteur animé (`labelScale`, adaptation visuelle ou mode extrême) s'applique d'abord, puis la réduction ; la ligne de base est mise à l'échelle par le facteur animé et la réduction, à partir des lignes de base mémorisées (`letterBaseline`, `functionBaseline`). Sans réduction, le libellé principal et le mot de l'espace gardent le rendu d'avant ; le libellé en coin, aligné à droite sur la marge de 6 dp, est seulement décalé vers la gauche de la moitié de sa largeur.
- **Sans allocation pendant le dessin** : une seule mesure `Paint.measureText` par libellé tracé (sans plancher pour les touches et l'espace), puis réutilisation des `Paint` de la vue ; aucun `Paint`, `Rect`, `String` ni format créé dans `onDraw`, `drawKey` ou `drawSpace`. Les suggestions de la barre restent mesurées une seule fois dans `measureBar`, désormais via `LabelFit.scale(..., MIN_BAR_SCALE)`.
- **Utilitaire dans `ime`** : `LabelFit` est une fonction pure de géométrie d'affichage, testée par `LabelFitTest` (`HappyPath`, `ErrorCases`, `BoundaryValues`) comme `BottomInset` et `KeyStyle` ; elle n'a pas sa place dans le moteur, qui ne connaît pas le dessin du clavier.
- **Fonction totale** : largeur mesurée nulle, négative ou indéfinie (libellé vide) ou largeur disponible indéfinie : facteur 1 ; largeur disponible nulle ou négative : plancher ; plancher négatif ou indéfini traité comme 0 ; plancher supérieur à 1 ramené à 1 pour ne jamais agrandir un libellé.
- **Vérifications** : `LabelFitTest` (21 cas : 19 méthodes dont 2 paramétrées à deux valeurs) passe dans les deux variantes ; `:ime:testFdroidDebugUnitTest` et `:ime:testPlayDebugUnitTest` exécutent 405 tests par variante, avec 5 échecs sans rapport dans `AssetLexiconsPackTest` (suppression de dossiers temporaires sous Windows) ; `:ime:lintFdroidDebug`, `:ime:lintPlayDebug` et `:ime:assembleDebug` passent. Captures regardées sur l'émulateur API 36 (`nextglyph36`, 1080 × 2340, 440 dpi, 392 dp de large) : AZERTY et QWERTY à 100 % et 130 % (lettres, `?123`) ; à 200 %, AZERTY et QWERTY (lettres, symboles), AZERTY en majuscules verrouillées (`⇪` visible sur `?123` et `ABC`), disposition mot de passe en portrait, paysage AZERTY (lettres, symboles). Non vérifié sur téléphone physique ; ni 130 % en paysage, ni QWERTY en paysage ou en majuscules à 200 %, ni les pavés, la disposition PC ou les autres dispositions.
- **Limite admise** : un libellé très long à 200 % devient petit (par exemple un mot proposé sur l'espace) ; les zones tactiles et la hauteur des rangées ne changent pas, et TalkBack annonce toujours le libellé complet. À 200 %, un signe en coin et le libellé principal peuvent se chevaucher à l'intérieur de la touche (par exemple `%`/`‰`, `&`/`§`, `ABC`/`⇪`, `?123`/`⇪`) : chacun reste dans sa touche, mais le chevauchement n'est pas résolu ; à 100 %, ils restent distincts, et à 130 % un simple contact est possible sans gêne notable.

## 2026-12-31 — Libellés et signes en coin : plus de chevauchement (#142)

Remplace la limite admise de l'entrée #142 du 2026-12-30. Quand l'encre du libellé principal et celle du signe du coin se toucheraient, l'indice d'appui long cède la place (le menu reste) ; `⇪` et le cadenas, qui disent un état, restent et le libellé se réduit à leur gauche. L'encre est mesurée par `Paint.getTextBounds` dans un `Rect` réutilisé, sans allocation pendant le dessin. Écarté : comparer les boîtes `ascent`/`descent`, plus hautes que les signes, qui masqueraient des indices à 100 %. **Non vérifié à l'écran** (ni émulateur ni téléphone) : la règle est testée, le dessin ne l'est que par la compilation.
## 2027-01-01 — Indices du coin : position d'origine à 100 % (#142)

Vérification sur émulateur API 36 (1080 × 2340, portrait, texte à 100 %) : les indices `‰`, `§` et `¿` disparaissaient, alors que `main` les affiche. Deux causes : l'alignement à droite décalait chaque signe de la moitié de sa largeur vers le libellé principal, et l'écart de 1 dp masquait un indice dont l'encre ne touchait pas. Le signe est de nouveau centré à 6 dp du bord droit ; à texte non agrandi (`fontScale` ≤ 1), rien d'autre ne le déplace et l'indice ne cède la place qu'à un recouvrement des encres. À texte agrandi, il est rentré s'il dépasserait la touche (`LabelFit.cornerCenter`) et l'écart de 1 dp s'applique. Le 1 dp reste aussi pour `⇪` et le cadenas, où le libellé se réduit. Remplace « Non vérifié à l'écran » de l'entrée précédente.
## 2026-12-31 — Lisibilité des barres système en thème clair (#141)

### Contexte

Sur les écrans de Réglages, de Carte de frappe, d'Entraînement et des trois jeux, les icônes de la barre d'état restaient blanches sur fond clair, et la barre de navigation posait le même problème. Le bord à bord imposé depuis Android 15 (targetSdk 35+) pouvait aussi laisser défiler du contenu sous la poignée de navigation en paysage. Le projet cible le SDK 37 (minSdk 26), sans réglage clair/sombre : les activités suivent le mode jour/nuit du système. Les attributs de luminosité ne suffisent pas avant l'API 35 : `Theme.DeviceDefault.Light` hérite d'une barre de navigation noire et d'une couleur de barre d'état (`colorPrimaryDark`) qui ne garantit pas le contraste.

### Décision

- Les thèmes clair et sombre posent `windowLightStatusBar` (`true` / `false`) et `statusBarColor=@color/bar_background` (`#FFFFFF` / `#17181B`, contraste d'au moins 4,5:1 avec les icônes).
- `values-v27/` et `values-night-v27/`, qui remplacent entièrement les styles de base, reprennent ces attributs et ajoutent `windowLightNavigationBar` et `navigationBarColor`. Sur API 26, la navigation reste noire avec des icônes claires.
- À partir de l'API 35, les barres transparentes imposées ignorent les couleurs de fond : seuls les attributs de luminosité comptent.
- Réglages et Carte de frappe passent leur zone défilante à `clipToPadding=true`, pour que les insets réduisent la zone visible.
- Aucune dépendance ni permission nouvelle. `ThemeResourcesTest` vérifie les quatre styles, leurs parents, les couleurs, le contraste et le rognage.

### Mesures

- `ThemeResourcesTest` : 12 tests par variante, 0 échec. Les deux lints et `assembleDebug` passent. 396 tests par variante, dont 5 échecs, tous dans `AssetLexiconsPackTest` (nettoyage sous Windows de fichiers projetés par `FileChannel.map`), sans rapport avec le thème.
- `aapt2 dump resources` sur l'APK fdroid debug : couleurs et attributs présents dans les styles attendus.
- Émulateur API 36 : 24 captures (six écrans, portrait et paysage, clair et sombre), 4 vues de bas de page en paysage. Émulateur API 33 : Réglages et Carte de frappe en clair et en sombre.

### Limites

Aucun téléphone physique ni autre ROM. API 27 à 32 et 34 non vérifiées visuellement, API 26 non émulée.

### Alternatives écartées

- Ne régler que la barre d'état, ou ne compter que sur `windowLightNavigationBar` : icônes illisibles sur le fond hérité.
- Laisser `clipToPadding=false` : contenu traversé par la poignée en paysage.
- Marges fixes écran par écran : ne suivent ni les insets, ni la rotation, ni les découpes.

## 2026-12-30 — Libellés de touches : tenir dans la touche à texte agrandi (#142)

- **Constat** : à 200 % (taille de texte du système), `drawKey` dessinait le libellé à sa taille en `sp` sans vérifier la largeur disponible. « ?123 » plus large que sa touche sortait de l'écran à gauche et passait sous la touche voisine ; les indices et verrous en coin (`smallPaint`) n'étaient pas ajustés non plus. `drawFittedLabel` (menus, disposition classique) et `drawSpace` réduisaient déjà leur texte avec un plancher `MIN_BAR_SCALE` de 0,6.
- **Réduction sans plancher pour les touches** : `LabelFit.scale(largeur disponible, largeur mesurée, plancher)` calcule le facteur dans `[0, 1]`. Le libellé principal (lettres, chiffres, symboles, `?123`, `ABC`, pavés, disposition classique) et le mot proposé sur l'espace n'ont pas de plancher : à 200 %, un plancher de 0,6 laisserait encore déborder `?123` sur une touche étroite. La largeur utile du libellé principal est celle de la touche moins 1 dp de chaque côté (`KEY_LABEL_MARGIN_DP`, en plus du retrait de 2 dp) ; celle du mot de l'espace est la largeur de la touche moins 3 dp de chaque côté (`SMALL_MARGIN_DP`) et celle des coins la largeur de la touche moins 9 dp au total (le coin garde sa marge droite d'origine de 6 dp, 3 dp restent à gauche). Les suggestions de la barre et les libellés des menus gardent le plancher de 0,6 (comportement existant).
- **Libellés en coin alignés à droite** : un seul helper `drawCornerLabel` sert au cadenas de saisie libre, au `⇪` de majuscule verrouillée et aux indices d'appui long ; `smallPaint` est remis à sa taille de base, mesuré, réduit au besoin, puis `drawSpace` rétablit l'alignement centré et la taille de base avant l'indicateur de langue.
- **Facteur animé et ligne de base** : pour une lettre, le facteur animé (`labelScale`, adaptation visuelle ou mode extrême) s'applique d'abord, puis la réduction ; la ligne de base est mise à l'échelle par le facteur animé et la réduction, à partir des lignes de base mémorisées (`letterBaseline`, `functionBaseline`). Sans réduction, le libellé principal et le mot de l'espace gardent le rendu d'avant ; le libellé en coin, aligné à droite sur la marge de 6 dp, est seulement décalé vers la gauche de la moitié de sa largeur.
- **Sans allocation pendant le dessin** : une seule mesure `Paint.measureText` par libellé tracé (sans plancher pour les touches et l'espace), puis réutilisation des `Paint` de la vue ; aucun `Paint`, `Rect`, `String` ni format créé dans `onDraw`, `drawKey` ou `drawSpace`. Les suggestions de la barre restent mesurées une seule fois dans `measureBar`, désormais via `LabelFit.scale(..., MIN_BAR_SCALE)`.
- **Utilitaire dans `ime`** : `LabelFit` est une fonction pure de géométrie d'affichage, testée par `LabelFitTest` (`HappyPath`, `ErrorCases`, `BoundaryValues`) comme `BottomInset` et `KeyStyle` ; elle n'a pas sa place dans le moteur, qui ne connaît pas le dessin du clavier.
- **Fonction totale** : largeur mesurée nulle, négative ou indéfinie (libellé vide) ou largeur disponible indéfinie : facteur 1 ; largeur disponible nulle ou négative : plancher ; plancher négatif ou indéfini traité comme 0 ; plancher supérieur à 1 ramené à 1 pour ne jamais agrandir un libellé.
- **Vérifications** : `LabelFitTest` (21 cas : 19 méthodes dont 2 paramétrées à deux valeurs) passe dans les deux variantes ; `:ime:testFdroidDebugUnitTest` et `:ime:testPlayDebugUnitTest` exécutent 405 tests par variante, avec 5 échecs sans rapport dans `AssetLexiconsPackTest` (suppression de dossiers temporaires sous Windows) ; `:ime:lintFdroidDebug`, `:ime:lintPlayDebug` et `:ime:assembleDebug` passent. Captures regardées sur l'émulateur API 36 (`nextglyph36`, 1080 × 2340, 440 dpi, 392 dp de large) : AZERTY et QWERTY à 100 % et 130 % (lettres, `?123`) ; à 200 %, AZERTY et QWERTY (lettres, symboles), AZERTY en majuscules verrouillées (`⇪` visible sur `?123` et `ABC`), disposition mot de passe en portrait, paysage AZERTY (lettres, symboles). Non vérifié sur téléphone physique ; ni 130 % en paysage, ni QWERTY en paysage ou en majuscules à 200 %, ni les pavés, la disposition PC ou les autres dispositions.
- **Limite admise** : un libellé très long à 200 % devient petit (par exemple un mot proposé sur l'espace) ; les zones tactiles et la hauteur des rangées ne changent pas, et TalkBack annonce toujours le libellé complet. À 200 %, un signe en coin et le libellé principal peuvent se chevaucher à l'intérieur de la touche (par exemple `%`/`‰`, `&`/`§`, `ABC`/`⇪`, `?123`/`⇪`) : chacun reste dans sa touche, mais le chevauchement n'est pas résolu ; à 100 %, ils restent distincts, et à 130 % un simple contact est possible sans gêne notable.

## 2026-12-31 — Libellés et signes en coin : plus de chevauchement (#142)

Remplace la limite admise de l'entrée #142 du 2026-12-30. Quand l'encre du libellé principal et celle du signe du coin se toucheraient, l'indice d'appui long cède la place (le menu reste) ; `⇪` et le cadenas, qui disent un état, restent et le libellé se réduit à leur gauche. L'encre est mesurée par `Paint.getTextBounds` dans un `Rect` réutilisé, sans allocation pendant le dessin. Écarté : comparer les boîtes `ascent`/`descent`, plus hautes que les signes, qui masqueraient des indices à 100 %. **Non vérifié à l'écran** (ni émulateur ni téléphone) : la règle est testée, le dessin ne l'est que par la compilation.
## 2026-12-31 — Revue avant version : confidentialité, fiches des stores et logique des écrans

- **Constat** : la politique de confidentialité (24 décembre) et les réponses Play Console ne suivaient pas l'entraînement ni les jeux (#107 à #110) ; les écrans portaient des décisions non testées.
- **Documents** : `docs/PRIVACY.md` décrit les données de l'entraînement et des jeux et la transmission des mots dictés au moteur vocal du système ; `docs/PLAY-CONSOLE.md` et les fiches des stores mentionnent les jeux.
- **Logique des écrans** : les décisions (blocage du mode extrême, fantôme, chute, voix, temps des images, ligne du meilleur score) sont sorties des activités vers `nextglyph.engine.training.screen`, testées et soumises à PIT, sans changement de comportement.
- **Tests d'écrans** : les activités n'ont plus de logique propre, mais leur câblage (vues, cycle de vie Android, préférences, saisie) est éprouvé par 50 tests unitaires Robolectric dans `ime` : socle d'entraînement, course, dictée et chute. Robolectric `4.19-beta-1` (Apache-2.0, dépendance de test seulement) est la première version à fournir l'extension JUnit Platform (`org.robolectric:junit-platform`), indispensable au projet resté en JUnit 6 ; les ressources Android sont incluses dans les tests (`unitTests.isIncludeAndroidResources`), et l'image Android instrumentée est téléchargée de Maven Central au premier lancement (voir `docs/TESTING.md`). Les tests instrumentés ne tournent toujours pas en CI.
