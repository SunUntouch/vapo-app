# Security policy

**English** · [Deutsch](#sicherheitsrichtlinie)

## Scope

Vapo Control has no internet permission on Android, and its data stays on your devices unless you pass it on yourself (backup,
sync folder, shared workflow; see the [privacy policy](docs/privacy.md)). It does control devices that get hotter than
200 °C, so these matter most:

- another app, a file or a shared workflow that can switch on the heater or the pump without the user, or that gets around
  the safety limits
- data of the app becoming readable by other apps
- a backup, sync or workflow file that makes the app run foreign code or write outside its folders
- the same for the Windows app and its Bluetooth helper

The Bluetooth connection of the devices themselves (anyone nearby can connect to them) cannot be changed by an app. A heater
that stays on without such a cause is a bug, an important one: please use the
[bug report](.github/ISSUE_TEMPLATE/bug_report.yml).

## Supported versions

Only the latest version gets fixes. The version history is in the [changelog](CHANGELOG.md).

## Reporting a vulnerability

Please do not open a public issue. Report it privately on GitHub: in the **Security** tab of this repository, choose
**Report a vulnerability**. Describe the problem, the steps to reproduce it, and the device, system and app version you used.

This is a project run in spare time, so a fix may take a while. You will be told about the plan and named in the changelog if
you like.

# Sicherheitsrichtlinie

[English](#security-policy) · **Deutsch**

Vapo Control hat auf Android keine Internet-Berechtigung, und die Daten bleiben auf deinen Geräten, solange du sie nicht selbst
weitergibst (Backup, Sync-Ordner, geteilter Workflow). Weil die App Geräte steuert, die über 200 °C heiß werden, sind vor allem
Lücken wichtig, durch die eine andere App oder eine Datei ohne dein Zutun Heizung oder Pumpe einschalten, die Sicherheitsgrenzen
umgehen, Daten auslesen oder fremden Code ausführen kann. Dasselbe gilt für die Windows-App und ihren Bluetooth-Helfer.

**Melden:** bitte nicht als öffentliches Issue, sondern auf GitHub im Reiter **Security** über **Report a vulnerability**. Hilfreich
sind die Schritte zum Nachstellen sowie Gerät, System und App-Version. Korrekturen gibt es nur für die neueste Version, und weil
dies ein Freizeitprojekt ist, kann es etwas dauern.
