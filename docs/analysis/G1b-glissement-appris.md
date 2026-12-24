# G1b : petit modèle de glissement entraîné par le projet

Issue #31, 23 décembre 2026. Suite de [G1](G1-glissement.md). Code : `tools/glide` (entraînement) et `nextglyph.tools.analysis.glide` (mesure). Rien n'est changé dans le clavier.

> Les poids de `tools/glide/model` sont depuis ceux de [G1c](G1c-glissement-francais.md). Ceux de cette mesure sont dans le commit `b4db8fc`.

## Question

Un petit modèle entraîné sur les vrais tracés du jeu FUTO (licence MIT) fait-il passer le critère de G1 ? Le critère n'a pas changé : le bon mot premier dans au moins **85 %** des cas et parmi les trois premiers dans au moins **94 %**, avec le mot précédent comme contexte.

## Verdict

**Atteint en anglais, pas en français.**

| Groupe | Tracés | Premier, G1 | Premier, modèle | Trois premiers, G1 | Trois premiers, modèle |
|---|---|---|---|---|---|
| Anglais, QWERTY | 46 645 | 83,6 % | **93,0 %** [92,5 ; 93,5] | 92,6 % | **97,6 %** [97,4 ; 97,9] |
| Français, AZERTY | 2 456 | 77,0 % | **80,5 %** [78,1 ; 83,0] | 88,0 % | **89,9 %** [87,6 ; 91,6] |
| Français, QWERTY | 488 | 76,0 % | **84,2 %** [79,6 ; 89,8] | 88,1 % | **93,4 %** [90,2 ; 97,0] |

Entre crochets : intervalle à 95 %, par rééchantillonnage des sessions entières. Les tracés, les exclusions, les lexiques et les bigrammes sont ceux de G1. En comptant les mots hors lexique comme des échecs, le premier choix est de 89,1 % en anglais et de 78,9 % en français AZERTY.

Sans contexte, l'anglais fait 92,9 % / 97,6 %, au niveau publié pour le modèle de FUTO sur le même corpus (92,9 % / 97,5 %, [arXiv 2606.25247](https://arxiv.org/pdf/2606.25247)). Lexique et filtrage diffèrent : c'est un ordre de grandeur.

## Pourquoi le français reste en retrait

Premier choix en français AZERTY, hors mots à apostrophe, selon le logarithme de la fréquence du mot dans notre lexique :

| Fréquence | Tracés | G1 | Modèle |
|---|---|---|---|
| moins de 1 | 58 | 24,1 % | 63,8 % |
| 1 à 5 | 205 | 44,4 % | 62,4 % |
| 5 à 8 | 529 | 66,4 % | 73,9 % |
| 8 à 11 | 420 | 73,8 % | 70,5 % |
| 11 et plus (mots courants) | 1 105 | 95,5 % | 93,8 % |

Le modèle aide beaucoup sur les mots rares et **recule un peu sur les mots courants**, justement ceux de tous les jours. L'explication la plus probable est que presque tous les tracés d'entraînement sont de l'anglais sur QWERTY : le modèle a appris des enchaînements de lettres anglais en même temps que des gestes. Les confusions vont dans ce sens (`qui` lu `qu'`, `partie` lu `paie`, `pour` lu `or`), mais aucune expérience ne l'isole encore.

Ce tableau a été calculé après la mesure, pour comprendre ; aucun réglage n'en vient.

## Entraînement

- **Données** : 921 066 tracés, dont 897 945 de `train.jsonl` (anglais QWERTY) et 23 121 de swipe-5 (autres dispositions et langues). 51 887 tracés de `dev.jsonl` pour la validation.
- **Séparation** : aucune saisie de `test.jsonl`, aucun tracé français, ni aucune autre saisie des mêmes sessions. L'anglais QWERTY de swipe-5 est réservé au réglage du décodeur.
- **Modèle** : 64 points du tracé en entrée, six blocs de convolutions dilatées, 417 122 paramètres. À chaque point, il note chaque touche d'après sa seule position. Il est entraîné avec la perte CTC, qui n'exige pas de savoir à quel instant chaque lettre est visée.
- **Variations** : miroirs, étirements et décalages appliqués ensemble au clavier et au tracé.
- **Durée** : 30 époques en 29 minutes sur une RTX 5070 Laptop. La validation ne progresse plus après la 25e. Le modèle lit alors 80 % des mots lettre à lettre, sans lexique.

Les poids et la bibliothèque de FUTO n'ont été ni utilisés ni téléchargés.

## Décodage

Le parcours du lexique, les fréquences, les bigrammes et l'élagage sont ceux de G1. Seul le coût change : la probabilité, donnée par le modèle, que le tracé écrive le préfixe. Les deux réglages (forfait par lettre 1,0 ; poids de la fréquence 0,7) viennent du jeu de développement anglais, où le premier choix passe de 76,2 % à 85,1 %. Ajouter le coût géométrique de G1 n'y gagnait que 0,2 point : écarté.

Les groupes de test ont été mesurés une seule fois avec ce modèle, après avoir figé les réglages. Une première exécution, interrompue avant d'écrire ses résultats, a été relancée à l'identique.

## Coût

| | Médiane | 95e centile |
|---|---|---|
| Anglais | 41 ms | 47 ms |
| Français AZERTY | 42 ms | 53 ms |

Mesure sur un fil d'une machine de développement. Environ 36 ms viennent du modèle, contre 4 à 7 ms en tout pour G1. Le S25 n'a pas été mesuré : la cible de 50 ms après le lever du doigt n'est **pas** acquise. Pistes : modèle plus étroit, ou calcul commencé pendant le tracé.

## Refaire la mesure

Entraînement : [`tools/glide/README.md`](../../tools/glide/README.md). Mesure avec les poids du dépôt, dans le même dossier de données que G1 :

```sh
./gradlew :tools:analyzeGlide -PglideData=<dossier> -PglideModel=<chemin absolu de tools/glide/model/glide.nggm>
```

Ajouter `-PglideGrid` pour la grille de réglage.

## Suite possible

1. **Second entraînement moins anglais** : ajouter des tracés simulés de mots français sur AZERTY et sur d'autres dispositions, régler sur l'allemand et l'espagnol, puis refaire la même mesure. C'est la piste qui vise directement l'écart constaté.
2. **Phrases françaises de tous les jours**, tracées sur un prototype : les phrases du jeu viennent surtout de Wikipédia.
3. Mesure de la latence sur le S25 avant tout code clavier.
