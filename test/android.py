#!/usr/bin/env python3
"""Bedient die App auf einem Emulator und prüft am Dateisystem, was gelöscht wurde und was erhalten blieb.

Aufruf: android.py <OneClean-1.4.0.apk> <echte APK> <Test-APK 1.9.0> <Test-APK 1.9.1>
"""
import hashlib, http.server, json, os, random, re, struct, subprocess, sys, threading, time, traceback, urllib.request, zlib
import xml.etree.ElementTree as ET

OLD, REAL, V1, V2 = sys.argv[1:5]
PKG = "de.onemultimedia.oneclean"
OUT = "test/out"
os.makedirs(OUT, exist_ok=True)
EN = json.load(open("app/src/main/assets/i18n/en.json", encoding="utf-8"))
results = []


def adb(*a, check=False):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=180)
    if check and r.returncode:
        raise RuntimeError(f"adb {a}: {r.stdout}{r.stderr}")
    return (r.stdout + r.stderr).strip()


def sh(cmd):
    return adb("shell", cmd)


SDK = int(sh("getprop ro.build.version.sdk"))


def T(key, *args):
    s = EN[key]
    for i, a in enumerate(args, 1):
        s = s.replace(f"%{i}$s", str(a))
    return s.replace("%%", "%")


popups = 0


def ad_close(ns):
    """Das X eines Werbefensters: Es liegt innerhalb der Bannerseite, die ihre Höhe als Titel meldet."""
    for w in ns:
        if w["text"].startswith("hoehe:"):
            a, b, c, d = map(int, re.findall(r"-?\d+", w["bounds"]))
            for n in ns:
                if "Schließen" in (n["text"], n["content-desc"]):
                    e, f, g, h = map(int, re.findall(r"-?\d+", n["bounds"]))
                    if a <= e and b <= f and g <= c and h <= d:
                        return n


def live():
    q = urllib.request.Request("https://oneberlinmedia.de/wp-json/holdir-plus/v1/banner", b'{"form":"handy","live":true}', {"Content-Type": "application/json", "User-Agent": "Blitzputz-Test"})
    return json.load(urllib.request.urlopen(q, timeout=30))


def ads(on):
    """Mit Werbung läuft nur die Prüfung der Werbung selbst. Sonst schöbe sie sich je nach Kampagne zwischen die Schritte."""
    sh(f"settings put global holdir_ohne_werbung {0 if on else 1}")


def check_ads():
    """Nach dem Start: Das laufende Werbefenster kommt und geht mit dem X, das Banner steht auf der Startseite."""
    now, end = live(), time.time() + 60
    while now["fenster"] and not popups and time.time() < end:
        nodes()
    assert popups or not now["fenster"], "Werbefenster fehlt"
    if now["banner"]:
        wait(now["banner"]["label"], exact=True); wait(now["banner"]["title"], exact=True)


def nodes():
    global popups
    for _ in range(6):
        sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
        x = subprocess.run(["adb", "exec-out", "cat", "/sdcard/ui.xml"], capture_output=True).stdout.decode("utf-8", "ignore")
        if x.startswith("<?xml"):
            ns = [n.attrib for n in ET.fromstring(x).iter("node")]
            # Hängt ein Systemdienst des Emulators, liegt dessen Meldung über der App. Meldungen über Blitzputz selbst bleiben ein Fehler.
            stuck = next((n["text"] for n in ns if "responding" in n["text"]), None)
            if stuck and "Blitzputz" not in stuck:
                touch(next(n for n in ns if n["text"] == "Wait"))
                continue
            x = ad_close(ns)
            if x:
                popups += 1
                if popups == 1:
                    shot("popup")
                touch(x)
                continue
            return ns
        time.sleep(1)
    return []


def find(text, ns, exact=False):
    for n in ns:
        for v in (n["text"], n["content-desc"]):
            if v and ((v.lower() == text.lower()) if exact else (text.lower() in v.lower())):
                return n


def wait(text, secs=30, exact=False):
    end = time.time() + secs
    ns = []
    while time.time() < end:
        ns = nodes()
        n = find(text, ns, exact)
        if n:
            return n
        time.sleep(0.7)
    shot("fehler")
    raise AssertionError(f"„{text}“ nicht gefunden. Sichtbar: {[x['text'] for x in ns if x['text']][:40]}")


def touch(n):
    a, b, c, d = map(int, re.findall(r"\d+", n["bounds"]))
    sh(f"input tap {(a + c) // 2} {(b + d) // 2}")
    time.sleep(0.8)


W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])


def tap(text, secs=30, exact=False):
    touch(wait(text, secs, exact))


def scroll_tap(text, exact=False):
    for _ in range(14):
        n = find(text, nodes(), exact)
        if n:
            y = int(re.findall(r"\d+", n["bounds"])[1])
            if y < H * 0.88:
                touch(n)
                return
        sh(f"input swipe {W // 2} {int(H * .7)} {W // 2} {int(H * .4)} 350")
        time.sleep(0.6)
    shot("fehler")
    raise AssertionError(f"„{text}“ beim Scrollen nicht gefunden")


