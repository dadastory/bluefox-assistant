"""Run with python3 -I -B bench_vits.py ASSETS [--deps DIR ...].

ASSETS is the Chinese voice/tts directory. Append each isolated dependency
location with a separate --deps. Outputs go to a new build/vits-* directory.
"""
import argparse
from collections import Counter
import json
from pathlib import Path
from statistics import median
import subprocess
import sys
import tempfile
from time import perf_counter
import wave

TEXT = '你好，我是小蓝。你可以问我，现在几点了？'


def listen(root, model, wav):
    import numpy as np
    import sherpa_onnx as so

    rules = ','.join(str(root / (r + '.fst')) for r in ('phone', 'date', 'number', 'new_heteronym'))
    vits = so.OfflineTtsVitsModelConfig(model=str(model), tokens=str(root/'tokens.txt'),
                                        lexicon=str(root/'lexicon.txt'))
    config = so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(vits=vits, num_threads=3),
                                 rule_fsts=rules)
    start = perf_counter()
    tts = so.OfflineTts(config)
    load = perf_counter() - start
    runs = []
    for i in range(6):
        start = perf_counter()
        audio = tts.generate(TEXT, sid=0, speed=.87)
        elapsed = perf_counter() - start
        x = np.asarray(audio.samples, dtype=np.float64)
        duration = x.size / audio.sample_rate
        rms = float(np.sqrt(np.mean(x*x)))
        peak = float(np.max(np.abs(x)))
        if not (audio.sample_rate == 16000 and 2 < duration < 12 and np.isfinite(x).all()
                and .003 < rms < .5 and peak <= 1.001):
            raise ValueError((audio.sample_rate, duration, rms, peak))
        runs.append(dict(ms=elapsed*1000, seconds=duration, rms=rms, peak=peak, rtf=elapsed/duration))
        if i == 1:
            with wave.open(str(wav), 'wb') as f:
                f.setparams((1, 2, audio.sample_rate, 0, 'NONE', 'not compressed'))
                f.writeframes((x*32767).astype('<i2').tobytes())
    print(json.dumps(dict(sherpa=so.__version__, load_ms=load*1000, first_ms=runs[0]['ms'],
                          warm_ms=median(r['ms'] for r in runs[1:]),
                          rtf=median(r['rtf'] for r in runs[1:]), runs=runs)))


def calibration(root):
    # Approximate the frontend for calibration only; benchmarks use real sherpa.
    import numpy as np
    from onnxruntime.quantization import CalibrationDataReader
    ids = {k: int(v) for k, v in (s.rsplit(' ', 1) for s in (root/'tokens.txt').read_text().splitlines())}
    lex = {k: v for k, *v in (s.split() for s in (root/'lexicon.txt').read_text().splitlines() if s.strip())}

    def feeds():
        for text in ('好的。', '今天的天气怎么样？', '请先解锁手机。', '我正在为你查询附近的餐厅。',
                     '现在是上午十点半。', '欢迎回来，请问有什么需要帮助的？'):
            x = [0]
            for char in text:
                for phone in ([char] if char in ids else lex[char]):
                    x.extend([ids[phone], 0])
            yield dict(x=np.array([x], np.int64), x_length=np.array([len(x)], np.int64),
                       sid=np.array([0], np.int64), length_scale=np.array([1/.87], np.float32),
                       noise_scale=np.array([.667], np.float32), noise_scale_w=np.array([.8], np.float32))

    class Reader(CalibrationDataReader):
        def get_next(self):
            return next(iterator, None)
    iterator = feeds()
    return Reader()


def build(kind, root, src, dest):
    import onnx
    import onnxruntime as ort
    from onnxruntime.quantization import quantize_dynamic, quantize_static, QuantType, QuantFormat
    if kind == 'basic':
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = 3
        opts.optimized_model_filepath = str(dest)
        opts.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
        ort.InferenceSession(str(src), opts, providers=['CPUExecutionProvider'])
    elif kind == 'qdq':
        quantize_static(src, dest, calibration(root), quant_format=QuantFormat.QDQ,
                        activation_type=QuantType.QInt8, weight_type=QuantType.QInt8,
                        per_channel=True, op_types_to_quantize=['Conv'])
    else:
        excluded = []
        if kind == 'mixed':
            excluded = [n.name for n in onnx.load(src).graph.node if n.name.startswith('/dec/')]
        quantize_dynamic(src, dest, op_types_to_quantize=['Conv'], nodes_to_exclude=excluded,
                         weight_type=QuantType.QUInt8)


def main(args):
    import onnx
    import onnxruntime as ort
    root = args.assets.resolve()
    src = root/'model.onnx'
    base = Path(__file__).resolve().parents[1]/'build'
    base.mkdir(exist_ok=True)
    out = Path(tempfile.mkdtemp(prefix='vits-', dir=base))
    print(out, flush=True)
    metadata = {p.key: p.value for p in onnx.load(src).metadata_props}
    report = dict(onnx=onnx.__version__, ort=ort.__version__, text=TEXT, metadata=metadata, trials={})
    failed = False
    for kind in ('original', 'basic', 'dynamic', 'mixed', 'qdq'):
        model = src if kind == 'original' else out/(kind+'.onnx')
        row = report['trials'][kind] = {}
        try:
            if model != src:
                build(kind, root, src, model)
            graph = onnx.load(model)
            # ORT adds onnx.infer; every original key/value must survive.
            if not metadata.items() <= {p.key: p.value for p in graph.metadata_props}.items():
                raise ValueError('Voice metadata mismatch')
            counts = Counter(n.op_type for n in graph.graph.node)
            row.update(bytes=model.stat().st_size, nodes=len(graph.graph.node), conv=counts['Conv'],
                       integer=counts['ConvInteger'], dq=counts['DequantizeLinear'])
            del graph
            cmd = [sys.executable, '-I', '-B', __file__, *sys.argv[1:], '--listen', str(model), str(out/(kind+'.wav'))]
            result = subprocess.check_output(cmd, text=True, timeout=120)
            row.update(json.loads(result.splitlines()[-1]))
        except Exception as exc:
            failed = True
            row['error'] = str(exc)
        print(kind, {k:v for k,v in row.items() if k != 'runs'}, flush=True)
        (out/'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2))
    return int(failed)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('assets', type=Path)
    parser.add_argument('--deps', action='append', default=[])
    parser.add_argument('--listen', nargs=2, type=Path, help=argparse.SUPPRESS)
    args = parser.parse_args()
    sys.path.extend(args.deps)
    if args.listen:
        listen(args.assets.resolve(), *args.listen)
    else:
        sys.exit(main(args))
