# 9. Backup

[Inhalt](README.md) · Zurück: [Sprachsteuerung](08-sprachsteuerung.md) · Weiter: [Fehlerbehebung](10-fehlerbehebung.md)

Ein Backup sichert deine Abläufe, Ballons, Einstellungen, gemerkten Geräte, Wartungsaufgaben, den Verlauf und
die Nutzungsstatistik in einer Datei, z. B. vor einem Handywechsel. Öffne ⚙ → **Mehr** →
**Sichern und Wiederherstellen**.

**Nie aus einem Backup übernommen** werden die Sicherheitsgrenzen, das automatische Backup mit seinem Ordner, der
Abgleich und Widgets. Sie gehören zum Gerät, und ein fremdes oder altes Backup darf deinen Schutz nie abschalten.

<!-- screenshot: settings-backup -->
![Die Seite Sichern und Wiederherstellen mit eingeschaltetem automatischem Backup](../images/de/settings-backup.png)

## Backup erstellen

1. Tippe auf **Backup erstellen**.
2. Wähle, wo die Datei gespeichert wird (z. B. Downloads oder ein Cloud-Ordner).
3. Warte auf die Meldung **Backup gespeichert**. Sie sagt, wie viele Sitzungen, Abläufe und Ballons in der
   Datei sind.

## Wiederherstellen

1. Tippe auf **Wiederherstellen** und wähle die Backup-Datei. Du kannst eine Backup-Datei auch an die
   App teilen oder mit der App öffnen.
2. Die App zeigt Datum und Inhalt und fragt **Backup öffnen?**.
3. Wähle:
   - **Zusammenführen**: Sitzungen, Abläufe und Ballons, die hier fehlen, kommen dazu. Gelöscht wird
     nichts. Einstellungen, gemerkte Geräte, Wartungsaufgaben und Nutzungsstatistik kommen nicht mit. So bringst du
     die Verläufe von Handy und PC zusammen, ohne dass eine Sitzung verloren geht.
   - **Ersetzen**: Das Backup **ersetzt** alles in der App. Was es nur hier gibt, wird gelöscht.
     Sicherheitsgrenzen, automatisches Backup, Abgleich und Widgets bleiben, wie sie auf diesem Gerät sind.

Die App schlägt den passenden Knopf vor: **Ersetzen**, solange auf dem Gerät noch nichts von dir ist, sonst
**Zusammenführen**.

Du darfst beim Wiederherstellen das Handy drehen, Bluetooth ausschalten oder die App verlassen. Wird
die App dabei beendet, macht sie das Wiederherstellen beim nächsten Start fertig. Was du bis dahin aufzeichnest,
bleibt.

**„Verlauf wieder aufgebaut“**: Fehlt die Liste deiner Sitzungen oder ist sie beschädigt, zum Beispiel nach einem
Stromausfall, baut die App sie aus den gespeicherten Kurven neu auf. Notizen, Sterne und ältere Sitzungen ohne Kurve fehlen
dann. Hast du ein Backup von davor, öffne es und wähle **Zusammenführen**, dann bekommst du sie zurück. Mit dem automatischen
Backup musst du dich nicht beeilen: Enthält das letzte sie noch, hebt die App es im Backup-Ordner als
`vapo-kept-backup-<Datum>.json` auf (am PC `vapo-desktop-kept-backup-<Datum>.json`). Nimm dann diese Datei.

Ein Backup aus einer neueren App-Version wird abgelehnt, oder die App sagt dir, dass sie Unbekanntes weglässt.
Am besten aktualisierst du zuerst die App.

## Umzug auf eine neue Installation

So kommen alle deine Daten mit, auf ein neues Handy oder in eine neu installierte App:

1. Tippe in der alten App auf **Backup erstellen** und warte auf **Backup gespeichert**. Lege die Datei
   außerhalb der App ab, z. B. in Downloads oder in einem Cloud-Ordner.
2. Installiere die neue App und öffne sie. Auf demselben Handy musst du die alte App dafür vielleicht erst
   deinstallieren; das löscht ihre Daten. Prüfe deshalb vorher, ob die Datei aus Schritt 1 da ist.
3. Öffne in der neuen App **Sichern und Wiederherstellen**, tippe auf **Wiederherstellen**, wähle die Datei
   und dann **Ersetzen**.
4. Richte neu ein, was nie aus einem Backup kommt; die App zählt es nach dem Wiederherstellen auf:
   - die **Sicherheitsgrenzen** (⚙ → **Mehr** → **Sicherheit**),
   - das **automatische Backup** mit seinem Ordner,
   - den **Abgleich** mit dem anderen Gerät.
5. Lege Widgets und die Kachel in den Schnelleinstellungen neu an.

**Den alten Backup-Ordner zu früh zu wählen, schadet nicht:** Solange die neue App noch leer ist, überschreibt
sie kein Backup mit deinen Daten. Sie sagt dir das auch.

## Automatisches Backup

Die App kann sich einmal am Tag selbst in einen Ordner deiner Wahl sichern.

