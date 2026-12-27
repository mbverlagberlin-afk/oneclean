# Blitzputz

Kostenlose Android-App von OneBerlinMedia zum Aufräumen: Fotos, Videos, Downloads, Apps, Zwischenspeicher, SMS, Anrufliste und Kalender.
Ohne Pro-Version, ohne Tracking. Die Fassung von der Webseite zeigt ein Banner von oneberlinmedia.de, die Fassung für Google Play hat keinen Internetzugang und keine Werbung. Bis Version 1.4.0 hieß die App OneClean.

## Aufbau
- `direct`: APK zum Herunterladen, mit eigener Update-Funktion
- `play`: gleiche App für Google Play, Updates über Googles Update-Funktion
- Zum Löschen von SMS wird Blitzputz kurz die SMS-App (`Phone.kt`), Android erlaubt es sonst nicht
- Paketname `de.onemultimedia.oneclean` und `release.keystore` müssen bleiben, sonst bekommen installierte Apps keine Updates mehr.

## Neue Version veröffentlichen
1. `VERSION` und `CHANGELOG.md` anpassen und auf `main` bringen
2. GitHub baut, testet auf Android 10, 14 und 16 und veröffentlicht die neue Nummer nur bei bestandenem Test. Den Tag setzt GitHub selbst.
   Bleibt `VERSION` gleich, wird nichts veröffentlicht.
   Installierte Apps bieten das Update beim nächsten Start an.

## Google Play
`gradle :app:bundlePlayRelease` baut die Fassung für den Play Store. Sie kann dasselbe wie die Fassung von der Webseite, nur Updates lädt und installiert dort Google (`app/src/play`).
Zum Hochladen gehört der Schlüssel aus `play-key.properties`, der nie ins Repository kommt. Texte, Bilder und Antworten für die Play Console: [`store/play/ANLEITUNG.md`](store/play/ANLEITUNG.md).

## Texte
Der Quelltext ist Deutsch, Übersetzungen liegen in `app/src/main/assets/i18n`. `python3 tools/texte.py` findet fehlende Texte.

## Fremde Bestandteile
- Symbole `i_*.xml`: Material Icons von Google, Apache-Lizenz 2.0
