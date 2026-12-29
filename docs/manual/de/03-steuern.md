# 3. Steuern

[Inhalt](README.md) · Zurück: [Verbinden](02-verbinden.md) · Weiter: [Abläufe](04-ablaeufe.md)

## Die Steuerseite

<!-- screenshot: device-control-heating -->
![Die Steuerseite, während der Volcano auf 190 °C heizt](../images/de/device-control-heating.png)

Der große Ring ist die Mitte der Seite:

- *Mitte:* die aktuelle Temperatur (groß) und das Ziel. Der Venty meldet keine aktuelle Temperatur,
  deshalb steht bei ihm das Ziel groß da.
- *Ziel einstellen:* den Knopf am Ring ziehen oder auf eine Stelle des Rings tippen. Das Ziel
  wird gesendet, wenn du den Finger hebst. Senkrechtes Wischen neben dem Knopf scrollt die Seite.
- *Heizung an/aus:* in die Mitte des Rings tippen (**Tippen zum Heizen** / **Tippen zum
  Ausschalten**).
- *Zustandszeile* im Ring, z. B. **heizt auf**, **bereit**, **kühlt ab …** oder **Heizung aus**. Beim
  Aufheizen steht dort, wie lange es noch dauert, sobald die App es abschätzen kann, z. B. „ca. 45 s bis bereit“.
- *Farben:* orange beim Heizen, wellig beim Aufheizen und glatt mit pulsierendem Leuchten, sobald
  bereit; cyan, solange die Pumpe läuft.

<!-- screenshot: device-control-ready -->
![Die Steuerseite, wenn die Zieltemperatur erreicht ist](../images/de/device-control-ready.png)

Unter dem Ring ist die Zielzeile: − und + ändern das Ziel um ein Grad (gedrückt halten wiederholt).
Die Schnellwahl-Temperaturen dazwischen setzen ein Ziel mit einem Tipp. Ändern kannst du sie unter
⚙ → **Schnellwahl-Temperaturen** (**Hinzufügen**, × entfernt eine).

Mit sehr großer Schrift ersetzt ein Temperaturbalken den Ring: Tippen oder waagerechtes Ziehen
stellt das Ziel ein, senkrechtes Wischen darüber scrollt die Seite. Alles andere funktioniert gleich.

## Heizung und Pumpe

Links und rechts der Lücke unten im Ring sind runde Knöpfe für **Heizung** und **Pumpe**. Aus: Umriss
mit dem Namen darunter. An: gefüllt, darunter **an** oder **an · bereit**.

Lieber große Schalter unter der Zielzeile? Schalte ⚙ → **Schalter am Ring** aus.

## Ballon und Schlauch (Volcano)

Der Volcano hat eine Karte mit zwei Teilen: **Ballon** und **Schlauch**. Nur der gewählte Teil wirkt.

### Ballon

- **Pumpstoß** pumpt eine eingestellte Zeit lang (⚙ → **Länge des Pumpstoßes**, Standard 3 s).
- Wähle in der Ballon-Zeile einen eingemessenen Ballon: Dann stoppt die Pumpe von selbst, wenn der
  Ballon voll ist (**Mit gewähltem Ballon stoppt die Pumpe von selbst, wenn er voll ist.**).

So misst du einen Ballon ein:

1. Tippe auf **Ballons …** → **+ Neuen Ballon messen**.
2. Stecke einen leeren Ballon auf und starte die Messung (**Messung läuft – die Pumpe ist an**).
3. Tippe auf **Voll**, sobald der Ballon voll ist. Schaltest du die Pumpe woanders aus (Benachrichtigung,
   Gerät), bleibt die Zeit stehen; **Voll** übernimmt sie.
4. Gib ihm einen Namen (**Name des Ballons**). Mit **+ Messung** fügst du weitere Messungen hinzu; die
   App bildet den Mittelwert.
