#!/usr/bin/env python3
"""Prepare streaming assets alongside tools/voice.py; --verify is strictly offline."""
import argparse
import hashlib
import io
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.request import build_opener
from zipfile import ZipFile

from prepare_jni import NoRedirect
from voice import ROOT, prepare, valid

LOCK = Path(__file__).with_suffix('.lock')
WHEEL = ('https://pypi.tuna.tsinghua.edu.cn/packages/98/f7/'
         '5ae11d13fbb733cd3bfd7ff1c3a3902e6f55437df4b72307c1f168146268/'
         'silero_vad-5.1.2-py3-none-any.whl')
SHA = '93b41953d7774b165407fda6b533c119c5803864e367d5034dc626c82cfdf661'


def silero(line, verify):
    digest, size, group, _, version, name = line.split()
    path = ROOT / group / name
    if not valid(path, int(size), digest):
        if verify or f'-{version}-' not in WHEEL:
            raise ValueError(f'Missing or corrupt: {path}')
        with build_opener(NoRedirect()).open(WHEEL, timeout=120) as response:
            data = response.read(5026737 + 1)
        if hashlib.sha256(data).hexdigest() != SHA:
            raise ValueError('Silero wheel digest mismatch')
        path.parent.mkdir(parents=True, exist_ok=True)
        with ZipFile(io.BytesIO(data)) as wheel, TemporaryDirectory(dir=ROOT.parents[1]) as tmp:
            part = Path(tmp) / name
            part.write_bytes(wheel.read('silero_vad/data/' + name))
            if not valid(part, int(size), digest):
                raise ValueError('Silero model digest mismatch')
            part.replace(path)
    print('SHA-256 OK:', path.relative_to(ROOT))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify', action='store_true')
    args = parser.parse_args()
    models = LOCK.read_text().splitlines()
    if len(models) != 5:
        raise ValueError('Incomplete stream.lock')
    for row in models:
        (silero if row.split()[3] == 'silero-vad' else prepare)(row, args.verify)
