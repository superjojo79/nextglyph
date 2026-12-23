# LM4 : le modèle neuronal juge la correction automatique (#105)

Question : sur les hypothèses du décodeur à canal bruité (#104), le modèle neuronal décide-t-il mieux que le bigramme, sans changer plus de mots à tort ?

## Méthode

- Commande : `./gradlew :tools:analyzeLmJudge -PjudgeSentences=1000` (code : `tools/src/main/kotlin/nextglyph/tools/lm/JudgeAnalysis.kt`, résultats complets dans `tools/build/analysis/LM4-results.md`). Il faut les modèles dans `tools/build/data`.
- Phrases Tatoeba de la partition de test (le modèle est entraîné sur Wikipédia), FR (AZERTY), EN et ES (QWERTY). Utilisateur simulé de NC2 : frappes gaussiennes (σ réel 0,25 et 0,35), lettres sautées, frappes en trop, inversions. Les mots précédents sont justes.
- Fautes : textes tapés qui ne sont pas un mot. « Hors lexique » : mots absents du lexique tapés sans faute, sur cinq fois plus de phrases.
- L'avis du modèle est supposé arrivé avant l'espace.

## Trois façons de combiner

1. **Reclasser les hypothèses à masse constante** (comme la barre : `ln p + λ · ln P`) : gain de moins d'un point de corrections, pour tous les λ de 0,3 à 1,3. La confiance face à « voulu tel quel » ne peut pas monter. Écartée.
2. **Modèle à la place du bigramme dans cette même formule** : même limite. Écartée.
3. **Mélanger les a priori**, `(1 − α) · P(mot) + α · P(mot | phrase)`, « voulu tel quel » inchangé : retenue avec α = 0,5. À α = 1, quelques corrections de plus, mais le bon mot en tête recule en anglais (96 % → 92-94 % à une faute).

## Résultat : espace du moteur complet, prudence normale

Corrigés juste / changés à tort. « Avant » : second avis neuronal activé, sans juge.

| Langue, σ | 1 faute : avant | 1 faute : avec juge | 2 fautes : avant | 2 fautes : avec juge | Hors lexique changés : avant → avec juge |
|---|---|---|---|---|---|
| FR 0,25 | 42,0 % / 0,20 % | **63,9 %** / 0,26 % | 27,8 % / 1,22 % | **48,0 %** / 1,22 % | 2,59 % → 2,59 % (116 mots) |
| FR 0,35 | 39,3 % / 0,16 % | **59,9 %** / 0,21 % | 25,6 % / 0,93 % | **42,5 %** / 0,85 % | 2,44 % → 2,44 % (41) |
| EN 0,25 | 44,0 % / 0,22 % | **64,9 %** / 0,22 % | 33,9 % / 0,33 % | **50,0 %** / 0,33 % | 1,51 % → 2,41 % (332) |
| EN 0,35 | 42,3 % / 0,05 % | **64,8 %** / 0,05 % | 29,1 % / 0,27 % | **47,0 %** / 0,18 % | 0,70 % → 0,70 % (143) |
| ES 0,25 | 40,0 % / 0,37 % | **57,3 %** / 0,31 % | 31,4 % / 1,04 % | **46,8 %** / 0,52 % | 2,23 % → 2,23 % (583) |
| ES 0,35 | 35,8 % / 0,14 % | **52,2 %** / 0,14 % | 22,2 % / 0,55 % | **38,3 %** / 0,47 % | 0,73 % → 0,73 % (275) |

Trois fautes ou plus restent hors de portée du décodeur (distance 2). Les mots hors lexique changés à tort viennent surtout des coupures d'espace et des complétions (NC3) ; le juge en ajoute 3 sur 332 en anglais à σ = 0,25.

## Limites

- Utilisateur simulé, phrases courtes et propres (Tatoeba) : plafond optimiste. À vérifier sur le téléphone avec les compteurs de ⌫ et de corrections annulées (§19).
- Sur le téléphone, l'avis est calculé à part et attend que les doigts soient levés : une espace tapée avant lui suit le décodeur seul. Le gain réel est au plus celui mesuré.
- Coût : jusqu'à vingt mots de plus à évaluer par frappe quand le texte n'est pas un mot, hors du fil de saisie. Non mesuré sur le S25.
- Mesure monolingue : en saisie bilingue, seuls les mots de la langue de la phrase sont jugés.
- Le seuil est resté celui de la prudence ; α a été choisi sur ces mêmes phrases parmi six valeurs, dont les résultats sont proches de 0,3 à 0,7.