5. **Stopp-Punkt (Sicherheitspuffer)** legt fest, wie voll er wird (Standard 95 %).

<!-- screenshot: balloon-measure -->
![Einmessen eines Ballons mit dem Knopf Voll](../images/de/balloon-measure.png)

### Schlauch

- **Zug** startet einen Countdown für einen Zug (**Länge eines Zugs**, Standard 8 s) und zählt die
  Züge.
- **Temperatur-Treppe** erhöht das Ziel nach einigen Zügen, bis zu einer Obergrenze.
- **Heizung aus bei Leerlauf** schaltet die Heizung nach einer Weile ohne Zug aus, aber nicht, solange ein Ablauf läuft.
  Ist der Ablauf pausiert oder wartet er auf **Weiter**, zählt die Zeit; danach endet auch der Ablauf.

<!-- screenshot: control-hose-tab -->
![Der Schlauch-Teil mit Zug-Knopf, Zähler und Temperatur-Treppe](../images/de/control-hose-tab.png)

## Venty: Heizmodus

Beim Venty wählst du den **Heizmodus**: **Normal**, **Boost** oder **Superboost**. Die Aufschläge
selbst stellst du in den Geräte-Einstellungen ein (**Boost-Aufschläge**). Die Steuerseite zeigt auch
den Akku.

## Bildschirm anlassen

Die Sonne oben schaltet durch drei Modi; dieselbe Wahl gibt es unter ⚙ → **Bildschirm anlassen**:
**Aus**, **Solange verbunden** oder **Bei Aktivität** (**Bei Aktivität: beim Heizen, Pumpen oder
während eines Ablaufs.**).

## Geräte-Einstellungen

Tippe auf der Steuerseite auf das Regler-Symbol (**Geräte-Einstellungen**). **Diese Einstellungen
werden im Gerät gespeichert.**

- Volcano: **Abschalten nach**, **Display-Helligkeit**, **Vibration**, **Anzeige am Gerät** (°C/°F),
  **Display beim Abkühlen an**.
- Venty: **Display-Helligkeit**, **Vibration**, **Anzeige am Gerät**, **Boost-Aufschläge**.
- **Anlassen, solange die App verbunden ist** (in der App gespeichert): schiebt die automatische
  Abschaltung beim Heizen hinaus. Solange ein Ablauf pausiert ist oder auf „Weiter“ wartet, tut sie das
  nicht: Dann schaltet das Gerät nach seiner eigenen Zeit ab.
- Geräte-Infos: **Seriennummer**, **Firmware**, Betriebszeiten.

<!-- screenshot: device-sheet-settings -->
![Das Blatt mit den Geräte-Einstellungen des Volcano](../images/de/device-sheet-settings.png)

## Sicherheitsgrenzen

Optionale Grenzen, z. B. wenn Freunde die App ohne Einweisung nutzen. Alle sind aus, bis du sie
einschaltest: ⚙ → **Mehr** → **Sicherheit**.

- **Zieltemperatur begrenzen**: kein Ziel über dem gewählten Wert, auch nicht bei Abläufen, im
  Schlauchmodus und bei Zielen, die am Gerät selbst gestellt werden. Beim Venty zählen die Boost-Aufschläge
  mit: Ein Boost-Modus, der selbst mit dem niedrigsten Ziel über der Grenze läge, wird abgelehnt, und einer, der am
  Gerät gewählt wurde, geht zurück auf Normal.
- **Warnen bei langem Heizen ohne Bedienung**: eine Benachrichtigung mit **Heizung aus** und
  **Weiter heizen**, wenn so lange niemand etwas geändert hat.
- **Danach die Heizung ausschalten**: wenn niemand auf die Warnung reagiert. Ein laufender Ablauf endet dann. **Ausprobieren** zeigt
  die Warnung einmal.

<!-- screenshot: settings-safety -->
![Die Seite Sicherheit mit eingeschalteter Zielgrenze](../images/de/settings-safety.png)
