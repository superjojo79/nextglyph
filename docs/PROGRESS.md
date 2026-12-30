# Avancement

Suivi tenu par l'orchestrateur. Jalons définis au §16 de la [spécification](SPEC.md) ; décisions dans [DECISIONS.md](DECISIONS.md).

## Jalons

| Jalon | État |
|---|---|
| Socle (dépôt, CI, convention de tests, protection de `main`) | Terminé |
| M0 — données, lexique, analyse, prototype | Terminé (2026-11-19) |
| M1 — premier IME Android | Terminé (2026-11-19) |
| M2 — saisie complète (validation, ponctuation, bilinguisme) | Terminé (2026-11-19) |
| M3 — profils de saisie (mot de passe, pavés, e-mail, URL, disposition classique) | Terminé côté moteur et IME (2026-11-19) ; panel d'applications tierces à faire |
| M4 — apprentissage, contacts, réglages, accessibilité | Fait (2026-11-19), vérifié sur émulateur sauf TalkBack (absent de l'image) |
| M5 | En cours (mené par l'utilisateur) ; publication préparée (§18, [PUBLISHING.md](PUBLISHING.md)) : signature, build reproductible, release sur tag, métadonnées fastlane, politique de confidentialité |

## M0 — bilan

| Livrable | PR |
|---|---|
| Sources FR/EN, licences, `:tools:fetchData` | #2 |
| Prototype web (`prototype/`) | #3 |
| Lexique binaire du moteur (`nextglyph.engine.lexicon`) | #4 |
| Listes de mots et corpus d'évaluation (`:tools:buildWordLists`) | #5 |
| Lexiques binaires et données du prototype (`:tools:buildLexicons`, `:tools:exportPrototypeData`) | #7 |
| Analyse de corpus et recalibrage de la spec ([rapport](analysis/M0-corpus.md)) | #8 |

Chiffres clés : `fr.nglx` 5,97 Mio (454 057 clés), `en.nglx` 1,31 Mio (130 735 clés), `distribution` ≈ 2 µs. Validation par espace : 2,10 % (FR) et 1,62 % (EN) de fausses validations à 5 % de fautes, après modification du §5.5.

## M1 — bilan

| Livrable | PR |
|---|---|
| Squelette de l'IME, modèle de disposition, job CI Android | #6 |
| Cœur adaptatif (poids, solveur, gel, décodeur) et intégration dans l'IME | #10 |
| Rangée 3 à 0,9 u (32 dp minimum, §13) | #11 |

Vérifié sur émulateur Android 16 (AZERTY et QWERTY) : adaptation visible après quelques lettres ; marge sous la barre de navigation corrigée à cette occasion. Coût par frappe ≈ 3 µs (budget 1 ms). APK de debug 8,7 Mo.

## M2 — tâches

| Tâche | État | PR |
|---|---|---|
| Prédiction : ensemble de lexiques, candidats, bilinguisme, validation par espace (`nextglyph.engine.predict`) | En cours | — |
| Édition : ponctuation, typographie française, majuscules (`nextglyph.engine.edit`) | En cours | — |
| Intégration IME : session de saisie (`nextglyph.engine.session`), barre de suggestions et de ponctuation, libellé de l'espace, bilinguisme, couche `?123`, accents, profils texte | Fait (vérifié sur émulateur) | — |
| Séparation de `fr.nglx` par licence (`fr-lexique.nglx`, `fr-dicollecte.nglx`) | Fait | — |

## M3 — tâches

| Tâche | État | PR |
|---|---|---|
| Moteur : `InputProfileResolver`, `SpecialLayouts`, `DecimalSeparatorPolicy` (`nextglyph.engine.profile`) | Fait | #15 |
| IME : profils à chaque champ (`FieldKeyboard`), mot de passe sans lecture du champ (`⇧` explicite, `KEYCODE_DEL`), pavés numérique / téléphone / date-heure / PIN, séparateur décimal vérifié, disposition classique (§4), libellé de `↵` | Fait (vérifié sur émulateur) | — |
| Panel « Champs de test » (debug) et `docs/FIELD-TESTS.md` | Fait (25 cas sur Android 16) | — |
| Test instrumenté : aucune écriture après une saisie en mot de passe (§15.2) | Fait (local, hors CI) | — |
| Panel d'applications tierces et de pages web (§15.3) | À faire | — |

Constats sur Android 16 : un `EditText` `numberDecimal` refuse la virgule en `fr-FR` (repli sur le point, appris par champ) ; les champs signés refusent le signe moins U+2212 (la touche insère `-`).

## M4 — tâches

| Tâche | État | PR |
|---|---|---|
| Moteur : dictionnaire personnel, refus persistants, modèle spatial, contacts, fichier d'état (`nextglyph.engine.learn`, `.contacts`) | Fait | #17 |
| Session : `PredictionStack`, `SessionLearning`, `ContactContext.read`, réglages d'édition à chaud | Fait | — |
| IME : persistance atomique en arrière-plan (`LearnedStore`), suppression d'un mot par appui long | Fait (vérifié sur émulateur) | — |
| IME : contacts (`READ_CONTACTS` optionnelle, explication, `ContentObserver`, effacement) | Fait (vérifié sur émulateur) | — |
| IME : réglages du §14 (sauf variante anglaise et aperçu, sans objet), export / import TSV, effacement | Fait (vérifié sur émulateur) | — |
| IME : accessibilité (nœuds virtuels, annonces, contour du focus, contrastes testés) | Fait ; nœuds vérifiés par `uiautomator`, TalkBack non disponible sur l'émulateur | — |
| Retour haptique | Fait ; non ressenti sur l'émulateur (pas de vibreur) | — |
| IME : langue de l'interface au choix (#47) ; résumé et explication (i) pour chaque réglage (#48) | Fait ; non vérifié sur émulateur (build `ime` impossible dans l'environnement de rédaction) | — |
| Zones de frappe des touches de fonction (espace, `↵`, `⌫`, `?123`), frontières personnalisées, indicateur dans les réglages (issue #30) | Fait (moteur testé, IME vérifié par la CI) ; à valider sur le terrain | — |
| Carte de frappe : densité, décalages appris et erreurs par touche, compteurs seuls (issue #46, §15.5) | Moteur fait et testé ; écran IME écrit sans compilation locale (à vérifier par la CI) | — |
| Classement des corrections : score spatial des substitutions (position réelle des frappes), accents (`ca` → `ça`, bilinguisme pondéré), écart avec le 2ᵉ candidat dans « Prudence » (issue #53) | Fait (moteur testé, mesures `docs/analysis/M2-engine.md` §9) ; à valider sur le terrain (taux d'annulation, §15.4) | — |
| Prédiction du mot suivant (issue #51) : modèles de bigrammes et trigrammes appris sur Tatoeba (`fr.ngrm`, `en.ngrm`), trois mots dans la barre après une validation, réglage « Prédiction du mot suivant » | Fait (moteur et outils testés, mesures `docs/analysis/M51-ngrams.md`) ; IME écrit sans compilation locale (à vérifier par la CI) ; à valider sur le terrain | — |
| Contexte de la correction (issue #55) : `a`/`à`, `ou`/`où`, `la`/`là`, `du`/`dû`, `ces`/`ses`, `et`/`est` décidés par le mot précédent (zone des confusions du modèle de mot suivant, format v2), aucune correction des sigles ni des mots collés à `@` `/` `_` `.` ; filtre et adresse postale sans validation par espace | Fait (moteur et outils testés, mesures `docs/analysis/M55-context.md`) ; aucun changement de l'IME ; à valider sur le terrain | — |
| Erreurs d'espace (issue #52) : espace tapée sur `n`/`b`/`v`/`c` près de la barre d'espace, mots collés (`jesuis`), espace en trop (`ordina teur`), départagés par les bigrammes ; annulation par ⌫, refus appris | Fait (moteur et outils testés, mesures `docs/analysis/M52-spaces.md`) ; aucun changement de l'IME ; à valider sur le terrain (taux d'annulation, §15.4) | — |
| Mise à jour des dictionnaires (issue #62) : paquet signé ECDSA P-256 (`nextglyph.engine.pack`), variantes `fdroid` / `play`, section « Dictionnaires » des réglages (navigateur, import, retour à l'origine, recherche en ligne sur opt-in pour `play`) | Moteur testé ; IME écrit sans compilation locale (à vérifier par la CI) | #62 |
| Tiroir `>` de la barre (issue #70) : remplace les boutons `⚙` et `✥` ; cases émojis, presse-papiers, navigation, PC, réglages, mode, disposition, classique ; puce `📋` du texte copié depuis moins de 2 minutes (§5.4, §5.13) | Moteur fait et testé (`KeyPopups.drawer`, `RecentClip`, `ClipChip`) ; vue IME écrite sans compilation locale (à vérifier par la CI et sur émulateur) | — |
| Mode extrême (expérimental, §5.15, [décision](DECISIONS.md)) : package moteur `nextglyph.engine.extreme` (grille, ensemble actif à `1 − ε`, décodeur de Voronoï pondéré, `ExtremeKeyboard`, touche `✦` et adoption des mots libres, lettres protégées), simulation hors ligne alignée ; IME : réglage « Extrême (expérimental) » et disposition, `ExtremeKeyboardRenderer`, désactivation hors prose, en paysage et sous TalkBack | Moteur fait et testé ; IME écrit mais non compilé dans l'environnement de l'agent (SDK Android absent) : à construire et vérifier sur appareil |

## Problèmes ouverts

- **Mode extrême** : à essayer sur appareil (rendu, débordement, `✦`, passage portrait/paysage, TalkBack) ; suivis hors périmètre : touche d'accent cyclique, affichage de l'accent en composition, compteurs propres au mode.
- **Licences des lexiques français** : levé en M2, un fichier par source (`docs/DATA.md`) ; une relecture juridique de l'ensemble des attributions reste prévue avant M5.
- **Fréquences anglaises** : tirées de Tatoeba ; le biais « Tom », « Mary » est plafonné (`docs/analysis/M76-english-frequencies.md`). Aucune source de fréquences conversationnelles à licence compatible (OANC et Common Voice écartés, `docs/DATA.md`).
- **Prototype** : n'implémente pas encore la correction des préfixes connus du §5.5 révisé ; ses valeurs par défaut sont alignées sur la spec.
- **SCOWL** : mention de données COCA dans son README, à relire avant publication.
- **TalkBack** : à vérifier sur un appareil ou une image avec TalkBack (exploration, « relâcher pour saisir », annonces) ; l'ordre « lettres probables d'abord » du §13 n'est pas réalisé.
- **Variante britannique** (#81, livrée le 2026-12-30, `docs/analysis/GB1-anglais-britannique.md`) : à essayer sur appareil (réglage, changement à chaud). Les graphies en `-ize` sont absentes du lexique britannique ; le lexique britannique ne suit pas les paquets de dictionnaires (§10.7) ; `mom` et les autres formes américaines sans équivalent peuvent y être corrigées.
