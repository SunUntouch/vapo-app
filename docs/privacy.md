# Privacy policy / Datenschutzerklärung

**Vapo Control**, an unofficial hobby app for Storz & Bickel vaporizers, for Android and for Windows (PC).
Last updated: 2026-12-24.

[English](#english) · [Deutsch](#deutsch)

---

## English

**Short version: your data stays on your device unless you pass it on yourself.** The app sends nothing over the
internet. It has no account, no analytics, no advertising and no tracking. Nobody, including the developer, receives
any data from it. On Android it does not even have the permission to use the internet.

### What the app stores

- **Settings**, and the **devices** you connected: Bluetooth address, name, model, your own name and symbol for it, last
  connection and battery level, maintenance tasks, and which home screen widget belongs to which device.
- Your **workflows** and **balloon profiles**.
- The **history** of your sessions: which device, time, duration, temperatures, workflows used, your notes and stars, and
  for the newest sessions the temperature curve.
- A **run log** per session: what a workflow and you did, which commands the app sent to the device, what the device
  reported, and error messages, to find errors. **Off by default**; the switch is in the History tab under "Customize
  history".
- **Usage statistics**: which screens and buttons are used and which settings are changed, to improve the app. Only
  counters, the last value of a setting, and the day and app version the counting began with; no times of day, no device
  or workflow names, no folder addresses. **Off by default**; the switch is in ⚙ → Usage statistics, where you can also look at them, copy and delete them.
- **Deletion markers**: when you delete a session, a workflow or a balloon, a small note stays: its internal id, when it
  was last changed and deleted and, for a session, when it ended. Nothing of its content. The sync between phone and PC
  needs this, so that a deleted entry does not come back.
- The address of your **backup folder**, if you use the automatic backup.

If a test version before 1.0 had the run log or the usage statistics switched on, they stay on after the update.

Switching the run log or the usage statistics off stops the recording. What was recorded before stays: you can delete the usage
statistics on their page, and a run log goes when you delete its session.

**The raw Bluetooth data** (History → Log → ⋮ → "Raw Bluetooth data") shows everything app and device say to each other and can
contain the Bluetooth address of your device. This list is only kept in memory, is gone when the app ends and leaves
the app only when you copy it. But while the run log is switched on, the commands to the device and the error messages are also
written into the run log. They are stored with the session and are then part of your backups.

**The system log** (logcat on Android): the published app itself writes no Bluetooth data, no device addresses and no
folder addresses there, only short notes such as "backup failed" with the kind of error. The Bluetooth system of your phone or PC may
write logs of its own, which the app cannot influence.

### Where it is stored

- **Phone:** in the app's private storage, which other apps cannot read. Uninstalling the app deletes it. Workflows you
  shared and backups that are being written lie there as temporary files for a short time; a shared workflow stays until
  you share the next one or clear the app's cache.
- **PC:** in the folder `%APPDATA%\Vapo` of your Windows account (`data` holds the files, `window.json` beside it the size and
  position of the window, `data.lock` only the process number of the running app). The files are not encrypted; programs that run under your Windows account can read them.
  **Uninstalling the PC app does not delete this folder.** Delete it yourself if you want the data gone.
- **Damaged files:** if the app cannot read one of its files, it keeps a copy (its name ends in `.damaged`) in the same place, so
  that nothing is lost. The app does not delete these copies by itself; they go with the app's data.

### When data leaves the app

Only when **you** choose it:

- **Backup** (⚙ → Back up and restore): you choose where the file goes. It is **not encrypted** and holds nearly
  everything listed above: also the Bluetooth addresses and names of your devices, your notes, the deletion markers, and
  everything the run log and the usage statistics have recorded so far, **even if you have switched them off since**. It
  does not hold the address of your backup folder, the list of raw Bluetooth data or damaged files.
- **Automatic backup** (off by default): the same content as a daily file in a folder **you** chose. The app deletes
  its older daily files there, but not the ones it sets aside before an important change (their names contain
  `kept-backup`): delete those yourself. If the folder belongs to a cloud, such as Nextcloud, the cloud's own app uploads
  the files, under its own privacy policy. Everybody who can open the folder can read the backups.
- **Sync between phone and PC** (off by default): both apps read each other's backup from that same folder. Nothing
  else is sent.
- **Sharing a workflow** (file, share menu, clipboard, QR code): only the workflow you share, with its name, the kind of
  device it is for and its steps. Not your star, how often and when you used it, or when you changed it.
- **Copying** the raw Bluetooth data, a run log or the usage statistics puts them on the clipboard as text.
- **Links** in the app (manual, project page, this policy, donations) open in your browser. The website then sees your visit
  like any other.
- **Moving to a new phone:** Android's transfer from device to device may copy the app's data. Android's cloud backup
  is switched off for this app, so its data is not uploaded to Google or your phone maker.

### What others can see on the device

- The **notification** while a device is connected shows the device's state and the running workflow, also on the lock
  screen if your phone shows notifications there. You can change that in Android's settings.
- **Widgets, the quick settings tile and the shortcuts of the app icon** (if you use them) show device and workflow
  names on your home screen.
- **Windows** shows the app's notifications (if you switch them on, and safety warnings) and may keep them in its
  notification center. While it does, the app has an icon beside the clock.

### Voice control (Android, off by default)

Voice commands use the speech recognition of your phone through the system's dialog. The app itself does not record
and only receives the recognised text, which it does not store. Which app recognises the speech is up to your phone; it
**may send your voice to its provider** (for example Google), under that provider's privacy policy.

### Permissions (Android)

| Permission | Why |
|---|---|
| Nearby devices (Bluetooth scan and connect) | Find and control the vaporizer. The scan is marked "never for location". |
| Notifications | Control notification while connected, optional "ready" and event notifications, safety warning. |
| Foreground service (connected device) | Keep the Bluetooth connection while the screen is off. |
| Wake lock | Keep timed steps (pump, workflows, safety watch) on time with the screen off. |
| Vibration | Vibrate for the "ready" notification and the optional "waiting for continue" reminder. |
| Camera | Only when you scan a workflow's QR code. No picture is stored. |

There is no internet permission and no microphone permission. The PC app needs no special rights; it does not use the internet
either.

### Contact

Questions: open an issue in the project's repository on GitHub
(https://github.com/SunUntouch/vapo-app). What you write there is public: look through a log before you paste it.

---

## Deutsch

**Kurz gesagt: deine Daten bleiben auf deinem Gerät, solange du sie nicht selbst weitergibst.** Die App schickt nichts
über das Internet. Sie hat kein Konto, keine Analyse, keine Werbung und kein Tracking. Niemand, auch nicht der
Entwickler, bekommt Daten von ihr. Auf Android hat sie nicht einmal die Berechtigung, das Internet zu nutzen.

### Was die App speichert

- **Einstellungen** und die **Geräte**, die du verbunden hast: Bluetooth-Adresse, Name, Modell, dein eigener Name und
  dein Symbol dafür, letzte Verbindung und Akkustand, Wartungsaufgaben und welches Widget zu welchem Gerät gehört.
- Deine **Abläufe** und **Ballon-Profile**.
- Den **Verlauf** deiner Sitzungen: welches Gerät, Zeit, Dauer, Temperaturen, benutzte Abläufe, deine Notizen und Sterne und
  für die neuesten Sitzungen die Temperaturkurve.
- Ein **Ablauf-Protokoll** pro Sitzung: was ein Ablauf und du getan haben, welche Befehle die App an das Gerät geschickt
  hat, was das Gerät gemeldet hat, und Fehlermeldungen, um Fehler zu finden. **Standardmäßig aus**; der Schalter ist im
  Verlauf-Tab unter „Verlauf anpassen“.
- Eine **Nutzungsstatistik**: welche Seiten und Knöpfe genutzt und welche Einstellungen geändert werden, um die App zu
  verbessern. Nur Zähler, der letzte Wert einer Einstellung sowie Tag und App-Version, mit denen die Zählung begann;
  keine Uhrzeiten, keine Geräte- oder Ablaufnamen, keine Ordneradressen. **Standardmäßig aus**; der Schalter ist unter ⚙ → Nutzungsstatistik, wo du sie auch ansehen, kopieren
  und löschen kannst.
- **Löschmarker**: Wenn du eine Sitzung, einen Ablauf oder einen Ballon löschst, bleibt eine kleine Notiz: die interne
  Kennung, wann der Eintrag zuletzt geändert und wann er gelöscht wurde und bei einer Sitzung, wann sie endete. Nichts vom
  Inhalt. Der Abgleich zwischen Handy und PC braucht das, damit Gelöschtes nicht wiederkommt.
- Die Adresse deines **Backup-Ordners**, wenn du das automatische Backup nutzt.

Waren Ablauf-Protokoll oder Nutzungsstatistik in einer Testversion vor 1.0 eingeschaltet, bleiben sie nach dem Update an.

Schaltest du Ablauf-Protokoll oder Nutzungsstatistik aus, wird nichts Neues mehr aufgezeichnet. Was schon aufgezeichnet ist,
bleibt: Die Nutzungsstatistik kannst du auf ihrer Seite löschen, ein Ablauf-Protokoll verschwindet, wenn du seine Sitzung löschst.

**Die Bluetooth-Rohdaten** (Verlauf → Protokoll → ⋮ → „Bluetooth-Rohdaten“) zeigen alles, was App und Gerät miteinander
austauschen, und können die Bluetooth-Adresse deines Geräts enthalten. Diese Liste steht nur im Arbeitsspeicher, ist
weg, wenn die App endet, und verlässt die App nur, wenn du sie kopierst. Ist aber das Ablauf-Protokoll eingeschaltet, werden die
Befehle an das Gerät und die Fehlermeldungen auch dort eingetragen. Sie werden mit der Sitzung gespeichert und stehen dann
auch in deinen Backups.

**Das Systemprotokoll** (Logcat auf Android): Die veröffentlichte App selbst schreibt dort keine Bluetooth-Daten, keine
Geräte- und keine Ordneradressen hinein, nur kurze Hinweise wie „Backup fehlgeschlagen“ mit der Art des Fehlers. Das
Bluetooth-System deines Handys oder PCs schreibt eventuell eigene Protokolle; darauf hat die App keinen Einfluss.

### Wo es gespeichert ist

- **Handy:** im privaten Speicher der App, den andere Apps nicht lesen können. Beim Deinstallieren der App wird er
  gelöscht. Geteilte Abläufe und Backups, die gerade geschrieben werden, liegen dort kurz als temporäre Dateien; ein
  geteilter Ablauf bleibt, bis du den nächsten teilst oder den Cache der App leerst.
- **PC:** im Ordner `%APPDATA%\Vapo` deines Windows-Kontos (`data` enthält die Dateien, `window.json` daneben Größe und
  Position des Fensters, `data.lock` nur die Prozessnummer der laufenden App). Die Dateien sind nicht verschlüsselt; Programme, die unter deinem Windows-Konto laufen, können sie
  lesen. **Beim Deinstallieren der PC-App bleibt dieser Ordner.** Lösche ihn selbst, wenn die Daten weg sein sollen.
- **Beschädigte Dateien:** Kann die App eine ihrer Dateien nicht lesen, hebt sie am selben Ort eine Kopie auf (der Name endet
  auf `.damaged`), damit nichts verloren geht. Diese Kopien löscht die App nicht von selbst; sie verschwinden mit den
  Daten der App.

### Wann Daten die App verlassen

Nur, wenn **du** es willst:

- **Backup** (⚙ → Sichern und Wiederherstellen): Du wählst, wohin die Datei geht. Sie ist **nicht verschlüsselt** und
  enthält fast alles oben Genannte: auch die Bluetooth-Adressen und Namen deiner Geräte, deine Notizen, die Löschmarker
  und alles, was Ablauf-Protokoll und Nutzungsstatistik bisher aufgezeichnet haben, **auch wenn du sie inzwischen
  ausgeschaltet hast**. Nicht enthalten sind die Adresse deines Backup-Ordners, die Liste der Bluetooth-Rohdaten und
  beschädigte Dateien.
- **Automatisches Backup** (standardmäßig aus): derselbe Inhalt als tägliche Datei in einem Ordner, den **du** gewählt
  hast. Ältere tägliche Dateien löscht die App dort selbst, aber nicht die, die sie vor einer wichtigen Änderung aufhebt (im
  Namen steht `kept-backup`): Die löschst du selbst. Gehört der Ordner zu einer Cloud, etwa Nextcloud, lädt deren eigene
  App die Dateien hoch, nach ihrer eigenen Datenschutzerklärung. Wer den Ordner öffnen kann, kann die Backups lesen.
- **Abgleich zwischen Handy und PC** (standardmäßig aus): Beide Apps lesen das Backup der jeweils anderen aus demselben
  Ordner. Sonst wird nichts übertragen.
- **Ablauf teilen** (Datei, Teilen-Menü, Zwischenablage, QR-Code): nur der Ablauf, den du teilst, mit seinem Namen, der
  Geräteart und den Schritten. Nicht dein Stern, nicht wie oft und wann du ihn benutzt und nicht wann du ihn geändert hast.
- **Kopieren** von Bluetooth-Rohdaten, Ablauf-Protokoll oder Nutzungsstatistik legt sie als Text in die Zwischenablage.
- **Links** in der App (Handbuch, Projektseite, diese Erklärung, Spenden) öffnen sich in deinem Browser. Die Webseite sieht
  deinen Besuch dann wie jeden anderen.
- **Umzug auf ein neues Handy:** Die Übertragung von Gerät zu Gerät von Android kann die App-Daten mitnehmen. Das
  Cloud-Backup von Android ist für diese App ausgeschaltet; ihre Daten werden also nicht zu Google oder zum
  Handyhersteller hochgeladen.

### Was andere auf dem Gerät sehen können

- Die **Benachrichtigung** während einer Verbindung zeigt den Zustand des Geräts und den laufenden Ablauf, auch auf dem
  Sperrbildschirm, wenn dein Handy dort Benachrichtigungen zeigt. Das kannst du in den Android-Einstellungen ändern.
- **Widgets, die Kachel in den Schnelleinstellungen und die Verknüpfungen am App-Symbol** (wenn du sie nutzt) zeigen Geräte- und
  Ablaufnamen auf deinem Startbildschirm.
- **Windows** zeigt die Benachrichtigungen der App (wenn du sie einschaltest, und Sicherheitswarnungen) und behält sie
  eventuell in seiner Mitteilungszentrale. Solange hat die App ein Symbol neben der Uhr.

### Sprachsteuerung (Android, standardmäßig aus)

Sprachbefehle nutzen die Spracherkennung deines Handys über den Dialog des Systems. Die App selbst nimmt nichts auf und
bekommt nur den erkannten Text, den sie nicht speichert. Welche App die Sprache erkennt, bestimmt dein Handy; sie
**schickt deine Stimme eventuell an ihren Anbieter** (zum Beispiel Google), nach dessen Datenschutzerklärung.

### Berechtigungen (Android)

| Berechtigung | Wozu |
|---|---|
| Geräte in der Nähe (Bluetooth suchen und verbinden) | Den Verdampfer finden und steuern. Die Suche ist als „nie für den Standort“ markiert. |
| Benachrichtigungen | Steuer-Benachrichtigung während der Verbindung, optional „bereit“ und Ereignisse, Sicherheitswarnung. |
| Vordergrunddienst (verbundenes Gerät) | Die Bluetooth-Verbindung bei ausgeschaltetem Bildschirm halten. |
| Wakelock | Zeitgesteuerte Schritte (Pumpe, Abläufe, Sicherheitswächter) auch bei ausgeschaltetem Bildschirm pünktlich ausführen. |
| Vibration | Vibrieren bei der „bereit“-Benachrichtigung und der optionalen „wartet auf Weiter“-Erinnerung. |
| Kamera | Nur beim Scannen des QR-Codes eines Ablaufs. Es wird kein Bild gespeichert. |

Es gibt keine Internet- und keine Mikrofon-Berechtigung. Die PC-App braucht keine besonderen Rechte; auch sie nutzt das
Internet nicht.

### Kontakt

Fragen: bitte ein Issue im Repository des Projekts auf GitHub öffnen
(https://github.com/SunUntouch/vapo-app). Was du dort schreibst, ist öffentlich: Sieh ein Protokoll durch, bevor du es
einfügst.
