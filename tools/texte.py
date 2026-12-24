#!/usr/bin/env python3
"""Prüft die Übersetzungen: Jeder Text im Code muss in jeder Sprache vorhanden sein, mit denselben Platzhaltern."""
import glob, json, re, sys

keys = {}
for f in glob.glob("app/src/*/java/**/*.kt", recursive=True):
    for m in re.finditer(r'\btr\("((?:[^"\\]|\\.)*)"', open(f, encoding="utf-8").read()):
        keys[m.group(1).replace("\\$", "$").replace("\\n", "\n").replace('\\"', '"')] = f
bad = 0
holders = lambda s: sorted(re.findall(r"%\d\$s|%%", s))
for f in sorted(glob.glob("app/src/main/assets/i18n/*.json")):
    d = json.load(open(f, encoding="utf-8"))
    missing = [k for k in keys if k not in d]
    unused = [k for k in d if k not in keys]
    wrong = [k for k in keys if k in d and holders(k) != holders(d[k])]
    if missing or unused or wrong:
        bad += 1
        print(f, "fehlt:", len(missing), "unbenutzt:", len(unused), "Platzhalter falsch:", wrong)
        if "-v" in sys.argv:
            print("\n".join(missing)); sys.argv.remove("-v")
print(len(keys), "Texte geprüft")
sys.exit(1 if bad else 0)
