"""Build-time only. Use the same offline voices and mastering as render_prompts.py."""
import argparse
from pathlib import Path
import runpy
import struct

prompts = runpy.run_path(str(Path(__file__).with_name('render_prompts.py')))


def number(n, en):
    if en:
        small = 'zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen'.split()
        tens = 'zero ten twenty thirty forty fifty sixty seventy eighty ninety'.split()
        if n == 100:
            return 'one hundred'
        if n < 20:
            return small[n]
        return tens[n//10] + (' ' + small[n%10] if n%10 else '')
    digits = '零一二三四五六七八九'
    if n == 100:
        return '一百'
    if n < 10:
        return digits[n]
    return (digits[n//10] if n >= 20 else '') + '十' + (digits[n%10] if n%10 else '')


def lines(en):
    for n in range(101):
        value = number(n, en)
        yield f'b{n}', f'Battery level is {value} percent.' if en else f'剩余电量百分之{value}。'
    for h in range(12 if en else 24):
        yield f'h{h}', 'It is ' + number(h or 12, True) if en else '现在是' + ('两' if h == 2 else number(h, False)) + '点'
    if en:
        for m in range(60):
            for suffix in ('am', 'pm'):
                minute = '' if not m else ('oh ' if m < 10 else '') + number(m, True) + ' '
                yield f'm{m}{suffix}', minute + ' '.join(suffix) + '.'
    else:
        for m in range(60):
            yield f'm{m}', ('零' if m < 10 else '') + number(m, False) + '分。' if m else '整。'


def build(dest):
    dest.mkdir(parents=True, exist_ok=False)
    for lang, rate, speed in [('zh',16000,.87),('en',22050,.93)]:
        tts = prompts['engine'](lang)
        for key, text in lines(lang == 'en'):
            samples = prompts['master'](prompts['render'](tts,text,speed,rate))
            if not rate * .1 < len(samples) < rate * 10:
                raise ValueError((key,text))
            # Fade only the outer 4 ms to suppress clicks at time boundaries.
            ramp = rate // 250
            for i in range(ramp):
                for j in (i,-i-1):
                    samples[j] = round(samples[j]*i/ramp)
            (dest / f'{lang}_{key}.pcm').write_bytes(struct.pack(f'>II{len(samples)}h',rate,len(samples),*samples))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('destination',type=Path)
    build(parser.parse_args().destination)
