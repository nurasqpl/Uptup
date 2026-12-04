#!/usr/bin/env python3
# Takes SYSTEM.CNF and the BOOT2 file (SLUS_218.64 for Up) out of a PS2 disc image, for the emulator check
# (android/ci/emulator-check.sh). Usage: extract_boot.py <disc.iso> <out folder>. Needs pycdlib.
import os
import sys

import pycdlib

iso_path, out_dir = sys.argv[1], sys.argv[2]
os.makedirs(out_dir, exist_ok=True)
iso = pycdlib.PyCdlib()
iso.open(iso_path)
for name in ("SYSTEM.CNF", "SLUS_218.64"):
    target = os.path.join(out_dir, name)
    last = None
    for iso_name in (f"/{name};1", f"/{name}"):
        try:
            iso.get_file_from_iso(target, iso_path=iso_name)
            print(f"{name}: {os.path.getsize(target)} bytes")
            last = None
            break
        except Exception as error:  # the name with or without the ';1' version
            last = error
    if last is not None:
        raise SystemExit(f"{name} is not on the disc: {last}")
iso.close()
