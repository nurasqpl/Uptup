#!/usr/bin/env python3
"""Give a downloaded disc image a plain name with the extension its contents need.

    python3 scripts/ci/normalize_image.py <downloaded file> <output folder> [file(1) text]

Google Drive display names can contain quotes or omit the real extension, while
scripts/port.sh and scripts/disc.py choose the reader by extension. The output
is a hard link (or a copy) named disc-image.<ext>, never a modification of the
image. Prints the resulting path. Exit 2 when the container is not recognized.
"""
import os
import pathlib
import shutil
import sys

SUFFIXES = {
    '.iso': 'iso',
    '.img': 'img',
    '.bin': 'bin',
    '.cue': 'cue',
    '.zip': 'zip',
    '.7z': '7z',
    '.chd': 'chd',
}


def extension(path, kind=''):
    """The extension for the image's real container, or '' when it is unknown."""
    kind = kind.lower()
    with open(path, 'rb') as f:
        head = f.read(32)
    size = os.path.getsize(path)
    # Check exact magic before file(1)'s text: a 7-Zip archive can be described
    # as containing a ZIP, and a plain data file can be named .zip.
    if head.startswith(b'7z\xbc\xaf\x27\x1c'):
        return '.7z'
    if head.startswith(b'MComprHD'):
        return '.chd'
    if head.startswith((b'PK\x03\x04', b'PK\x05\x06', b'PK\x07\x08')):
        return '.zip'
    if len(head) >= 12 and head[:12] == b'\x00' + b'\xff' * 10 + b'\x00' and size % 2352 == 0:
        return '.bin'
    if 'iso 9660' in kind:
        return '.iso'
    if '7-zip' in kind:
        return '.7z'
    if 'zip archive' in kind:
        return '.zip'
    suffix = pathlib.Path(path).suffix.lower()
    return suffix if suffix in SUFFIXES else ''


def main(argv):
    if len(argv) not in (3, 4):
        print(__doc__.strip(), file=sys.stderr)
        return 2
    source = os.path.abspath(argv[1])
    folder = os.path.abspath(argv[2])
    kind = argv[3] if len(argv) == 4 else ''
    if not os.path.isfile(source) or os.path.getsize(source) == 0:
        print('not a non-empty file: %s' % source, file=sys.stderr)
        return 2
    ext = extension(source, kind)
    if not ext:
        print('cannot recognize the disc image format of %s (%s)' % (source, kind or 'no file type'), file=sys.stderr)
        return 2
    os.makedirs(folder, exist_ok=True)
    target = os.path.join(folder, 'disc-image' + ext)
    if os.path.abspath(source) != target:
        # Keep the original next to it: a .cue refers to its .bin by name.
        if os.path.exists(target):
            os.remove(target)
        try:
            os.link(source, target)
        except OSError:
            shutil.copyfile(source, target)
    print(target)
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))