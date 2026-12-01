# NextGlyph

Clavier Android adaptatif et open source. Il garde une disposition AZERTY ou QWERTY compacte et facile à reconnaître, et met en avant, à chaque lettre tapée, les lettres qui peuvent encore former un mot valide.

> Statut : version 0.1.0 publiée ([APK signé](https://github.com/superjojo79/nextglyph/releases)). Inclusion F-Droid en cours de revue ; test fermé Google Play en préparation.

- Objectif : gagner en vitesse et en place à l'écran, sans perte de confort.
- Langues de la V1 : français et anglais.
- Respect de la vie privée : tout reste sur l'appareil ; aucune permission réseau dans la variante F-Droid (la variante Google Play n'utilise INTERNET que pour la mise à jour facultative des dictionnaires, à la demande).
- Distribution : GitHub Releases ; F-Droid et Google Play à venir.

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
