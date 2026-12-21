"""Render bilingual fixed prompts offline to a new staging directory, never in-place."""
import argparse
import math
from pathlib import Path
import re
import struct
import wave
import xml.etree.ElementTree as ET

import sherpa_onnx as so

MAIN = Path(__file__).resolve().parents[1] / 'app/src/main'
ASSETS = MAIN / 'assets'
KEYS = 'ack unlock_first preview_line empty_audio missing_key request_timeout model_error'.split()


def engine(lang):
    zh = lang == 'zh'
    root = ASSETS / ('voice/tts' if zh else 'voice/en/tts')
    vits = so.OfflineTtsVitsModelConfig(
        model=str(root / ('model.onnx' if zh else 'en_US-amy-medium.onnx')),
        lexicon=str(root / 'lexicon.txt'), tokens=str(root / 'tokens.txt'))
    rules = ','.join(str(root / (name + '.fst')) for name in ('phone', 'date', 'number', 'new_heteronym')) if zh else ''
    return so.OfflineTts(so.OfflineTtsConfig(
        model=so.OfflineTtsModelConfig(vits=vits, num_threads=3), rule_fsts=rules))


def bounds(x):
    active = [i for i, value in enumerate(x) if abs(value) > .004]
    if not active:
        raise ValueError('Silent clause')
    return active[0], active[-1] + 1


def render(tts, text, speed, rate):
    text = text.replace("For other questions", "For anything else").replace("API", "A P I")
    output = []
    pause = 0
    for clause in re.split(r'(?<=[。！？.!?，,])\s*', text):
        if not clause:
            continue
        result = tts.generate(clause.replace('’', "'").lower(), speed=speed)
        if result.sample_rate != rate:
            raise ValueError('Unexpected sample rate')
        x = list(result.samples)
        left, right = bounds(x)
        x = x[max(0, left - rate * 22 // 1000):right + rate * 45 // 1000]
        if output:
            # Count quiet tails already present; don't stack pauses.
            gap = len(output) - bounds(output)[1] + bounds(x)[0]
            output.extend([0.] * max(0, pause - gap))
        output.extend(x)
        pause = int(rate * (.14 if clause.endswith(('，', ',')) else .25))
    return output


def master(x):
    # Same voiced RMS and soft knee as Speech.kt, applied once per complete prompt.
    power = [v*v for v in x if abs(v) > .003]
    gain = min(4., max(1., .19 / math.sqrt(sum(power)/len(power))))
    def scale(v):
        y = abs(v) * gain
        if y > .70:
            y = .70 + .27 * ((y-.70)/(.27+y-.70))
        return int(math.copysign(y * 32767, v))
    return [scale(v) for v in x]


def write_wav(path, rate, pcm):
    with wave.open(str(path), 'wb') as stream:
        stream.setparams((1, 2, rate, 0, 'NONE', 'not compressed'))
        stream.writeframes(struct.pack(f'<{len(pcm)}h', *pcm))


def main(dest):
    dest.mkdir(parents=True, exist_ok=False)
    for folder in ('old', 'new', 'compare'):
        (dest / folder).mkdir()
    for lang in ('zh', 'en'):
        folder = 'values-zh' if lang == 'zh' else 'values'
        strings = {e.get('name'): e.text for e in ET.parse(MAIN / 'res' / folder / 'strings.xml').getroot()}
        tts = engine(lang)
        for key in KEYS:
            name = f'{lang}_{key}.pcm'
            raw = (ASSETS / 'prompts' / name).read_bytes()
            (dest / 'old' / name).write_bytes(raw)
            rate, n = struct.unpack('>II', raw[:8])
            before = struct.unpack(f'>{n}h', raw[8:])
            if name == 'zh_ack.pcm':
                choices = [render(tts, strings[key], speed, rate) for speed in (.90, .83, .76, .70, .65)]
                x = min(choices, key=lambda clip: abs(len(clip)/rate - .60))
            else:
                speed = .87 if lang == "zh" else (.82 if key in ("ack", "unlock_first") else .93)
                x = render(tts, strings[key], speed, rate)
            left, right = bounds(x)
            pcm = master(x)
            if left > rate*.03 or len(pcm) >= rate*20 or max(map(abs, pcm)) >= 32767:
                raise ValueError(name)
            data = struct.pack(f'>II{len(pcm)}h', rate, len(pcm), *pcm)
            (dest / 'new' / name).write_bytes(data)
            write_wav(dest/'compare'/name.replace('.pcm','.wav'),rate, list(before)+[0]*rate+pcm)
            print(f'{name:24} {n/rate:.3f} -> {len(pcm)/rate:.3f}s  onset={left*1000/rate:.0f}ms span={(right-left)/rate:.3f}s')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('destination', type=Path)
    main(parser.parse_args().destination)