1. Schalte unter **Automatisches Backup** den Schalter **Täglich in einen Ordner sichern** ein.
2. Tippe auf **Ordner wählen** und wähle im Systemdialog einen Ordner. Tipp: einen Ordner, den die
   Nextcloud-App hochlädt, oder direkt den Nextcloud-Speicher.
3. Wähle, wie viele Tagesdateien bleiben (Standard 7). Ältere Backup-Dateien werden gelöscht; andere
   Dateien im Ordner werden nie angefasst.

Das Backup läuft beim App-Start, beim Wechsel in den Hintergrund und nach einer Sitzung; es schreibt
nur, wenn sich etwas geändert hat. Eine Sitzung ist beendet, wenn du das Gerät trennst
oder es zwei Minuten nicht erreichbar ist. Wird die App
mitten in einer Sitzung beendet, kommt die Sitzung beim nächsten Start ins Backup. **Jetzt sichern** schreibt sofort. Schlägt es fehl (Ordner weg,
Zugriff entzogen), zeigt die Seite das an.

**Ein Handy und ein PC pro Ordner:** Zwei Handys (oder die alte und die neue App auf einem Handy) würden sich
gegenseitig die Tagesdatei überschreiben. Wähle für jedes einen eigenen Ordner.

Enthält das neueste Backup im Ordner Sitzungen, Notizen, Abläufe, Ballons, Geräte oder Wartungsaufgaben, die auf diesem Gerät
fehlen und die du hier nicht gelöscht hast (z. B. nach einem beschädigten Verlauf), hebt die App es vorher als
`vapo-kept-backup-<Datum>.json` auf, höchstens einmal am Tag. Diese Dateien löscht die App nie; brauchst du eine nicht
mehr, lösche sie selbst. Gibt es schon 10 davon, oder enthält die Kopie des Tages etwas anderes, schreibt die App
nichts und sagt es dir.

## Handy und PC abgleichen

Nutzt du die App auf dem Handy und auf dem PC, können beide ihren Verlauf und ihre Abläufe abgleichen.
Sie brauchen dafür einen gemeinsamen Ordner, zum Beispiel über Nextcloud.

1. Schalte auf **beiden** Geräten das automatische Backup ein und wähle **denselben** Ordner.
2. Schalte auf beiden Geräten **Verlauf und Abläufe abgleichen** ein.

Abgeglichen wird beim App-Start, wenn du zur App zurückkehrst und mit **Jetzt abgleichen**. Hat sich
etwas geändert, sagt es dir eine kurze Meldung.

- **Sitzungen, Notizen, Sterne und Abläufe**: Die neuere Änderung gilt.
- **Auf beiden Geräten geändert**, bevor abgeglichen wurde? Es geht nichts verloren: Bei einem Ablauf
  bleibt die andere Fassung als Kopie „… (Handy)“ oder „… (PC)“ stehen, eine Notiz bekommt den Text von
  beiden. Das gilt auch, wenn du einen Ablauf gerade bearbeitest und eine neue Fassung ankommt: Deine wird
  als Kopie gespeichert.
- **Aktualisiere die App auf Handy und PC zusammen** und gleiche vorher auf beiden einmal ab. Solange ein Gerät noch eine ältere Version hat, können
  überflüssige Kopien von Abläufen entstehen und gelöschte Notizzeilen wiederkommen.
- **„Ein Backup ist in die Zukunft datiert“**: Die Uhr eines Geräts geht oder ging falsch, und die App weiß dann nicht
  sicher, welches Backup das neueste ist. Prüfe Datum und Uhrzeit auf beiden Geräten. Stimmen sie, lösche die
  genannte Datei im Backup-Ordner.
- **Löschen** wirkt auf beiden Geräten, aber erst ab dem Einschalten. Was du vorher auf einem Gerät
  gelöscht hast, bleibt auf dem anderen erhalten. Was du auf einem Gerät geändert und auf dem anderen
  gelöscht hast, bleibt ebenfalls.
- **Beim ersten Abgleich** geht kein Ablauf verloren: Ist derselbe Ablauf auf beiden Geräten
  verschieden, bleibt die ersetzte Fassung als Kopie „… (Handy)“ oder „… (PC)“ stehen.
- **Einstellungen und Sicherheitsgrenzen** bleiben auf jedem Gerät eigen. Ein **Ballon**, der hier fehlt, kommt dazu;
  Füllzeit und Löschen gelten nur für das jeweilige Gerät. Ballon-Schritte nutzen die Füllzeit dieses Geräts; bei
  einem dazugekommenen Ballon ist das die Zeit vom anderen Gerät, bis du ihn hier selbst misst.
- **Sitzungen mit Demo-Geräten** bleiben auf dem Gerät, auf dem du sie aufgezeichnet hast.
- Spielst du mit **Ersetzen** ein altes Backup ein, holt der nächste Abgleich neuere Fassungen vom
  anderen Gerät zurück. Schalte den Abgleich vorher aus, wenn du das nicht möchtest.
