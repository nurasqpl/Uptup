#!/usr/bin/env python3
# Takes SYSTEM.CNF and the BOOT2 file (SLUS_218.64 for Up) out of a PS2 disc image, for the emulator check
# (android/ci/emulator-check.sh). Usage: extract_boot.py <image> <out folder>. Needs pycdlib (and 7z for .7z).
# The image can be a plain ISO, or an archive holding one (.zip, .7z): the biggest .iso inside is taken, as
# scripts/disc.py does. When the image is not readable, the message says what the file starts with.
import os
import subprocess
import sys
import zipfile

import pycdlib

ISO_NAMES = ("SYSTEM.CNF", "SLUS_218.64")


def describe(path):
    with open(path, "rb") as f:
        head = f.read(16)
        f.seek(0x8000 + 1)
        pvd = f.read(5)
    return f"first bytes {head.hex(' ')}, sector 16 {'has' if pvd == b'CD001' else 'has no'} CD001"


def iso_from_archive(path, out_dir):
    with open(path, "rb") as f:
        magic = f.read(6)
    target = os.path.join(out_dir, "inner.iso")
    if magic[:4] == b"PK\x03\x04":
        archive = zipfile.ZipFile(path)
        isos = [i for i in archive.infolist() if i.filename.lower().endswith(".iso")]
        if not isos:
            raise SystemExit("the zip has no .iso inside: " + ", ".join(i.filename for i in archive.infolist()[:6]))
        biggest = max(isos, key=lambda i: i.file_size)
        print(f"zip: {biggest.filename} ({biggest.file_size} bytes)")
        with archive.open(biggest) as src, open(target, "wb") as dst:
            while chunk := src.read(1 << 20):
                dst.write(chunk)
        return target
    if magic[:6] == b"7z\xbc\xaf\x27\x1c":
        subprocess.run(["7z", "e", "-so", path, "*.iso"], stdout=open(target, "wb"), check=True)
        print(f"7z: {os.path.getsize(target)} bytes")
        return target
    return path


def main():
    image, out_dir = sys.argv[1], sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)
    iso_path = iso_from_archive(image, out_dir)
    iso = pycdlib.PyCdlib()
    try:
        iso.open(iso_path)
    except Exception as error:
        raise SystemExit(f"not an ISO9660 image ({error}); {describe(iso_path)}")
    for name in ISO_NAMES:
        target = os.path.join(out_dir, name)
        last = None
        for iso_name in (f"/{name};1", f"/{name}"):  # with and without the ';1' version
            try:
                iso.get_file_from_iso(target, iso_path=iso_name)
                print(f"{name}: {os.path.getsize(target)} bytes")
                last = None
                break
            except Exception as error:
                last = error
        if last is not None:
            raise SystemExit(f"{name} is not on the disc: {last}")
    iso.close()


if __name__ == "__main__":
    main()
