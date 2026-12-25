#!/usr/bin/env python3
"""Bedient die App auf einem Emulator und prüft am Dateisystem, was gelöscht wurde und was erhalten blieb.

Aufruf: android.py <OneClean-1.4.0.apk> <echte APK> <Test-APK 1.9.0> <Test-APK 1.9.1>
"""
import hashlib, http.server, json, os, random, re, struct, subprocess, sys, threading, time, traceback, zlib
import xml.etree.ElementTree as ET

OLD = "play.apk"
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
    s = key
    for i, a in enumerate(args, 1):
        s = s.replace(f"%{i}$s", str(a))
    return s.replace("%%", "%")


def nodes():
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


APP = sys.argv[1]
def schritt(f):
    try: f(); print("ok", f.__name__, flush=True)
    except Exception as e: print("FEHLER", f.__name__, repr(e)[:600], flush=True); shot("x-" + f.__name__)
def texte(): return [n["text"] or n["content-desc"] for n in nodes() if n["text"] or n["content-desc"]]
class Film:
    def __init__(s, name): s.name = name
    def __enter__(s):
        s.p = subprocess.Popen(["adb", "shell", "screenrecord --time-limit 170 --bit-rate 2500000 --size 540x1170 /sdcard/film.mp4"]); time.sleep(2)
    def __exit__(s, *a):
        time.sleep(2); sh("pkill -2 screenrecord"); s.p.wait(20); time.sleep(2); adb("pull", "/sdcard/film.mp4", f"{OUT}/{s.name}.mp4"); sh("rm /sdcard/film.mp4")

adb("root"); time.sleep(3); adb("wait-for-device")
for _ in range(60):
    if sh("getprop sys.boot_completed") == "1": break
    time.sleep(2)
if APP == "blitzputz":
    seed(); now = int(time.time() * 1000)
    adb("install", "-r", "play.apk", check=True)
    for nr, typ, tage in (("030 1234567", 3, 1), ("030 7654321", 3, 4), ("0800 1112223", 5, 12), ("030 1112233", 1, 120)):
        sh(f"content insert --uri content://call_log/calls --bind number:s:'{nr}' --bind type:i:{typ} --bind date:l:{now - tage * 86400000} --bind duration:l:0 --bind new:i:0")
    sh("cmd appops set com.android.shell WRITE_SMS allow")
    for wer, text, tage in (("Paketdienst", "Dein Paket ist da.", 60), ("MeineBank", "Ihr Code lautet 482913", 40), ("4915112345", "Dein Bestaetigungscode ist 7391", 3), ("Strom-Info", "Ihre Rechnung ist online.", 90), ("0170 0000003", "Bis morgen!", 500)):
        sh(f"su 2000 content insert --uri content://sms/inbox --bind address:s:'{wer}' --bind body:s:'{text}' --bind date:l:{now - tage * 86400000} --bind read:i:1 --bind type:i:1")
    sh("settings put system show_touches 1")
    def sprache():
        start(); time.sleep(3); shot("roh")
        ns = nodes(); n = find("Einstellungen", ns, True) or find("Settings", ns, True); touch(n)
        tap("Sprache / Language"); tap("Deutsch", exact=True); time.sleep(2)

    def dateien():
        sh(f"am force-stop {PKG}"); start(); time.sleep(2)
        with Film("video-dateizugriff"):
            tap("Jetzt prüfen", exact=True); wait("Zugriff auf den Speicher"); time.sleep(3); tap("Erlauben", exact=True); time.sleep(3)
            tap("Allow access to manage all files"); time.sleep(2); back(); time.sleep(2)
            if not find("Ergebnis", nodes(), True): back() if PKG not in sh("dumpsys activity activities | grep -m1 ResumedActivity") else tap("Jetzt prüfen", 10, True)
            wait("Jetzt bereinigen", 60); time.sleep(3); tap("Jetzt bereinigen"); time.sleep(2); tap("Ja, löschen"); time.sleep(5)
        print(texte())
    def anrufe():
        start(); time.sleep(1)
        with Film("video-anrufliste"):
            scroll_tap("Anrufe", True); time.sleep(3); tap("Allow", exact=True); wait("Verpasste Anrufe", 40); time.sleep(3)
            tap("Verpasste Anrufe"); time.sleep(2); tap("Alle auswählen"); time.sleep(2); tap("2 löschen", exact=True); time.sleep(2); tap("Ja, löschen"); time.sleep(4)
        print(texte())
    def sms():
        start(); time.sleep(1)
        with Film("video-sms"):
            scroll_tap("SMS", True); time.sleep(3); tap("Allow", exact=True); wait("Alte Bestätigungscodes", 40); time.sleep(3); tap("Alte Bestätigungscodes"); time.sleep(3)
            tap("Alle auswählen"); time.sleep(2); tap("2 löschen", exact=True); time.sleep(2); tap("Ja, löschen"); wait("Blitzputz kurz als SMS-App"); time.sleep(4); tap("Weiter", exact=True)
            time.sleep(3); tap("Blitzputz", exact=True); time.sleep(1); tap("Set as default", exact=True); wait("OK", 40, True); time.sleep(2); tap("OK", exact=True)
            wait("SMS-App zurückstellen"); time.sleep(4); tap("Weiter", exact=True); time.sleep(3)
        print(texte())
    fs = (sprache, dateien, anrufe, sms)
else:
    PKG = {"klangblick": "de.onemultimedia.onestream", "schuldenblick": "de.onemultimedia.schulden", "zaehlerheld": "de.onemultimedia.oneenergie"}[APP]
    adb("install", "-r", "-g", f"apk/{APP}.apk", check=True)
    def start():
        sh(f"am force-stop {PKG}"); print(sh(f"am start -W -n {PKG}/.MainActivity")[-200:]); time.sleep(5)
    def oeffnen(): start(); time.sleep(5); shot("start"); print(texte())
    def updates():
        if APP == "klangblick": tap("Konto", exact=True); time.sleep(1); shot("konto"); scroll_tap("Nach Updates suchen")
        elif APP == "schuldenblick": tap("Mehr", exact=True); time.sleep(1); scroll_tap("Jetzt nach Updates suchen")
        else: tap("Einstellungen", exact=True); time.sleep(1); scroll_tap("Nach Updates suchen")
        time.sleep(1.5); shot("suche-1"); time.sleep(4); shot("suche-2"); print(texte())
        assert sh(f"pidof {PKG}"), "App läuft nicht mehr"
    def musik():
        start(); time.sleep(4)
        with Film("video-hintergrund"):
            time.sleep(2); tap("Live hören"); time.sleep(8); sh("input keyevent KEYCODE_HOME"); time.sleep(4); sh("cmd statusbar expand-notifications"); time.sleep(6); shot("benachrichtigung"); sh("cmd statusbar collapse"); time.sleep(3)
            print("Dienst:", sh(f"dumpsys activity services {PKG} | grep -E 'isForeground|types'"))
        sh(f"am start -n {PKG}/.MainActivity")
    fs = (oeffnen, updates) + ((musik,) if APP == "klangblick" else ())
for f in fs: schritt(f)
print("ABSTURZ:", adb("logcat", "-d", "-b", "crash")[-2500:])
print("Rechte:", sh(f"dumpsys package {PKG} | grep -A25 'requested permissions' | grep -oE '[A-Z_]{{6,}}' | sort -u | tr '\\n' ' '"))
