# Contributing

**English** · [Deutsch](#beitragen)

Thanks for your interest in Vapo Control. Bug reports, ideas and **pull requests are very welcome**.
The app is maintained by one person in their spare time, so an answer can take a while.

- **Bugs and ideas:** open an issue with the [bug report](.github/ISSUE_TEMPLATE/bug_report.yml) or the
  [feature wish](.github/ISSUE_TEMPLATE/feature_request.yml) form. For bugs, the app version (⚙ → About), the device and, if
  possible, the run log of the session help most. Please check [docs/troubleshooting.md](docs/troubleshooting.md) first.
- **Security problems:** report them privately, as described in the [security policy](SECURITY.md).
- **Pull requests:** small fixes can come directly. For anything bigger, please open an issue first, so that nobody works
  in vain. The app controls devices that heat to more than 200 °C, so please say what you tested and with which device.
  AI help is fine (this app is written with it too), as long as you understand and have tested the change.
- **Other devices:** the README lists [devices I would like to support](README.md#wished-for-devices) but do not own. If you
  have one and would like to help, with code or just by testing, please open an issue.
- **Old devices:** if you no longer need yours, I am happy to give it a second life as a test device. 😁 Please open an issue
  first and do not post any address there; we sort out the rest in private. Cleaned, please.

Never test anything with a heating device out of sight.

## Beitragen

[English](#contributing) · **Deutsch**

Danke für dein Interesse an Vapo Control. Fehlermeldungen, Ideen und **Pull Requests sind sehr willkommen**.
Die App wird von einer Person in der Freizeit gepflegt, eine Antwort kann also etwas dauern.

- **Fehler und Ideen:** ein Issue mit dem Formular [Fehlerbericht](.github/ISSUE_TEMPLATE/bug_report.yml) oder
  [Wunsch](.github/ISSUE_TEMPLATE/feature_request.yml) öffnen. Bei Fehlern helfen am meisten die App-Version (⚙ → Über), das Gerät und,
  wenn möglich, das Ablauf-Protokoll der Sitzung. Bitte vorher in die
  [Fehlerbehebung](docs/manual/de/10-fehlerbehebung.md) schauen.
- **Sicherheitsprobleme:** bitte nicht öffentlich, sondern wie in der [Sicherheitsrichtlinie](SECURITY.md) beschrieben melden.
- **Pull Requests:** Kleine Korrekturen gern direkt. Bei Größerem bitte zuerst ein Issue öffnen, damit niemand umsonst
  arbeitet. Die App steuert Geräte, die über 200 °C heiß werden: Schreib deshalb bitte dazu, was du mit welchem Gerät
  getestet hast. KI-Hilfe ist in Ordnung (diese App entsteht auch damit), solange du die Änderung verstehst und getestet hast.
- **Andere Geräte:** In der README stehen [Geräte, die ich gern unterstützen würde](README.md#wished-for-devices), aber nicht
  besitze. Wenn du eines hast und helfen möchtest, mit Code oder nur beim Testen, öffne bitte ein Issue.
- **Alte Geräte:** Wenn du deines nicht mehr brauchst, bekommt es bei mir gern ein zweites Leben als Testgerät. 😁 Bitte
  zuerst ein Issue öffnen und dort keine Adresse hineinschreiben, den Rest klären wir privat. Bitte geputzt.

Teste nie etwas mit einem heizenden Gerät, das du nicht im Blick hast.

## Building and changing the app

The main copy of this repository lives on the maintainer's own server, and GitHub mirrors it. Accepted pull requests are
therefore merged there and reach GitHub with the next sync.

- Build and tests: see [docs/development.md](docs/development.md)
  (`./gradlew :shared:desktopTest :androidApp:assembleDebug`).
- How the code is organized: [docs/architecture.md](docs/architecture.md); the UI follows the
  [design system](docs/design-system.md).
- Code, comments, KDoc, commit messages and docs are in English; the app texts exist in English and German
  (`i18n/Strings.kt`, both complete).
- New logic gets tests in `shared/src/commonTest` (the demo devices and a virtual clock make that possible without hardware).
- `Refs: inbox/...` at the end of a commit message points to a private task tracker.
- Please give a published fork its own name and application ID. The license is GPL-3.0-or-later (see [LICENSE](LICENSE)).
