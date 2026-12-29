# 4. Abläufe

[Inhalt](README.md) · Zurück: [Steuern](03-steuern.md) · Weiter: [Verlauf & Statistik](05-verlauf-statistik.md)

Ein Ablauf ist eine Folge von Schritten, die die App für dich ausführt, z. B. *auf 175 °C heizen →
30 s pumpen → auf 185 °C heizen → 30 s pumpen*. Beim ersten Start sind zwei Beispiel-Abläufe da,
einer für den Volcano und einer für den Venty.

<!-- screenshot: workflows-list-cards -->
![Der Reiter Abläufe mit Ablauf-Karten](../images/de/workflows-list-cards.png)

## Einen Ablauf bauen

1. Öffne den Reiter **Abläufe** und tippe auf **Neuer Ablauf** (unten rechts).
2. Gib einen **Name** ein und wähle das Gerät (**Gerät**).
3. Tippe auf **Schritt hinzufügen** und wähle eine Schrittart:
   - **Temperatur**: setzt ein Ziel; mit **Warten, bis erreicht** wartet der nächste Schritt darauf.
   - **Pumpen**: pumpt eine eingestellte Zeit lang.
   - **Ballon**: füllt einen eingemessenen Ballon; wählbar, sobald du einen eingemessen hast (siehe [Steuern](03-steuern.md)).
   - **Warten**: wartet eine eingestellte Zeit.
   - **Heizung**: **Heizung an** oder **Heizung aus**.
   - **Boost**: der Heizmodus des Venty.
   - **Hinweis**: zeigt einen Text.
   - **Warten auf Tippen**: hält an, bis du **Weiter** tippst, z. B. **Ballon wechseln**.
   - **Wiederholen**: wiederholt die Schritte davor.
4. Tippe auf einen Schritt, um ihn einzustellen. Langes Drücken oder Ziehen am Griff verschiebt ihn.
5. **Heizung am Ende ausschalten** (**auch bei Abbruch**) schaltet die Heizung aus, wenn der Ablauf
   endet.
6. Tippe in der schwebenden Leiste auf **Speichern**. Dort sind auch **Rückgängig** und
   **Wiederholen**.

*Temperatur beim Pumpen:* In einem Pump- oder Ballon-Schritt kannst du das Ziel ändern, während die
Pumpe noch läuft (**Während des Pumpens**, **Nach** … s, **Neues Ziel**). So heizt das Gerät schon
für den nächsten Ballon.

### Liste oder Spuren

Der Editor hat zwei Ansichten (**Ansicht**): **Liste** und **Spuren**. In der Spuren-Ansicht sind die
Schritte Blöcke auf drei Spuren (Hinweise, Temperatur, Pumpe). Block antippen zum Bearbeiten, sein
Ende ziehen ändert die Länge, lange drücken und ziehen verschiebt ihn, zwei Finger zoomen.

<!-- screenshot: workflow-editor-lanes -->
![Der Ablauf-Editor in der Spuren-Ansicht](../images/de/workflow-editor-lanes.png)

Nichts geht verloren: Wer den Editor mit ungespeicherten Änderungen verlässt, wird gefragt:
**Änderungen verwerfen?** mit **Weiter bearbeiten**, **Verwerfen** und **Speichern**.

## Einen Ablauf starten

- Im Reiter **Abläufe**: **Start** auf der Karte. Der Pfeil daneben bietet **Start · Heizung bleibt
  an**, **Start · Heizung danach aus** und **Start · Heizung später aus…**. Ein Ablauf mit genau
  einem Schritt **Ballon** bietet außerdem **Start mit 2 Ballons** bis **Start mit 5 Ballons**:
  Der Ballon-Schritt läuft so oft. Nach jedem Ballon (außer dem letzten) wartet der Ablauf mit
  **Ballon wechseln, dann „Weiter“ tippen**, damit du den nächsten aufsetzen kannst. Statt der
  Schrittnummer steht dann **Ballon 2 von 4** da. Dein gespeicherter Ablauf bleibt unverändert.
