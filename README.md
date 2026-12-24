# Blitzputz

Kostenlose Android-App von OneBerlinMedia zum Aufräumen: Fotos, Videos, Downloads, Apps, Zwischenspeicher, SMS, Anrufliste und Kalender.
Ohne Werbung, ohne Pro-Version, ohne Tracking. Bis Version 1.4.0 hieß die App OneClean.

## Aufbau
- `direct`: APK zum Herunterladen, mit eigener Update-Funktion und vollem Speicherzugriff
- Zum Löschen von SMS wird Blitzputz kurz die SMS-App (`Phone.kt`), Android erlaubt es sonst nicht
- Paketname `de.onemultimedia.oneclean` und `release.keystore` müssen bleiben, sonst bekommen installierte Apps keine Updates mehr.

## Neue Version veröffentlichen
1. `VERSION` und `CHANGELOG.md` anpassen und auf `main` bringen
2. GitHub baut, testet auf Android 10, 14 und 16 und veröffentlicht die neue Nummer nur bei bestandenem Test. Den Tag setzt GitHub selbst.
   Bleibt `VERSION` gleich, wird nichts veröffentlicht.
   Installierte Apps bieten das Update beim nächsten Start an.

## Texte
Der Quelltext ist Deutsch, Übersetzungen liegen in `app/src/main/assets/i18n`. `python3 tools/texte.py` findet fehlende Texte.

## Fremde Bestandteile
- Symbole `i_*.xml`: Material Icons von Google, Apache-Lizenz 2.0
