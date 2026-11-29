#!/usr/bin/env python3
"""Vygeneruje app/src/main/assets/oui.csv z kompletného zoznamu IEEE.

Použitie:
  1. Stiahni https://standards-oui.ieee.org/oui/oui.csv (súbor oui.csv)
  2. python3 tools/update_oui.py oui.csv
Súbor bude väčší (~3 MB), ale rozpozná prakticky všetkých výrobcov.
"""
import csv, sys

src = sys.argv[1] if len(sys.argv) > 1 else "oui.csv"
out = "app/src/main/assets/oui.csv"
n = 0
with open(src, newline="", encoding="utf-8") as f, open(out, "w", encoding="utf-8") as o:
    for row in csv.DictReader(f):
        oui = row["Assignment"].strip().upper()
        org = row["Organization Name"].replace(",", " ").strip()
        if len(oui) == 6 and org:
            o.write(f"{oui},{org}\n"); n += 1
print(f"Zapísaných {n} výrobcov do {out}")
