# Blitzputz in die Google Play Console bringen

Alles zum Ausfüllen, Schritt für Schritt. Diese Seite kann auch ein Helfer im Browser abarbeiten.
An der App wird nichts geändert: Alle Funktionen und Zugriffe bleiben. Die Zustimmung zu Googles Verträgen und Erklärungen gibt der Besitzer des Kontos selbst.

| | |
|---|---|
| App-Name | Blitzputz: Handy aufräumen |
| Paketname | `de.onemultimedia.oneclean` |
| Version | 2.4.0 (Versionscode 20400) |
| Datei | [Blitzputz-2.4.0-play.aab](https://raw.githubusercontent.com/mbverlagberlin-afk/eigener-app-store-auf-webseite/app-dateien/Blitzputz-2.4.0-play.aab) |
| Sprache | Deutsch – de-DE |
| Art | App, kostenlos |
| Kategorie | Tools |
| E-Mail | kontakt@oneberlinmedia.de |
| Website | https://oneberlinmedia.de/app-store/ |
| Datenschutzerklärung | https://oneberlinmedia.de/app-store/oneclean/datenschutz/ |

## Store-Eintrag

**Kurze Beschreibung**

```
Räumt Fotos, Dateien, SMS, Anrufe und Kalender auf. Kostenlos, ohne Werbung.
```

**Vollständige Beschreibung**

```
Blitzputz findet, was auf deinem Handy überflüssig ist, und löscht es erst, wenn du zustimmst. Alles passiert auf deinem Gerät. Es gibt keine Werbung, kein Konto und keine Bezahlversion.

FOTOS UND VIDEOS
• Doppelte Fotos und Videos finden, das älteste Exemplar bleibt erhalten
• Große und alte Videos und Fotos anzeigen
• Screenshots und empfangene Bilder aus Messengern durchsehen
• Papierkorb der Galerie leeren

DATEIEN
• Alte und doppelte Downloads
• Temporäre Dateien, leere Ordner und alte Installationsdateien
• Große Dateien über 100 MB

SMS UND ANRUFE
• Alte Bestätigungscodes und Nachrichten von Firmen löschen
• SMS löschen, die älter als ein Jahr sind
• Verpasste, abgelehnte und alte Anrufe aus der Liste entfernen

KALENDER UND APPS
• Doppelte Termine finden
• Vergangene Termine auf einmal löschen, zukünftige bleiben stehen
• Apps anzeigen, die du lange nicht geöffnet hast
• Zwischenspeicher der Apps leeren (ab Android 11)

WIDGETS
• Speicher groß und klein mit Knopf zum Reinigen
• Schnellzugriff auf Fotos, SMS, Anrufe und Kalender

DU BEHÄLTST DIE KONTROLLE
• Jede Datei lässt sich einzeln an- und abwählen
• Vor dem Löschen fragt die App nach. Für den Knopf im Widget stimmst du beim ersten Mal zu, danach löscht er sofort
• Gelöschtes lässt sich nicht wiederherstellen, schau die Auswahl deshalb kurz durch

WARUM DIE APP ZUGRIFFE BRAUCHT
Blitzputz fragt nur nach dem Zugriff, den der gewählte Bereich braucht. Für „SMS aufräumen“ muss Blitzputz kurz deine SMS-App sein, denn Android erlaubt das Löschen nur ihr. Danach stellst du deine gewohnte SMS-App wieder ein. Kein Zugriff wird genutzt, um Daten zu übertragen: Die Fassung aus Google Play hat keine Internet-Berechtigung.

Eine App von OneBerlinMedia aus Berlin.
```

**Bilder** (in diesem Ordner)

- App-Symbol: [symbol.png](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/symbol.png)
- Vorstellungsgrafik: [titelbild.png](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/titelbild.png)
- Screenshots in dieser Reihenfolge: [1-start](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/1-start.png), [2-ergebnis](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/2-ergebnis.png), [3-fotos](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/3-fotos.png), [4-sms](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/4-sms.png), [5-anrufe](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/5-anrufe.png), [6-kalender](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/6-kalender.png), [7-widgets](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/7-widgets.png), [8-dunkel](https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/store/play/8-dunkel.png)

## App-Inhalte

| Frage | Antwort |
|---|---|
| Werbung | Nein |
| App-Zugriff | Alle Funktionen sind ohne besonderen Zugang nutzbar |
| Zielgruppe | Nur „18 Jahre und älter“ (richtet sich an Erwachsene) |
| Werbe-ID | Nein |
| Nachrichten-App, Behörden-App | Nein |
| Finanzfunktionen | Keine |
| Gesundheit | Keine Gesundheitsfunktionen |

**Altersfreigabe:** Kategorie „Alle anderen App-Typen“. Alle Fragen Nein.

**Datensicherheit:**

- Daten erhoben oder weitergegeben: **Nein**. Alles bleibt auf dem Gerät, die Play-Fassung hat keine Internet-Berechtigung.
- Falls Google trotzdem nach Konto oder Löschung fragt: keine Konten, keine Daten bei uns

## Erklärungen zu den Berechtigungen

Google fragt nach dem Hochladen der AAB unter „App-Inhalte“ → „Berechtigungen für den Zugriff auf vertrauliche Daten“. Die Texte sind wahr und auf Englisch, weil die Prüfung international ist. Videos liegen in diesem Ordner und lassen sich direkt verlinken.

**Alle Dateien (MANAGE_EXTERNAL_STORAGE)**, Video: https://github.com/mbverlagberlin-afk/oneclean/blob/main/store/play/video-dateizugriff.mp4
Verwendung: Dateiverwaltung, Kernfunktion der App.

```
Blitzputz is a file management and clean-up app. Its core feature is to scan the shared storage for duplicate files, temporary files, old downloads, installer files, large files and empty folders of any type and to delete the files the user selects. MediaStore and the Storage Access Framework cannot cover this: MediaStore does not list non-media files, partial downloads or empty folders, and the document picker does not allow access to the whole storage or the Download root folder. Without this access the core feature does not work. All processing happens on the device. The app has no INTERNET permission. Nothing is deleted without the user's consent.
```

**SMS (READ_SMS, RECEIVE_SMS)**, Video: https://github.com/mbverlagberlin-afk/oneclean/blob/main/store/play/video-sms.mp4
Verwendung: Standard-App für SMS (nur während des Aufräumens).

```
Blitzputz helps users delete old text messages: expired verification codes, messages from companies and messages older than one year. READ_SMS is used to show these messages so that the user can choose. Android allows only the default SMS app to delete messages, so the user is asked to set Blitzputz as default SMS app for the clean-up and is guided back to the previous app right afterwards. RECEIVE_SMS is required for that role, so messages arriving in the meantime are stored in the system SMS storage and not lost. Blitzputz never sends messages. All processing happens on the device. The app has no INTERNET permission.
```

**Anrufliste (READ_CALL_LOG, WRITE_CALL_LOG)**, Video: https://github.com/mbverlagberlin-afk/oneclean/blob/main/store/play/video-anrufliste.mp4

```
Blitzputz shows missed, rejected and old calls and deletes the entries the user selects from the call log. READ_CALL_LOG is needed to list the entries, WRITE_CALL_LOG to delete them. There is no other Android API to remove call log entries. All processing happens on the device. The app has no INTERNET permission.
```

**Fotos und Videos (READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)**
Verwendung: Kernfunktion, häufiger Zugriff nötig.

```
Finding duplicate, large and old photos and videos is a core feature. The app must compare all images and videos on the device. The photo picker only returns single items chosen by the user and cannot find duplicates.
```

**Was passieren kann:** Google lässt SMS und Anrufliste nur für wenige Arten von Apps zu und prüft das streng. Aufräum-Apps stehen nicht ausdrücklich auf der Liste. Eine Ablehnung ist also möglich. Dann bitte den Wortlaut der Ablehnung sichern und nichts an der App ändern, ohne den Besitzer zu fragen.

## Test und Veröffentlichung

1. „Testen“ → „Geschlossener Test“ → Länder Deutschland, Österreich, Schweiz.
2. Tester: E-Mail-Liste „AppVorkoster Blitzputz“ mit der CSV aus AppVorkoster (WordPress). Rückmeldungen an kontakt@oneberlinmedia.de.
3. Release erstellen, bei der App-Signatur Googles Vorschlag annehmen und die AAB hochladen.
4. Versionshinweise eintragen und zur Überprüfung senden:

```
<de-DE>
Erste Fassung im Play Store. Danke fürs Ausprobieren!
</de-DE>
```

Bei einem privaten Entwicklerkonto, das nach dem 13. November 2023 erstellt wurde, verlangt Google 12 Tester über 14 Tage. Danach lässt sich der Zugriff auf die Produktion beantragen.

## Gut zu wissen

- **Updates:** Die App sucht selbst nach neuen Fassungen. In der Play-Fassung lädt und installiert Google, in der Fassung von der Webseite macht es die App selbst.
- Nur die AAB hochladen, nie die APK von der Webseite.
- Wer die App schon von der Webseite hat, muss sie vor der Play-Fassung entfernen, weil Google anders signiert. Daten in der App gehen dabei verloren, wenn es keine eigene Sicherung gibt.
