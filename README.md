<p align="center">
  <img src="docs/brand/nextglyph-horizontal-fr-dark.svg" alt="NextGlyph, votre clavier next gen" width="420">
</p>

# NextGlyph

[![OpenSSF Best Practices](https://www.bestpractices.dev/projects/17128/badge)](https://www.bestpractices.dev/projects/17128)

**Français** | [English](README.en.md)

Clavier Android adaptatif et open source. Il garde une disposition AZERTY ou QWERTY compacte et facile à reconnaître, et met en avant, à chaque lettre tapée, les lettres qui peuvent encore former un mot valide.

- Objectif : gagner en vitesse et en place à l'écran, sans perte de confort.
- Langues : français et anglais, actives ensemble ; espagnol et néerlandais en paquets de dictionnaires téléchargeables ou importables (jusqu'à 3 langues actives).
- Prédiction neuronale (bêta, facultative ; français et anglais, espagnol à télécharger) : un petit modèle de 2,6 Mo par langue, sur l'appareil, réordonne les mots proposés (+3 à +7 points de frappes économisées en simulation, mesurés en français) et aide à décider des corrections.
- Mode extrême (expérimental, facultatif) : les lettres qui ne peuvent pas prolonger le mot sont désactivées et la zone de frappe des autres s'agrandit.
- Saisie par glissement (expérimentale, facultative, français et anglais) : relier les lettres d'un mot sans lever le doigt ; tout est lu sur l'appareil et rien n'en est appris.
- Respect de la vie privée : tout reste sur l'appareil ; aucune permission réseau dans la variante F-Droid (la variante Google Play n'utilise INTERNET que pour la mise à jour facultative des dictionnaires, à la demande).

## Aperçu

<table>
<tr><td align="center"><img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/1.png" width="180" alt="Les lettres probables passent devant"><br><sub>Les lettres probables passent devant</sub></td><td align="center"><img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/2.png" width="180" alt="Le mot suivant, déjà proposé"><br><sub>Le mot suivant, déjà proposé</sub></td><td align="center"><img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/3.png" width="180" alt="Fautes corrigées, annulables d'un appui"><br><sub>Fautes corrigées, annulables d'un appui</sub></td><td align="center"><img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/4.png" width="180" alt="Rien ne quitte votre téléphone"><br><sub>Rien ne quitte votre téléphone</sub></td><td align="center"><img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/5.png" width="180" alt="Il apprend votre façon de taper"><br><sub>Il apprend votre façon de taper</sub></td></tr>
</table>

## Vidéo de présentation (84 s)

<p align="center">
  <img src="docs/media/nextglyph-promo-fr-FR.gif" alt="Vidéo de présentation de NextGlyph" width="320">
</p>

Aperçu animé ci-dessus ; version complète en [MP4 (français)](docs/media/nextglyph-promo-fr-FR.mp4) et en anglais : [aperçu animé](docs/media/nextglyph-promo-en-US.gif), [MP4](docs/media/nextglyph-promo-en-US.mp4).

## Installation

| Canal | État |
| --- | --- |
| [GitHub Releases](https://github.com/superjojo79/nextglyph/releases) | Disponible : version 0.4.0, APK signé |
| F-Droid | Inclusion en cours de revue |
| Google Play | Test fermé en préparation |

## Documentation

- [Spécification](docs/SPEC.md)
- [Convention de tests](docs/TESTING.md)
- [Contribuer](CONTRIBUTING.md)
- [Signaler une faille de sécurité](SECURITY.md)
- [Publication](docs/PUBLISHING.md) et [politique de confidentialité](docs/PRIVACY.md)

## Développement

Prérequis : JDK 21 ou plus récent.

```sh
./gradlew build     # compilation, tests et contrôle de la convention de tests
./gradlew pitest    # tests de mutation (rapport dans */build/reports/pitest)
```

## Licence

Apache License 2.0 : voir [LICENSE](LICENSE) et [NOTICE](NOTICE).