def shot(name):
    with open(f"{OUT}/{SDK}-{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)


def start():
    sh(f"am force-stop {PKG}")
    sh(f"am start -W -n {PKG}/.MainActivity")
    time.sleep(1.5)


def back():
    sh("input keyevent KEYCODE_BACK")
    time.sleep(1)


def exists(p):
    return sh(f"[ -e '{p}' ] && echo ja") == "ja"


def png(path, seed, w=700, h=500):
    r = random.Random(seed)
    c = [r.randrange(256) for _ in range(6)]
    raw = b"".join(b"\0" + b"".join(bytes(((c[0] * x // w + c[3]) & 255, (c[1] * y // h + c[4]) & 255, (c[2] + r.randrange(24)) & 255)) for x in range(w)) for y in range(h))
    ch = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    open(path, "wb").write(b"\x89PNG\r\n\x1a\n" + ch(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + ch(b"IDAT", zlib.compress(raw, 1)) + ch(b"IEND", b""))


def push(local, remote, date=None):
    sh(f"mkdir -p '{os.path.dirname(remote)}'")
    adb("push", local, remote, check=True)
    if date:
        sh(f"touch -d '{date}T10:00:00' '{remote}'")


def scan():
    if SDK < 30:
        for f in sh(f"find {S}/ -name '*.png'").split("\n"):
            sh(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file://{f.replace(' ', '%20').replace('/sdcard/', '/storage/emulated/0/', 1)}'")
    sh("content call --uri content://media --method scan_volume --arg external_primary")
    time.sleep(3)


S = "/sdcard"


def seed():
    for i in (1, 2, 3, 4, 5):
        png(f"{OUT}/p{i}.png", i)
    push(f"{OUT}/p1.png", f"{S}/DCIM/Camera/urlaub.png", "2025-05-01")
    push(f"{OUT}/p1.png", f"{S}/Pictures/urlaub-kopie.png", "2025-06-01")
    push(f"{OUT}/p1.png", f"{S}/Download/urlaub (1).png", "2025-07-01")
    push(f"{OUT}/p2.png", f"{S}/DCIM/Camera/einzeln.png")
    push(f"{OUT}/p3.png", f"{S}/Pictures/Screenshots/Screenshot_1.png")
    push(f"{OUT}/p4.png", f"{S}/Pictures/Screenshots/Screenshot_2.png")
    for name, text in (("a", "Reste"), ("b", "Rechnung 1"), ("c", "Rechnung 2")):
        open(f"{OUT}/{name}.txt", "w").write(text * 5000)
    push(f"{OUT}/a.txt", f"{S}/Download/abbruch.crdownload", "2025-01-01")
    push(f"{OUT}/a.txt", f"{S}/Download/laeuft-noch.crdownload")
    push(f"{OUT}/b.txt", f"{S}/Download/rechnung.pdf", "2025-01-01")
    push(f"{OUT}/b.txt", f"{S}/Download/rechnung (1).pdf", "2025-02-01")
    push(f"{OUT}/c.txt", f"{S}/Download/andere.pdf")
    push(OLD, f"{S}/Download/OneClean-1.4.0.apk")
    sh(f"mkdir -p {S}/Download/leer/tief {S}/Download/voll/leer2 {S}/Download/frisch; echo x > {S}/Download/voll/datei.xyz")
    sh(f"touch -d 2025-01-01T10:00:00 {S}/Download/leer/tief {S}/Download/voll/leer2; touch -d 2025-01-01T10:00:00 {S}/Download/leer")
    sh(f"dd if=/dev/zero of={S}/Download/abbild.iso bs=1048576 count=101")
    scan()
    for _ in range(60):
        if media_known() >= 6:
            return
        time.sleep(1)
    raise AssertionError(f"Mediathek kennt nur {media_known()} Testbilder")


# ---------- Tests ----------

def media_known():
    return sh("content query --uri content://media/external/images/media --projection _data").count(".png")


def t_umstieg():
    """OneClean 1.4.0 lässt sich mit der echten neuen APK aktualisieren (gleicher Paketname, Schlüssel, höhere Nummer)."""
    adb("install", "-r", OLD, check=True)
    start()
    time.sleep(2)
    adb("install", "-r", REAL, check=True)
    time.sleep(8)  # Android 10 beendet die ersetzte App verzögert und bricht dabei einen sofortigen Neustart ab
    ads(True)
    start()
    wait(T("OneClean heißt jetzt Blitzputz"))
    shot("00-umstieg")
    tap("OK", exact=True)
    wait(T("Alle Funktionen sind für alle frei."))
    try:
        check_ads()
        shot("01-start")
    finally:
        ads(False)


def t_schnellpruefung():
    adb("install", "-r", V1, check=True)
    seed()
    start()
    tap(T("Jetzt prüfen"), exact=True)
    if SDK >= 30:
        wait(T("Zugriff auf den Speicher"))
        shot("02-zugriff")
        tap(T("Erlauben"), exact=True)
        time.sleep(3)
        sh(f"appops set --uid {PKG} MANAGE_EXTERNAL_STORAGE allow")
        time.sleep(1)
        if find(T("Ergebnis"), nodes()) is None and PKG not in sh("dumpsys activity activities | grep -m1 ResumedActivity"):
            back()
        if PKG not in sh("dumpsys activity activities | grep -m1 ResumedActivity"):
            start()
            tap(T("Jetzt prüfen"), exact=True)
    else:
        tap("Allow", exact=True)
    wait(T("Ergebnis"), 60)
    shot("03-ergebnis")
    for g in ("Doppelte Fotos und Videos", "Temporäre Dateien und Logs", "Doppelte Dateien", "Installierte APK-Dateien"):
        wait(T(g), 5)
    tap(T("Doppelte Fotos und Videos"))
    wait(T("Größte zuerst"))
    time.sleep(1.5)
    shot("04-doppelte")
    back()
    wait(T("Ergebnis"))  # Zurück-Taste führt zur Übersicht, nicht aus der App
    tap(T("Jetzt bereinigen (%1$s)", "").split("(")[0].strip())
    wait(T("Das lässt sich nicht rückgängig machen."))
    shot("05-bestaetigung")
    assert exists(f"{S}/Pictures/urlaub-kopie.png"), "vor der Bestätigung gelöscht"
    tap(T("Ja, löschen"))
    wait("OK", 60, exact=True)
    shot("06-fertig")
    tap("OK", exact=True)
    weg = ["Pictures/urlaub-kopie.png", "Download/urlaub (1).png", "Download/abbruch.crdownload", "Download/rechnung (1).pdf", "Download/OneClean-1.4.0.apk", "Download/leer", "Download/voll/leer2"]
    da = ["DCIM/Camera/urlaub.png", "DCIM/Camera/einzeln.png", "Pictures/Screenshots/Screenshot_1.png", "Download/laeuft-noch.crdownload", "Download/rechnung.pdf", "Download/andere.pdf", "Download/frisch", "Download/voll/datei.xyz", "Download/abbild.iso", "Pictures", "DCIM"]
    falsch = [f"noch da: {p}" for p in weg if exists(f"{S}/{p}")] + [f"FEHLT: {p}" for p in da if not exists(f"{S}/{p}")]
    assert not falsch, falsch


def t_einzelauswahl():
    """Downloads: eine große Datei auswählen und löschen, der Rest bleibt."""
    start()
    scroll_tap(T("Dateien"), exact=True)
    wait(T("Beliebigen Ordner aufräumen"))
    shot("06b-dateien")
    tap(T("Downloads aufräumen"))
    tap(T("Große Dateien (über 100 MB)"), 40)
    wait("abbild.iso")
    tap(T("%1$s löschen", 0), exact=True)  # ohne Auswahl passiert nichts
    assert exists(f"{S}/Download/abbild.iso")
    tap("abbild.iso")
    shot("07-auswahl")
    tap(T("%1$s löschen (%2$s)", 1, "101.0 MB"))
    tap(T("Ja, löschen"))
    tap("OK", 60, exact=True)
    assert not exists(f"{S}/Download/abbild.iso") and exists(f"{S}/Download/andere.pdf")


def t_nur_fotos():
    """Ohne vollen Speicherzugriff: Android fragt beim Löschen selbst nach."""
    if SDK >= 30:
        sh(f"appops set --uid {PKG} MANAGE_EXTERNAL_STORAGE deny")
        for p in ("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_EXTERNAL_STORAGE"):
            sh(f"pm grant {PKG} android.permission.{p}")
        time.sleep(1)
    start()
    scroll_tap(T("Fotos und Videos"), exact=True)
    wait(T("Große Videos"))
    shot("07b-fotos")
    tap(T("Screenshots"), exact=True)
    wait("Screenshot_1.png", 40)
    tap(T("Alle auswählen"))
    time.sleep(1)
    shot("08-screenshots")
    tap(T("%1$s löschen (%2$s)", 2, "").split("(")[0].strip())
    tap(T("Ja, löschen"))
    if SDK >= 30:
        wait("Allow", 20, exact=True)
        shot("09-android-fragt")
        tap("Allow", exact=True)
    tap("OK", 60, exact=True)
    assert not exists(f"{S}/Pictures/Screenshots/Screenshot_1.png"), "Screenshot noch da"
    assert exists(f"{S}/DCIM/Camera/einzeln.png")
    if SDK >= 30:
        sh(f"appops set --uid {PKG} MANAGE_EXTERNAL_STORAGE allow")


def t_kalender():
    for p in ("READ_CALENDAR", "WRITE_CALENDAR"):
        sh(f"pm grant {PKG} android.permission.{p}")
    sync = "caller_is_syncadapter=true&account_name=test&account_type=LOCAL"
    sh(f"content insert --uri 'content://com.android.calendar/calendars?{sync}' --bind account_name:s:test --bind account_type:s:LOCAL --bind name:s:Test --bind calendar_displayName:s:Test --bind calendar_color:i:255 --bind calendar_access_level:i:700 --bind ownerAccount:s:test --bind visible:i:1 --bind sync_events:i:1")
    cal = re.findall(r"_id=(\d+)", sh("content query --uri content://com.android.calendar/calendars --projection _id"))[-1]
    now = int(time.time() * 1000)

    def ev(title, start, extra=""):
        sh(f"content insert --uri content://com.android.calendar/events --bind calendar_id:i:{cal} --bind title:s:{title} --bind dtstart:l:{start} --bind eventTimezone:s:UTC " + (extra or f"--bind dtend:l:{start + 3600000}"))
    for _ in range(3):
        ev("Zahnarzt", now + 86400000)
    ev("Uralt", now - 800 * 86400000)
    ev("Neu", now + 2 * 86400000)
    ev("Gestern", now - 86400000)
    ev("Vorhin", now - 3 * 3600000)
    heute = now // 86400000 * 86400000
    ev("Heute", heute, f"--bind dtend:l:{heute + 86400000} --bind allDay:i:1")
    ev("Kurs", now - 300 * 86400000, "--bind duration:s:PT1H --bind rrule:s:'FREQ=WEEKLY;COUNT=5'")
    ev("Umzug", now - 200 * 86400000, "--bind duration:s:PT1H --bind rrule:s:'FREQ=WEEKLY;COUNT=2'")
    umzug = re.search(r"_id=(\d+)", sh("content query --uri content://com.android.calendar/events --projection _id --where \"title='Umzug'\"")).group(1)
    ev("Verlegt", now + 5 * 86400000, f"--bind dtend:l:{now + 5 * 86400000 + 3600000} --bind original_id:i:{umzug} --bind originalInstanceTime:l:{now - 193 * 86400000}")
    for _ in range(2):
        ev("Serie", now - 900 * 86400000, "--bind duration:s:PT1H --bind rrule:s:FREQ=WEEKLY")
    # Laufende Serien: Die alten Termine müssen verschwinden, die zukünftigen genau gleich bleiben
    tag = now // 86400000 * 86400000
    ev("Zaehlkurs", now - 210 * 86400000 + 7200000, "--bind duration:s:P3600S --bind rrule:s:'FREQ=WEEKLY;COUNT=60'")
    ev("Zweiwoechig", now - 401 * 86400000 + 7200000, "--bind duration:s:PT1H --bind rrule:s:'FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH'")
    ev("Monatlich", now - 500 * 86400000, "--bind duration:s:PT1H --bind rrule:s:FREQ=MONTHLY")
    ev("Taeglich", tag - 50 * 86400000, "--bind duration:s:P1D --bind allDay:i:1 --bind rrule:s:FREQ=DAILY")
    ev("Jahrestag", tag - 1000 * 86400000, "--bind duration:s:P1D --bind allDay:i:1 --bind rrule:s:FREQ=YEARLY")
    ev("Putzen", now - 100 * 86400000 + 7200000, "--bind duration:s:PT1H --bind rrule:s:FREQ=WEEKLY")
    putzen = re.search(r"_id=(\d+)", sh("content query --uri content://com.android.calendar/events --projection _id --where \"title='Putzen'\"")).group(1)
    ev("Putzverlegt", now - 50 * 86400000, f"--bind dtend:l:{now - 50 * 86400000 + 3600000} --bind original_id:i:{putzen} --bind originalInstanceTime:l:{now - 51 * 86400000 + 7200000}")

    def instanzen(von, bis):
        # Dauer und Beginn kommen aus der Berechnung von Android, nicht aus der App
        r = re.findall(r"title=(\w+), begin=(\d+), end=(\d+)", sh(f"content query --uri content://com.android.calendar/instances/when/{von}/{bis} --projection title:begin:end"))
        return sorted((t, int(b), int(e)) for t, b, e in r)
    laufend = {"Serie", "Zaehlkurs", "Zweiwoechig", "Monatlich", "Taeglich", "Jahrestag", "Putzen"}
    alle = instanzen(now - 1100 * 86400000, now + 1000 * 86400000)
    zukunft = [x for x in alle if x[2] > now]
    assert laufend <= {x[0] for x in zukunft} and laufend <= {x[0] for x in alle if x[2] <= now}, "Testserien fehlen"
    titles = lambda: sorted(re.findall(r"title=(\w+)", sh("content query --uri content://com.android.calendar/events --projection title --where 'deleted=0'")))
    assert titles().count("Zahnarzt") == 3, f"Testtermine fehlen: {titles()}"
    start()
    scroll_tap(T("Kalender"), exact=True)
    tap(T("Doppelte Termine"), 30)
    wait("Zahnarzt")
    shot("10-kalender")
    tap(T("%1$s löschen", 2), exact=True)
    tap(T("Ja, löschen"))
    tap("OK", 40, exact=True)
    t = titles()
    assert t.count("Zahnarzt") == 1 and t.count("Uralt") == 1 and t.count("Neu") == 1 and t.count("Serie") == 2, t
    zukunft = [x for x in instanzen(now - 1100 * 86400000, now + 1000 * 86400000) if x[2] > now]
    tap(T("Vergangene Termine (älter als 1 Jahr)"), exact=True)  # kürzt laufende Serien nur bis vor einem Jahr
    wait("Serie", exact=True)
    tap(T("%1$s löschen", 6), exact=True)
    tap(T("Ja, löschen"))
    tap("OK", 60, exact=True)
    rest = [x for x in instanzen(now - 1100 * 86400000, now + 1000 * 86400000) if x[2] <= now]
    assert min(x[1] for x in rest) > now - 367 * 86400000, f"älter als ein Jahr übrig: {rest[:5]}"
    assert any(x[0] == "Serie" and x[1] < now - 340 * 86400000 for x in rest), "Serie zu weit gekürzt"
    tap(T("Alle vergangenen Termine"), exact=True)
    wait("Gestern")
    shot("10b-vergangen")
    ns = nodes()
    assert not any(find(x, ns, True) for x in ("Zahnarzt", "Neu", "Heute", "Umzug", "Verlegt")), "Zukünftige Termine angeboten"
    tap("Gestern", exact=True)  # abwählen, der Termin muss bleiben
    tap(T("%1$s löschen", 10), exact=True)
    tap(T("Ja, löschen"))
    tap("OK", 60, exact=True)
    shot("10c-kalender-fertig")
    danach = instanzen(now - 1100 * 86400000, now + 1000 * 86400000)
    vorbei = {x[0] for x in danach if x[2] <= now}
    assert vorbei == {"Gestern", "Umzug"}, f"Alte Termine übrig: {vorbei}"
    neu = [x for x in danach if x[2] > now]
    assert neu == zukunft, f"Zukünftige Termine verändert: weg {sorted(set(zukunft) - set(neu))[:6]}, neu {sorted(set(neu) - set(zukunft))[:6]}"


def t_anrufe():
    """Verpasste Anrufe löschen, alle anderen bleiben."""
    now = int(time.time() * 1000)
    for nr, typ, tage in (("0301111", 3, 1), ("0302222", 3, 200), ("0303333", 1, 1), ("0304444", 2, 200), ("0305555", 5, 2)):
        sh(f"content insert --uri content://call_log/calls --bind number:s:{nr} --bind type:i:{typ} --bind date:l:{now - tage * 86400000} --bind duration:l:0 --bind new:i:0")
    nummern = lambda: sorted(re.findall(r"number=(\d+)", sh("content query --uri content://call_log/calls --projection number")))
    assert len(nummern()) == 5, f"Testanrufe fehlen: {nummern()}"
    start()
    scroll_tap(T("Anrufe"), exact=True)
    tap("Allow", exact=True)
    wait(T("Alle Anrufe"))
    assert find(T("Alte Anrufe (älter als 90 Tage)"), nodes()) and find(T("Abgelehnte und blockierte Anrufe"), nodes())
    shot("20-anrufe")
    tap(T("Verpasste Anrufe"))
    wait("0301111")
    tap(T("Alle auswählen"))
    shot("21-verpasst")
    tap(T("%1$s löschen", 2), exact=True)
    tap(T("Ja, löschen"))
    tap("OK", 40, exact=True)
    assert nummern() == ["0303333", "0304444", "0305555"], nummern()


def t_sms():
    """Alte Codes löschen. Blitzputz wird dafür kurz SMS-App, speichert neue SMS und gibt die Rolle wieder ab."""
    sh("cmd appops set com.android.shell WRITE_SMS allow")
    now = int(time.time() * 1000)
    def halter():
        if SDK < 29:
            return sh("settings get secure sms_default_application")
        if SDK > 29:
            return sh("cmd role get-role-holders android.app.role.SMS")
        # Android 10 kennt den Befehl noch nicht, dort steht die SMS-App nur in der Übersicht aller Rollen
        teil = sh("dumpsys role").split("android.app.role.SMS", 1)[-1].split("android.app.role.", 1)[0]
        m = re.search(r"holders[=:\s{\[]+([\w.]+)", teil)
        assert m, f"SMS-App nicht lesbar: {teil[:300]}"
        return m.group(1)
    vorher = halter()
    assert re.fullmatch(r"[a-z]\w*(\.\w+)+", vorher) and PKG not in vorher, f"Keine SMS-App: {vorher}"
    for wer, text, tage in (("MeineBank", "Ihr Code lautet 482913", 40), ("4915112345", "Your verification code is 7391", 3), ("MeineBank", "Ihr Code lautet 555111", 0),
                            ("Paketdienst", "Dein Paket kommt morgen", 60), ("4917655555", "Alles Gute zum Geburtstag", 500), ("4917655555", "Treffen um 1830 am Bahnhof", 10)):
        sh(f"su 2000 content insert --uri content://sms/inbox --bind address:s:{wer} --bind body:s:'{text}' --bind date:l:{now - tage * 86400000} --bind read:i:1 --bind type:i:1")
    texte = lambda: sh("content query --uri content://sms --projection body")
    if texte().count("body=") != 6:
        print("SMS-Einfügen:", sh("su 2000 content insert --uri content://sms/inbox --bind address:s:1 --bind body:s:x"), sh("cmd appops get com.android.shell"), flush=True)
    assert texte().count("body=") == 6, f"Test-SMS fehlen: {texte()}"
    start()
    scroll_tap("SMS", exact=True)
    tap("Allow", exact=True)
    wait(T("Alle SMS"))
    for g in ("Nachrichten von Firmen", "Alte SMS (älter als 1 Jahr)"):
        assert find(T(g), nodes()), g
    shot("22-sms")
    tap(T("Alte Bestätigungscodes"))
    wait("482913")
    ns = nodes()
    assert find("7391", ns) and not find("555111", ns) and not find("1830", ns), [n["text"] for n in ns]
    tap(T("Alle auswählen"))
    shot("23-codes")
    tap(T("%1$s löschen", 2), exact=True)
    tap(T("Ja, löschen"))
    wait(T("Blitzputz kurz als SMS-App einstellen"))
    shot("24-hinweis")
    assert texte().count("body=") == 6, "ohne Zustimmung gelöscht"
    tap(T("Weiter"), exact=True)
    time.sleep(2)
    shot("25-android-fragt")
    if SDK >= 29:
        tap("Blitzputz", exact=True)
        tap("Set as default", exact=True)
    else:
        tap("Yes", exact=True)
    time.sleep(1)
    shot("25b-gewaehlt")
    try:
        wait("OK", 40, exact=True)
    except AssertionError as e:
        raise AssertionError(f"{e} SMS-App: {halter()} " + sh("logcat -d -t 3000 | grep -iE 'role|SmsApplication|oneclean' | tail -25"))
    t = texte()
    assert t.count("body=") == 4 and "482913" not in t and "7391" not in t, t
    adb("emu", "sms", "send", "4917777777", "Neu waehrend des Aufraeumens", check=True)
    for _ in range(20):
        if "Neu waehrend" in texte():
            break
        time.sleep(1)
    assert texte().count("Neu waehrend") == 1, f"Neue SMS nicht gespeichert: {texte()}"
    assert halter() == PKG, f"Blitzputz ist nicht SMS-App: {halter()}"
    tap("OK", exact=True)
    wait(T("SMS-App zurückstellen"))
    shot("26-zurueckstellen")
    tap(T("Weiter"), exact=True)
    time.sleep(2)
    shot("27-android-zurueck")
    weg = []
    for i in range(12):  # Je nach Android-Version fragt das System direkt oder zeigt die Liste der Standard-Apps
        if PKG not in halter():
            break
        ns = nodes()
        weg.append([n["text"] for n in ns if n["text"]][:12])
        n = next((x for x in (find(s, ns, True) for s in ("OK", "Yes", "Set as default", "Messages", "SMS app", T("Weiter"))) if x and x["enabled"] == "true"), None)
        if n and n["text"] == "Set as default" and find("Messages", ns, True):
            touch(find("Messages", ns, True))
            n = find("Set as default", nodes(), True)
        if n:
            touch(n)
        time.sleep(1.5)
    shot("28-zurueckgestellt")
    print("Weg zurück:", weg, flush=True)
    assert halter() == vorher, f"SMS-App ist {halter()} statt {vorher}. Weg: {weg}"
    for _ in range(4):  # Zurück führt aus den Einstellungen wieder in die App
        if find(T("SMS aufräumen"), nodes()):
            break
        back()
    assert find(T("SMS aufräumen"), nodes()), "Zurück führt nicht wieder zu Blitzputz"
    assert not find(T("SMS-App zurückstellen"), nodes()), "fragt trotz Rückstellung noch einmal"
    start()
    wait(T("Alle Funktionen sind für alle frei."))
    assert not find(T("SMS-App zurückstellen"), nodes()), "Hinweis bleibt stehen"
    an = sh(f"dumpsys package {PKG}").split("enabledComponents:")
    assert len(an) < 2 or "SmsReceiver" not in an[1][:400], "SMS-Bausteine sind noch eingeschaltet"


def t_gesperrt():
    """Zugriff verweigert: Blitzputz erklärt das Freischalten und macht nach der Rückkehr von selbst weiter."""
    if SDK < 33:
        return
    for p in ("READ_SMS", "RECEIVE_SMS"):
        sh(f"pm revoke {PKG} android.permission.{p}")
        sh(f"pm clear-permission-flags {PKG} android.permission.{p} user-set user-fixed")
    # So sperrt Android Apps, die als Datei geladen wurden
    print("Sperre:", sh(f"cmd appops set {PKG} ACCESS_RESTRICTED_SETTINGS deny"), sh(f"cmd appops get {PKG} ACCESS_RESTRICTED_SETTINGS"), flush=True)
    start()
    scroll_tap("SMS", exact=True)
    time.sleep(2)
    shot("30-gesperrt")
    ns = nodes()
    print("Android zeigt:", [n["text"] for n in ns if n["text"]][:10], flush=True)
    n = find("Don’t allow", ns, True) or find("Don't allow", ns, True) or find("OK", ns, True) or find("Close", ns, True)
    if n:
        touch(n)
    wait(T("Zugriff freischalten"))
    shot("31-anleitung")
    tap(T("App-Info öffnen"), exact=True)
    time.sleep(2)
    shot("32-app-info")
    sh(f"cmd appops set {PKG} ACCESS_RESTRICTED_SETTINGS allow")
    for p in ("READ_SMS", "RECEIVE_SMS"):
        sh(f"pm grant {PKG} android.permission.{p}")
    back()
    wait(T("Alle SMS"))
    tap(T("Alte SMS (älter als 1 Jahr)"))
    tap(T("Alle auswählen"))
    tap(T("%1$s löschen", 1), exact=True)
    tap(T("Ja, löschen"))
    tap(T("Weiter"), exact=True)
    time.sleep(2)
    tap("Cancel", exact=True)
    wait(T("Es wurde nichts gelöscht, weil Blitzputz nicht als SMS-App eingestellt wurde."))
    shot("33-abgelehnt")
    tap(T("Abbrechen"))
    assert "Geburtstag" in sh("content query --uri content://sms --projection body"), "trotz Ablehnung gelöscht"


def t_apps_und_cache():
    sh(f"appops set {PKG} GET_USAGE_STATS allow")
    start()
    scroll_tap(T("App-Zwischenspeicher"))
    wait(T("App-Zwischenspeicher"), 40)
    wait("B", 20)
    shot("11-cache")
    if SDK >= 30:
        tap(T("Alle leeren"), exact=True)
        time.sleep(2)
        shot("12-cache-android")
        ns = nodes()
        n = next((x for x in ns if x["resource-id"] == "android:id/button1"), None)
        assert n, f"Android-Abfrage zum Leeren fehlt: {[x['text'] for x in ns if x['text']]}"
        touch(n)
        wait(T("App-Zwischenspeicher"), 40)
    start()
    scroll_tap(T("Ungenutzte Apps"))
    wait(T("Apps, die du seit 30 Tagen nicht geöffnet hast, nach Größe sortiert. Deinstalliert wird nur, wenn du es bestätigst.")[:30], 40)
    start()
    scroll_tap(T("Geräte-Check"))
    wait(T("Arbeitsspeicher"))
    shot("13-geraet")


def t_widgets():
    """Widget über die App hinzufügen, auf dem Startbildschirm wiederfinden und antippen."""
    def auf_startbildschirm(gesucht):
        sh("input keyevent KEYCODE_HOME")
        time.sleep(2)
        for _ in range(4):
            ns = [n for n in nodes() if n["package"] == PKG or n["text"] == gesucht]
            if find(gesucht, ns, True):
                return find(gesucht, ns, True)
            sh(f"input swipe {int(W * .85)} {H // 2} {int(W * .15)} {H // 2} 250")
            time.sleep(1.5)
            shot("41c-naechste-seite")
        raise AssertionError(f"Widget „{gesucht}“ nicht auf dem Startbildschirm: {[x['text'] for x in nodes() if x['text']][:30]}\n"
                             + sh(f"dumpsys appwidget | grep -B3 -A12 'Widgets:' ; dumpsys appwidget | grep -A6 {PKG} | tail -40") + "\n"
                             + sh("logcat -d -t 6000 | grep -iE 'launcher|appwidget|InstallShortcut|PinItem' | tail -60"))

    def hinzu(nr):
        start()
        tap(T("Einstellungen"), exact=True)
        tap("Widgets", exact=True)
        wait(T("Schnellzugriff"))
        if nr == 0:
            shot("40-widgets")
        for _ in range(6):
            alle = sorted((n for n in nodes() if n["text"] == T("Zum Startbildschirm hinzufügen")), key=lambda n: int(re.findall(r"\d+", n["bounds"])[1]))
            if nr < len(alle):
                break
            sh(f"input swipe {W // 2} {int(H * .7)} {W // 2} {int(H * .4)} 350")
            time.sleep(1)
        touch(alle[nr])
        time.sleep(2)
        shot(f"41-hinzu-{nr}")
        # Auf Android 10 heißt auch die Überschrift „Add to Home screen“, deshalb nur Schaltflächen
        n = next((x for x in nodes() if x["package"] != PKG and x["class"].endswith("Button") and re.fullmatch(r"add( automatically| to home screen)?", x["text"].lower())), None)
        assert n, f"Android fragt nicht nach dem Widget: {[x['text'] for x in nodes() if x['text']][:30]}"
        touch(n)
        time.sleep(4)
        shot(f"41b-danach-{nr}")

    hinzu(0)

    def muell(n):
        open(f"{OUT}/w.txt", "w").write(f"Widget {n} " * 5000)
        push(f"{OUT}/w.txt", f"{S}/Download/widget{n}.pdf", "2025-01-01")
        push(f"{OUT}/w.txt", f"{S}/Download/widget{n} (1).pdf", "2025-02-01")

    muell(1)
    sh(f"am force-stop {PKG}")
    sh(f"am start -W -n {PKG}/.MainActivity --es open clean")  # fremde App ohne Schlüssel darf nichts auslösen
    time.sleep(4)
    assert find(T("Alle Funktionen sind für alle frei."), nodes()) and not find(T("Einverstanden"), nodes()), "Reinigung von außen auslösbar"
    knopf = auf_startbildschirm(T("Jetzt reinigen"))
    shot("42-startbildschirm")
    touch(knopf)
    wait(T("Reinigen mit einem Tipp"))
    shot("43-erstes-mal")
    assert exists(f"{S}/Download/widget1 (1).pdf"), "vor der Zustimmung gelöscht"
    tap(T("Einverstanden"))
    wait("OK", 60, exact=True)
    shot("43b-gereinigt")
    tap("OK", exact=True)
    assert exists(f"{S}/Download/widget1.pdf") and not exists(f"{S}/Download/widget1 (1).pdf"), "Reinigung aus dem Widget"
    muell(2)
    touch(auf_startbildschirm(T("Jetzt reinigen")))  # ab jetzt genügt ein einziger Tipp
    wait("OK", 60, exact=True)
    assert exists(f"{S}/Download/widget2.pdf") and not exists(f"{S}/Download/widget2 (1).pdf"), "zweite Reinigung"
    tap("OK", exact=True)
    hinzu(2)
    kalender = auf_startbildschirm(T("Kalender"))
    shot("44-schnellzugriff")
    touch(kalender)  # App läuft noch im Hintergrund und muss trotzdem zum Kalender wechseln
    wait(T("%1$s Termine geprüft. Zukünftige Termine bleiben erhalten.", "").strip(), 30)
    shot("45-kalender-aus-widget")
    back()
    wait(T("Alle Funktionen sind für alle frei."))


def t_update():
    """Die App findet eine neue Version, lädt sie, prüft sie und installiert sie."""
    data = open(V2, "rb").read()

    class H_(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            body = json.dumps({"tag_name": "v1.9.1", "assets": [{"name": "Blitzputz.apk", "browser_download_url": "http://10.0.2.2:8098/x.apk", "digest": "sha256:" + H_.sha}]}).encode() if self.path != "/x.apk" else data
            self.send_response(200)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *a):
            pass
    H_.sha = "0" * 64
    srv = http.server.ThreadingHTTPServer(("0.0.0.0", 8098), H_)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    version = lambda: re.search(r"versionName=(\S+)", sh(f"dumpsys package {PKG}")).group(1)
    sh(f"appops set {PKG} REQUEST_INSTALL_PACKAGES allow")
    assert version() == "1.9.0"
    start()
    wait(T("Update %1$s ist da", "1.9.1"))
    shot("14-update")
    tap(T("Update %1$s ist da", "1.9.1"))
    tap(T("Installieren"), exact=True)
    wait(T("Das Update konnte nicht geladen werden."), 40)  # falsche Prüfsumme muss abgelehnt werden
    tap("OK", exact=True)
    assert version() == "1.9.0"
    H_.sha = hashlib.sha256(data).hexdigest()
    start()
    tap(T("Update %1$s ist da", "1.9.1"))
    tap(T("Installieren"), exact=True)
    for _ in range(40):
        if version() == "1.9.1":
            break
        n = next((x for x in nodes() if x["package"] != PKG and x["text"].lower() in ("update", "install")), None)
        if n:
            shot("15-android-installiert")
            touch(n)
        time.sleep(1)
    assert version() == "1.9.1", version()
    time.sleep(6)  # Android beendet die alte App erst kurz nach der Installation
    start()
    wait(T("Alle Funktionen sind für alle frei."))
    assert not find(T("Update %1$s ist da", "1.9.1"), nodes()), "Update wird nach der Installation weiter angeboten"
    srv.shutdown()


def t_sprache_dunkel():
    sh("cmd uimode night yes")
    start()
    tap(T("Einstellungen"), exact=True)
    wait("Sprache / Language")
    shot("15b-einstellungen")
    tap("Sprache / Language")
    tap("Deutsch", exact=True)
    time.sleep(2)
    wait("Alle Funktionen sind für alle frei.")
    shot("16-dunkel")
    sh("cmd uimode night no")
    start()
    wait("Alle Funktionen sind für alle frei.")
    shot("17-deutsch")
    scroll_tap("Dateien", exact=True)
    tap("Downloads aufräumen")
    wait("Zurück", 40)
    shot("18-downloads-deutsch")


def t_kein_absturz():
    log = adb("logcat", "-d", "-b", "crash")
    assert PKG not in log, log[-1500:]


adb("root")
time.sleep(3)
adb("wait-for-device")
# Der Emulator meldet sich oft als gestartet, bevor Installationen und Speicher bereit sind
for _ in range(90):
    if sh("getprop sys.boot_completed") == "1" and "package:" in sh("pm path android") and sh("touch /sdcard/bereit && rm /sdcard/bereit && echo ja") == "ja" and "mCurrentFocus=Window" in sh("dumpsys window | grep mCurrentFocus"):
        break
    time.sleep(1)
else:
    print("::warning::Emulator ist nach 90 Abfragen nicht bereit", flush=True)
time.sleep(10)
sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0")
sh("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
bad = 0
for f in (t_umstieg, t_schnellpruefung, t_einzelauswahl, t_nur_fotos, t_kalender, t_anrufe, t_sms, t_gesperrt, t_apps_und_cache, t_widgets, t_update, t_sprache_dunkel, t_kein_absturz):
    t0 = time.time()
    try:
        f()
        line = f"OK      {f.__name__[2:]} ({time.time() - t0:.0f} s)"
    except Exception as e:
        bad += 1
        shot("fehler-" + f.__name__[2:])
        line = f"FEHLER  {f.__name__[2:]}: {e}"
        if not isinstance(e, AssertionError):
            line += "\n" + traceback.format_exc()
        print("::error::" + line.replace("\n", "%0A")[:3000])
    print(line, flush=True)
    results.append(line)
open(f"{OUT}/{SDK}-ergebnis.txt", "w").write("\n".join(results) + "\n" + ("" if not bad else adb("logcat", "-d", "-t", "400", "*:W")))
for p in os.listdir(OUT):
    if not p.startswith(str(SDK)):
        os.remove(f"{OUT}/{p}")
sys.exit(1 if bad else 0)
