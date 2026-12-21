"""Offline KWS regression: python3 tools/check_wake.py [path/to/assets/voice].

Fixtures: render_prompts.engine(lang), lowercase text from each filename,
speed .70 for 小蓝小蓝 and Hi Blue, .80 for 你好小蓝, .93 otherwise.
Floor sample index at 16 kHz, render_prompts.master, mono s16le.
Freeze the PCM because VITS synthesis can vary between runs.
"""
from pathlib import Path
import struct
import sys
import zipfile

import sherpa_onnx as so

TOOLS = Path(__file__).resolve().parent
ASSETS = TOOLS.parent / 'app/src/main/assets'
VOICE = Path(sys.argv[1]) if len(sys.argv) > 1 else ASSETS / 'voice'
SUFFIX = 'epoch-12-avg-2-chunk-16-left-64.int8.onnx'


def detect(kws, samples):
    stream = kws.create_stream()
    for start in range(0, len(samples) - 319, 320):
        stream.accept_waveform(16000, samples[start:start + 320])
        while kws.is_ready(stream):
            kws.decode_stream(stream)
            label = kws.get_result(stream)
            if label:
                return label
    return ''


def check(folder, phrase, key, clips, score, threshold):
    path = ASSETS / 'wake-presets' / (key + '.txt') if key else folder / 'keywords.txt'
    vocab = {line.split()[0] for line in (folder / 'tokens.txt').read_text().splitlines()}
    label = phrase.replace(' ', '')
    for line in path.read_text().splitlines():
        *tokens, tag = line.split()
        if tag != '@' + label or not tokens or set(tokens) - vocab:
            raise ValueError(f'{path}: {line}')
    kws = so.KeywordSpotter(
        tokens=str(folder / 'tokens.txt'), keywords_file=str(path),
        encoder=str(folder / f'encoder-{SUFFIX}'), decoder=str(folder / f'decoder-{SUFFIX}'),
        joiner=str(folder / f'joiner-{SUFFIX}'), num_threads=1, max_active_paths=4,
        num_trailing_blanks=2, keywords_score=score, keywords_threshold=threshold)
    hits = {name: hit for name, audio in clips.items() if (hit := detect(kws, audio))}
    print(phrase, hits)
    return hits == {phrase: label}


def main():
    clips = {'silence': [0.] * 32000}
    with zipfile.ZipFile(TOOLS / 'check_wake_samples.zip') as archive:
        for filename in archive.namelist():
            pcm = struct.iter_unpack('<h', archive.read(filename))
            clips[Path(filename).stem] = [0.] * 8000 + [v / 32768 for v, in pcm] + [0.] * 16000
    results = []
    for folder, score, threshold, options in [
        (VOICE / 'kws', 1.5, .25, {'小蓝小蓝': '', '你好小蓝': 'nihao', '蓝狐蓝狐': 'lanhu'}),
        (VOICE / 'en/kws', 2., .15, {'Hey Blue': '', 'Hi Blue': 'hi', 'Hello Blue': 'hello'}),
    ]:
        for phrase, key in options.items():
            results.append(check(folder, phrase, key, clips, score, threshold))
    return not all(results)


if __name__ == '__main__':
    sys.exit(main())
