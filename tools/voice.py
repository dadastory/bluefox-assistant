#!/usr/bin/env python3
"""Prepare pinned Android voice assets, or verify them without network access."""
import argparse
import hashlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, build_opener

LOCK = Path(__file__).resolve().with_suffix('.lock')
ROOT = LOCK.parents[1] / 'app/src/main/assets/voice'
KEYWORD = 'x iǎo l án x iǎo l án @小蓝小蓝\n'


class DomesticOnly(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        target = urlsplit(newurl)
        if target.scheme != 'https' or target.netloc not in {
            'www.modelscope.cn', 'cdn-lfs-cn-1.modelscope.cn', 'cdn-lfs-cn-2.modelscope.cn',
        }:
            raise ValueError(f'Refusing redirect to {target.hostname}')
        print('Redirect:', target.netloc, flush=True)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def valid(path, size, expected):
    if not path.is_file() or path.stat().st_size != size:
        return False
    sha = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b''):
            sha.update(chunk)
    return sha.hexdigest() == expected


def prepare(line, verify):
    expected, length, group, repo, revision, name = line.split()
    size = int(length)
    path = ROOT / group / name
    if not valid(path, size, expected):
        if verify:
            raise ValueError(f'Missing or corrupt: {path}')
        path.parent.mkdir(parents=True, exist_ok=True)
        query = urlencode({'Revision': revision, 'FilePath': name})
        url = f'https://www.modelscope.cn/api/v1/models/{repo}/repo?{query}'
        with TemporaryDirectory(dir=ROOT.parents[1]) as tmp:
            part = Path(tmp) / 'download'
            with build_opener(DomesticOnly()).open(url, timeout=120) as response, part.open('wb') as f:
                while chunk := response.read(1024 * 1024):
                    if f.tell() + len(chunk) > size:
                        raise ValueError(f'Oversized: {name}')
                    f.write(chunk)
            if not valid(part, size, expected):
                raise ValueError(f'SHA-256 or size mismatch: {name}')
            part.replace(path)
    print('SHA-256 OK:', path.relative_to(ROOT), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify', action='store_true', help='offline check only')
    args = parser.parse_args()
    with ThreadPoolExecutor(4) as pool:
        list(pool.map(lambda line: prepare(line, args.verify), LOCK.read_text().splitlines()))
    # Expand the compact Kokoro English diphthongs/affricates into Piper IPA tokens.
    ipa = str.maketrans({'A': 'e ɪ', 'I': 'a ɪ', 'O': 'o ʊ', 'W': 'a ʊ', 'Y': 'ɔ ɪ',
                         'ʧ': 't ʃ', 'ʤ': 'd ʒ', 'ᵊ': 'ə'})
    source = ROOT / 'en/tts/lexicon-us-en.txt'
    rows = []
    for line in source.read_text(encoding='utf-8').splitlines():
        word, phones = line.split(maxsplit=1)
        # Piper expects a blank between adjacent phonemes, including word spaces.
        tokens = ' _ '.join(phones.translate(ipa).split())
        rows.append(f'{word} _ {tokens} _\n')
    for name, data in {
        'kws/keywords.txt': KEYWORD,
        'en/kws/keywords.txt': '▁HE Y ▁B LU E @HeyBlue\n',
        'en/tts/lexicon.txt': ''.join(rows),
    }.items():
        path = ROOT / name
        if args.verify:
            if path.read_bytes() != data.encode():
                raise ValueError(f'Incorrect generated asset: {name}')
        else:
            path.write_bytes(data.encode())


if __name__ == '__main__':
    main()
