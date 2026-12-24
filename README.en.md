<p align="center">
  <img src="docs/brand/nextglyph-horizontal-en-dark.svg" alt="NextGlyph, your next-generation keyboard" width="420">
</p>

**English** | [Français](README.md)

# NextGlyph

[![OpenSSF Best Practices](https://www.bestpractices.dev/projects/17128/badge)](https://www.bestpractices.dev/projects/17128)

NextGlyph is an adaptive, open source Android keyboard. It keeps a compact AZERTY or QWERTY layout that is easy to recognize and, with each letter typed, highlights the letters that can still form a valid word.

- Goal: gain speed and screen space without sacrificing comfort.
- Languages: French and English, active together; Spanish and Dutch as downloadable or importable dictionary packs (up to 3 active languages).
- Neural prediction (beta, optional; French and English, Spanish as a download): a small 2.6 MB on-device model per language reorders suggestions (+3 to +7 points of keystrokes saved in simulation, measured in French) and helps decide corrections.
- Extreme mode (experimental, optional): letters that cannot continue the word are disabled and the remaining letters get a larger tap zone.
- Glide typing (experimental, optional, French and English): connect the letters of a word without lifting your finger; everything is read on the device and nothing is learned from it.
- Privacy: everything stays on the device; the F-Droid variant has no network permission. The Google Play variant uses INTERNET only for optional dictionary updates requested by the user.

## Preview

<table>
<tr><td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="180" alt="Likely letters move to the front"><br><sub>Likely letters move to the front</sub></td><td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="180" alt="The next word is already suggested"><br><sub>The next word is already suggested</sub></td><td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="180" alt="Corrected mistakes can be undone with one tap"><br><sub>Corrected mistakes can be undone with one tap</sub></td><td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="180" alt="Nothing leaves your phone"><br><sub>Nothing leaves your phone</sub></td><td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="180" alt="It learns the way you type"><br><sub>It learns the way you type</sub></td></tr>
</table>

## Presentation video (84 s)

<p align="center">
  <img src="docs/media/nextglyph-promo-en-US.gif" alt="NextGlyph presentation video" width="320">
</p>

Animated preview above; full version in [MP4 (English)](docs/media/nextglyph-promo-en-US.mp4); French version: [animated preview](docs/media/nextglyph-promo-fr-FR.gif), [MP4](docs/media/nextglyph-promo-fr-FR.mp4).

## Installation

| Channel | Status |
| --- | --- |
| [GitHub Releases](https://github.com/superjojo79/nextglyph/releases) | Available: version 0.4.0, signed APK |
| F-Droid | Inclusion under review |
| Google Play | Closed testing in preparation |

## Documentation

- [Specification](docs/SPEC.md)
- [Testing conventions](docs/TESTING.md)
- [Contributing](CONTRIBUTING.md)
- [Report a security vulnerability](SECURITY.md)
- [Publishing](docs/PUBLISHING.md) and [privacy policy](docs/PRIVACY.md)

## Development

Requirements: JDK 21 or later.

```sh
./gradlew build     # compilation, tests, and testing-convention checks
./gradlew pitest    # mutation tests (report in */build/reports/pitest)
```

## License

Apache License 2.0: see [LICENSE](LICENSE) and [NOTICE](NOTICE).
