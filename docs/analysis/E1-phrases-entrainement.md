# E1 — Phrases d'entraînement (issue #107)

Couverture des lettres et des paires de touches voisines par les 200 phrases d'entraînement par langue (`ime/src/main/assets/training/{fr,en,es,nl}.tsv`), produite par `:tools:buildTrainingPhrases` à la génération du 2026-12-30 (corpus Tatoeba figés par empreinte, listes de mots de `buildWordLists`).

## Méthode

- **Sélection gloutonne** (`GreedySelector`) : à chaque tour, la phrase retenue maximise `10 × Σ(poids de rareté des lettres a–z nouvelles) + 100 × (nombre de paires de touches voisines nouvelles sur les trois grilles)` ; poids de rareté d'une lettre = `100 + 900 × (fmax − f) / fmax`, où `f` est sa fréquence de présence dans le bassin filtré ; départage par plus petit identifiant Tatoeba ; bassin trié par identifiant. L'ordre du fichier est l'ordre de sélection : les premières phrases servent aux sessions courtes.
- **Anti quasi-doublons** : un même mot d'au moins 4 lettres ne peut apparaître que dans 2 phrases choisies (`MAX_WORD_REPEATS`), pour éviter les séries du type « stoel » ou « Maak je geen zorgen » en néerlandais ; si plus aucune phrase du bassin ne respecte le plafond, il est ignoré (repli déterministe).
- **Grilles** : AZERTY et QWERTY du moteur (`KeyboardLayouts`) et grille alphabétique du mode extrême (`ExtremeLayouts`), géométrie lue depuis `engine` (aucune copie). Deux touches sont voisines si elles sont sur la même rangée avec des rectangles qui se touchent, ou sur deux rangées adjacentes avec un chevauchement horizontal strictement positif (ε = 10⁻⁴) ; la grille alphabétique compte exactement 40 paires.
- **Filtres** (`PhraseRules`) : 4 à 9 mots, 20 à 60 caractères, phrase complète, ponctuation simple, sans chiffre ni URL, sans nom propre probable (majuscule hors début de phrase, « I » anglais excepté), mots connus de la liste de mots de la langue ; sujets sensibles (sexe, violence, insultes, mort, religion, politique) exclus par des listes de mots par langue dans le code ; 60 phrases exclues après relecture manuelle (`ExcludedSentences`). Le texte des phrases est celui du corpus, apostrophes et espaces normalisées par `PhraseRules.clean`.

## Bassins après filtres

| Langue | Phrases lues | Distinctes | Exclues à la main | Candidates |
|---|---|---|---|---|
| fr | 730 700 | 729 355 | 24 | 350 086 |
| en | 2 041 097 | 2 041 026 | 9 | 806 751 |
| es | 444 181 | 444 181 | 16 | 185 220 |
| nl | 201 728 | 201 728 | 11 | 100 530 |

Motifs de rejet (fr) : longueur 150 697, caractère interdit 31 725, forme 2 357, nombre de mots 85 413, nom propre probable 58 589, mot interdit 10 242, mot inconnu 40 222.

## Couverture des lettres a–z (sur 26)

| langue | 10 phrases | 50 phrases | 200 phrases |
|---|---|---|---|
| fr | 26/26 | 26/26 | 26/26 |
| en | 26/26 | 26/26 | 26/26 |
| es | 26/26 | 26/26 | 26/26 |
| nl | 26/26 | 26/26 | 26/26 |

Les 26 lettres sont couvertes dès les 10 premières phrases dans les quatre langues : une session courte frappe déjà tout l'alphabet.

## Paires de lettres voisines couvertes (sur le total de la grille)

| langue | grille | 10 phrases | 50 phrases | 200 phrases |
|---|---|---|---|---|
| fr | azerty | 26/44 | 35/44 | 35/44 |
| fr | qwerty | 30/53 | 41/53 | 41/53 |
| fr | alphabetique | 22/40 | 32/40 | 32/40 |
| en | azerty | 28/44 | 40/44 | 40/44 |
| en | qwerty | 34/53 | 47/53 | 47/53 |
| en | alphabetique | 25/40 | 37/40 | 37/40 |
| es | azerty | 22/44 | 26/44 | 26/44 |
| es | qwerty | 24/53 | 31/53 | 31/53 |
| es | alphabetique | 20/40 | 23/40 | 23/40 |
| nl | azerty | 27/44 | 36/44 | 36/44 |
| nl | qwerty | 33/53 | 45/53 | 45/53 |
| nl | alphabetique | 24/40 | 34/40 | 34/40 |

## Lecture

- La couverture des paires plafonne dès 50 phrases : les paires restantes n'apparaissent dans aucune phrase admissible du bassin (lettres rares de la langue, comme le `k` et le `w` espagnols, qui n'entrent dans aucune paire couverte), ou seulement dans des phrases rendues inéligibles par le plafond anti quasi-doublons. Ce plafond coûte 2 paires au maximum sur les 10 et 50 premières phrases (par exemple fr AZERTY 28 → 26 à 10 phrases) mais environ 9 paires à 200 phrases (fr AZERTY 44 → 35) : un compromis assumé pour la variété du texte tapé, la couverture à court terme (celle des sessions réelles) restant proche.
- L'espagnol couvre moins de paires que les autres langues, surtout sur AZERTY : son bassin (185 220 candidates) est le plus petit après le néerlandais et ses phrases n'utilisent pas certaines combinaisons.
- Sur les 10 premières phrases, entre 50 % et 64 % des paires de chaque grille sont déjà couvertes ; l'ordre glouton remplit d'abord les lettres (objectif à poids 10 par lettre rare), puis les paires (poids 100 par paire nouvelle, sommé sur les trois grilles).

## Reproductibilité

`./gradlew :tools:buildTrainingPhrases` (données de `tools/data/sources.json` déjà téléchargées par `fetchData`). Deux exécutions successives produisent des fichiers identiques octet pour octet (vérifié par empreinte SHA-256 le 2026-12-30). Le test `VersionedTrainingPhrasesTest` relit les quatre fichiers versionnés et vérifie le format, l'unicité des identifiants, les filtres structurels, l'absence des phrases exclues à la main, l'UTF-8 strict et les fins de ligne LF.
