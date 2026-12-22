# G1 : décodeur de glissement mesuré sur des tracés réels

Issue #31, 22 décembre 2026. Code : `nextglyph.tools.analysis.glide`. Rien n'est changé dans le clavier.

## Question

Un décodeur écrit pour NextGlyph, fondé sur la seule **position** du tracé et sur les lexiques et bigrammes déjà embarqués, est-il assez bon pour la saisie par glissement ?

Critère fixé avant la mesure : le bon mot est premier dans au moins **85 %** des cas et parmi les trois premiers dans au moins **94 %**, avec le mot précédent comme contexte.

## Verdict

**Critère non atteint.** L'anglais s'en approche, le français en reste loin.

| Groupe | Tracés évalués | Personnes (sessions) | Premier | Trois premiers |
|---|---|---|---|---|
| Anglais, QWERTY (test swipe-1) | 46 645 | 687 | 83,6 % [82,3 ; 84,9] | 92,6 % [91,6 ; 93,4] |
| Français, AZERTY (swipe-5) | 2 456 | 25 | 77,0 % [73,4 ; 79,9] | 88,0 % [85,2 ; 90,5] |
| Français, QWERTY (swipe-5) | 488 | 9 | 76,0 % [70,3 ; 82,2] | 88,1 % [83,2 ; 93,3] |

Entre crochets : intervalle à 95 %, par rééchantillonnage des sessions entières. Le nombre de sessions est celui du fichier avant exclusions.

Repère publié sur le même corpus anglais, sans contexte ([arXiv 2606.25247](https://arxiv.org/pdf/2606.25247)) : SHARK2 80,1 % / 90,5 %, modèle neuronal de FUTO 92,9 % / 97,5 %. Sans contexte, notre décodeur fait 82,8 % / 92,1 %. Lexique et filtrage diffèrent : la comparaison donne un ordre de grandeur.

## Données

Jeu [swipe.futo.org](https://huggingface.co/datasets/futo-org/swipe.futo.org), licence MIT, révision `d71bf5fd7f45b3e7c2ed2d76a21b0dbd3b4ba566`. Les volontaires tracent des phrases imposées, surtout tirées de Wikipédia. Le jeu n'est ni versionné, ni distribué, ni téléchargé par la construction.

| Fichier | SHA-256 |
|---|---|
| `test.jsonl` | `d4e42e34ced1cae925a5ec94672bdaf48b4532598a1e39d72884f9c7b588721e` |
| `swipe-5/swipe5.jsonl` | `08f1a805dbfc4348959f088ef9f829cbcb41f76af33d3235b4932cb65e215555` |

Sont écartés : les tracés à deux doigts, les mots d'une seule touche (des appuis) et les mots hors lexique (4,2 % en anglais, 2,0 % en français AZERTY). En comptant ces derniers comme des échecs, le premier choix tombe à 80,1 % en anglais et 75,4 % en français AZERTY. Aucun autre filtre n'est appliqué : les tracés ratés restent dans la mesure. Écarter ceux qui s'éloignent du mot demandé ne change le résultat que de 0,3 à 0,7 point.

Pour refaire la mesure, placer dans un même dossier `test.jsonl`, `swipe5.jsonl`, `azerty.json` et `qwerty.json` (les deux derniers viennent de `swipe-5/layouts/`), puis :

```sh
./gradlew :tools:analyzeGlide -PglideData=<dossier>             # mesure
./gradlew :tools:analyzeGlide -PglideData=<dossier> -PglideGrid # réglage, sur le jeu de développement
```

Les chiffres ci-dessus utilisent les lexiques et bigrammes de l'APK v0.3.0 (`-PglideLexicons=<dossier>`).

## Méthode

Le tracé est ramené à 64 points à pas constant. Le décodeur parcourt le trie du lexique et aligne chaque préfixe sur le tracé par programmation dynamique :

- chaque point coûte le carré de sa distance au segment entre deux lettres ;
- chaque lettre atteinte coûte 3 fois le carré de sa distance au tracé, moins un forfait de 0,7 ;
- les lettres doubles, l'apostrophe et le trait d'union ne se tracent pas ;
- le score ajoute la fréquence du mot, puis le bigramme avec le mot précédent (λ = 0,7).

Aucun score de forme n'est calculé à part.

**Réglage.** Les poids ont été choisis sur les tracés anglais QWERTY de swipe-5, jamais sur les groupes de test.

**Réserve.** Une première version donnait 81,4 % en anglais et 75,4 % en français. L'examen des erreurs françaises a montré un biais contre les mots longs, d'où le forfait par lettre, les 64 points et la distance mesurée entre les points. Le poids des élisions a aussi été corrigé. Les poids ont ensuite été réglés de nouveau sur l'anglais, et les groupes de test ont été mesurés trois fois en tout. Les chiffres français peuvent donc être légèrement optimistes.

## Où sont les erreurs

| Longueur | Anglais QWERTY, premier / trois premiers | Français AZERTY, premier / trois premiers |
|---|---|---|
| 2 et 3 lettres | 90,3 % / 96,1 % | 93,7 % / 97,4 % |
| 4 à 6 lettres | 77,5 % / 90,2 % | 69,6 % / 85,3 % |
| 7 lettres et plus | 82,6 % / 90,8 % | 63,8 % / 79,3 % |

- **Mots rares.** En français AZERTY, les mots courants (logarithme de la fréquence d'au moins 11) sortent premiers dans 95 % des cas, et les plus rares (moins de 1) dans 22 %. Nos fréquences viennent de sous-titres de films, alors que les phrases tracées viennent de Wikipédia : des mots comme `Mexique` ou `Manchester` y sont au plancher. Un texte de tous les jours devrait mieux se comporter, mais cette mesure ne le prouve pas.
- **Élisions.** `l'armement`, `d'inversion` : 50 % en premier choix sur 139 tracés.
- **Contexte.** Le mot précédent apporte 0,8 point en anglais et 0,1 en français.
- **Personnes.** En français AZERTY, le premier choix va de 17 % à 89 % selon la session, avec une médiane de 78 %.

## Coût

| | Médiane | 95e centile |
|---|---|---|
| Anglais | 4,4 ms | 7,4 ms |
| Français AZERTY | 6,7 ms | 14,7 ms |

Mesure sur un fil d'une machine de développement, après échauffement. Le S25 n'a pas été mesuré ; la cible est de 50 ms après le lever du doigt. Élargir fortement l'élagage change le premier choix de moins de 0,1 point.

## Suite possible

Le décodeur de position dépasse le repère SHARK2, mais les réglages essayés plafonnent. Deux mesures restent utiles avant d'écrire le clavier :

1. entraîner un petit modèle sur le jeu FUTO, dont la licence MIT le permet, et le combiner à ce décodeur ;
2. mesurer sur des phrases françaises de tous les jours, tracées sur un prototype.
