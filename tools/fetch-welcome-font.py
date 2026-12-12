#!/usr/bin/env python3
"""Fetch the pinned official OFL Nunito variable font for the welcome screen.
Run before a local Android build; CI invokes it automatically. No runtime fetch.
"""
from pathlib import Path
import struct
import urllib.request

ROOT = Path(__file__).resolve().parent.parent
DEST = ROOT / 'app/src/main/assets/home/fonts/welcome-nunito.ttf'
REV = '8c6a9bb9732545b9ed53f29ec5e1ab0ff53c4e6f'
URL = f'https://raw.githubusercontent.com/googlefonts/nunito/{REV}/fonts/variable/Nunito%5Bwght%5D.ttf'


def is_variable_ttf(data: bytes) -> bool:
    if len(data) < 12 or data[:4] != b'\x00\x01\x00\x00':
        return False
    n = struct.unpack_from('>H', data, 4)[0]
    if len(data) < 12 + n * 16:
        return False
    tables = {}
    for i in range(n):
        tag, _, off, size = struct.unpack_from('>4sIII', data, 12 + i * 16)
        if off + size > len(data):
            return False
        tables[tag] = (off, size)
    if not {b'cmap', b'glyf', b'name', b'fvar'} <= tables.keys():
        return False
    off, size = tables[b'fvar']
    if size < 16:
        return False
    _, _, axis_off, _, axis_count, axis_size, _, _ = struct.unpack_from('>8H', data, off)
    if axis_size < 20 or axis_off + axis_count * axis_size > size:
        return False
    for i in range(axis_count):
        tag, minimum, _, maximum = struct.unpack_from('>4siii', data, off + axis_off + i * axis_size)
        if tag == b'wght' and minimum <= 400 * 65536 and maximum >= 1000 * 65536:
            return True
    return False


def main():
    if DEST.exists() and is_variable_ttf(DEST.read_bytes()):
        print(f'Welcome Nunito already available: {DEST.name}')
        return
    with urllib.request.urlopen(URL, timeout=60) as response:
        data = response.read(2_000_001)
    if len(data) > 2_000_000 or not is_variable_ttf(data):
        raise SystemExit('Official Nunito download was not a supported variable TrueType font')
    DEST.parent.mkdir(parents=True, exist_ok=True)
    temp = DEST.with_suffix('.tmp')
    temp.write_bytes(data)
    temp.replace(DEST)
    print(f'Prepared Welcome Nunito ({len(data)} bytes)')


if __name__ == '__main__':
    main()
