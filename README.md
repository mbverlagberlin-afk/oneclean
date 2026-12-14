# OneClean

Android-App von OneMultimedia (OneBerlin Media): Kalender und Speicher aufräumen, ungenutzte Apps finden.
Kostenlos mit allen Funktionen, finanziert durch gekennzeichnete Awin-Partnerwerbung. Die Kalender-, Speicher- und App-Daten bleiben auf dem Gerät.

- Kostenlos: alle Funktionen (doppelte und alte Termine löschen, Speicher aufräumen, ungenutzte Apps ansehen und deinstallieren), mit Partnerwerbung
- Pro (3,99 € einmalig): dieselben Funktionen ohne Werbung

Werbung: Die Banner stehen in `ads.json` (Originalbanner aus dem Awin-Konto) und lassen sich ohne App-Update ändern. Nur https-Adressen, mit Pro wird nichts geladen.

Bauen: GitHub Actions (`Build`). Mit `release_tag` (z. B. `v0.1.0`) wird die APK als Release veröffentlicht.
Hinweis: `release.keystore` signiert die Test-/Direktdownload-Versionen.