- Auf der Steuerseite: Der Knopf in der Lücke des Rings startet den zuletzt genutzten Ablauf
  (Schalter: ⚙ → **Ablauf-Start im Ring**). Sein Pfeil bietet deine Favoriten und **Bedienung
  aufnehmen**.

Während er läuft, zeigt der Ring die Schritte, die Zeile darunter den Schritt, **Fernbedienung** und
**Abbrechen**. **Pause** hält die Zeit und die Pumpe an; **Fortsetzen** macht weiter. Bei einem
Schritt **Warten auf Tippen** steht **Weiter** im Ring.

Schaltest du währenddessen die Heizung aus, in der App oder am Gerät, endet der Ablauf. So heizt kein späterer
Schritt überraschend weiter.

<!-- screenshot: workflow-running-dial -->
![Ein laufender Ablauf im Ring mit Schritt-Ring und Pause-Knopf](../images/de/workflow-running-dial.png)

Während ein Ablauf läuft, ist die Bedienung gesperrt (**Gesperrt, solange der Ablauf läuft**), damit
ein versehentlicher Tipp den Lauf nicht ändert. **Entsperren** erlaubt Änderungen für diesen Lauf,
**Sperren** nimmt das zurück.

**Fernbedienung** öffnet ein großes Blatt mit dem Schritt, einem großen Countdown und großen Knöpfen.
Bei jedem Start öffnen: ⚙ → **Mehr** → **Abläufe und Aufnahme** → **Fernbedienung beim Ablaufstart**.

<!-- screenshot: workflow-remote-control -->
![Die Fernbedienung mit Countdown und großen Knöpfen](../images/de/workflow-remote-control.png)

## Bedienung aufnehmen

Statt einen Ablauf Schritt für Schritt zu bauen, kann die App ihn von dir lernen:

1. Tippe auf **Bedienung aufnehmen** (Pfeil am Start-Knopf im Ring, oder **Aufnehmen** im Reiter
   Abläufe).
2. Bediene das Gerät wie immer, in der App oder direkt am Gerät.
3. Tippe auf **Fertig**. Die App macht daraus einen Ablauf und öffnet den Editor; dort speicherst du
   ihn.

Optionen unter ⚙ → **Mehr** → **Abläufe und Aufnahme**: **Aufnahme beenden, wenn die Heizung
ausgeht** und **Lange Pausen als „Warten auf Tippen“**.

## Favoriten, Sperre, Sortierung

- Der Stern macht einen Ablauf zum **Favorit**: Er wird im Startmenü des Rings und in den Widgets
  angeboten.
- Das Schloss: **Nicht gesperrt**, **Löschschutz** oder **Komplett gesperrt** (nur starten, kopieren
  und Stern).
- **Sortieren**: **Eigene Reihenfolge**, **Zuletzt**, **Häufigkeit**, **Name**, **Gerät** oder
  **Dauer**. Lange drücken und ziehen ordnet die Liste um.
- **Suchen** findet einen Ablauf nach Namen.
- Eine Karte zur Seite wischen löscht sie. Zehn Sekunden lang holt **Rückgängig** sie zurück.
- Abläufe, die nicht zum verbundenen Gerät passen, sind unter **Für andere Geräte** eingeklappt.

## Teilen und importieren

Im Menü ⋮ des Reiters Abläufe: **Aus Datei importieren**, **Aus Zwischenablage einfügen**, **QR-Code
scannen**, **Alle als Datei speichern**, **Alle teilen**. Im Menü ⋮ eines einzelnen Ablaufs:
**Teilen**, **Als Text kopieren**, **QR-Code zeigen**, **Als Datei speichern**. Nur der Ablauf reist
mit; Stern, Sperre und Statistik bleiben auf deinem Handy.
