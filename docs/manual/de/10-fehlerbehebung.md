# 10. Fehlerbehebung

[Inhalt](README.md) · Zurück: [Backup](09-backup.md) · Weiter: [FAQ](11-faq.md)

Die technische Liste bekannter Geräte-Eigenheiten steht (auf Englisch) in
[docs/troubleshooting.md](../../troubleshooting.md). Hier die häufigen Probleme in einfachen Worten.

## Das Gerät erscheint nicht in der Suche

1. Ist das Gerät eingeschaltet und in der Nähe des Handys?
2. Ist es noch mit etwas anderem verbunden (PC, offizielle App, zweites Handy)? Trenne das zuerst.
3. Ist Bluetooth an? Zeigt die App **Bluetooth ist ausgeschaltet.**, tippe auf **Bluetooth
   einschalten**.
4. Tippe auf **Erneut suchen**.

## Der Venty zeigt „PAr“ oder das Koppeln klappt nicht

Der Venty darf **nicht** gekoppelt werden. Verbinde ihn nicht in den Bluetooth-Einstellungen des
Handys, sondern nur in der App. Hast du ihn schon gekoppelt, entferne ihn aus den
Bluetooth-Einstellungen und verbinde ihn erneut in der App.

## Die Verbindung kommt nicht zustande oder bricht ab

- Die App versucht es von selbst weiter. Tippe auf **Jetzt verbinden**, um es sofort zu versuchen.
- Gelegentliche Fehlschläge sind unter Android normal; die App versucht es sofort mehrmals.
- Nach dem Aus- und Einschalten von Bluetooth steht dort **Bluetooth ist aus · verbindet, sobald es
  wieder an ist**, und die App verbindet, sobald Bluetooth wieder an ist.

<!-- screenshot: device-control-disconnected -->
![Die Steuerseite, solange das Gerät noch nicht verbunden ist](../images/de/device-control-disconnected.png)

## Der Venty zeigt keine aktuelle Temperatur

Das ist normal: Der Venty meldet seine aktuelle Temperatur nicht über Bluetooth. Die App zeigt das
Ziel und sagt dir, wann das Gerät **bereit** ist.

## Der Venty schaltet sich nach etwa 2 Minuten auf Temperatur ab

Das ist die eigene Abschaltautomatik des Venty. Schalte in den Geräte-Einstellungen (Regler-Symbol)
**Anlassen, solange die App verbunden ist** ein. Solange ein Ablauf pausiert ist oder auf „Weiter“ wartet,
schaltet der Venty trotzdem ab.

## Beim Antippen der Bedienung passiert nichts

Ein Ablauf läuft, und während er läuft, ist die Bedienung gesperrt (**Gesperrt, solange der Ablauf
läuft**). Tippe auf **Entsperren**, oder **Pause** / **Abbrechen** für den Ablauf.

## Das Widget zeigt kein Gerät

**Noch kein Gerät gemerkt – verbinde es einmal in der App.** Verbinde das Gerät einmal in der App und
tippe dann im Widget auf **Gerät wählen**.

## Die Benachrichtigungs-Insel (HyperOS) lässt sich nicht zum Trennen wegwischen

Das Wegwischen meldet HyperOS der App nicht. Nutze den Knopf **Trennen** in der Benachrichtigung.

## Die Werte sehen falsch aus

Vergleiche mit der Anzeige am Gerät. Für einen Fehlerbericht: **Verlauf** → **Protokoll** → ⋮ →
**Bluetooth-Rohdaten**, **Nur Änderungen** einschalten und **Kopieren**. Dann das Problem melden
(siehe [FAQ](11-faq.md)).
