"""Prepare only the arm64 sherpa JNI bridge, never execute npm lifecycle scripts."""
import hashlib
import io
import sys
import tarfile
import tempfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / 'app/src/main'
URL = 'https://cdn.npmmirror.com/packages/%40siteed/sherpa-onnx.rn/2.0.2/sherpa-onnx.rn-2.0.2.tgz'
SHA = '6975e2380396a41542133b9915edd209b0d06cd9e6888cb6af5f3fe41978fcef'

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        raise ValueError('Unexpected mirror redirect')


def prepare(archive):
    if hashlib.sha256(archive).hexdigest() != SHA:
        raise ValueError('Incorrect native package digest')
    with tarfile.open(fileobj=io.BytesIO(archive), mode='r:gz') as tar:
        files = ['jniLibs/arm64-v8a/lib' + lib + '.so' for lib in ('onnxruntime', 'sherpa-onnx-jni')]
        files += ['kotlin/com/k2fsa/sherpa/onnx/' + name + '.kt' for name in (
            'FeatureConfig', 'HomophoneReplacerConfig', 'KeywordSpotter', 'OfflineRecognizer',
            'OfflineStream', 'OnlineRecognizer', 'OnlineStream', 'QnnConfig', 'Speaker',
            'SpeakerEmbeddingExtractorConfig', 'Tts', 'Vad')]
        for relative in files:
            member = tar.getmember('package/android/src/main/' + relative)
            if not member.isfile():
                raise ValueError(relative)
            dest = ROOT / relative
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(tar.extractfile(member).read())


if __name__ == '__main__':
    if len(sys.argv) == 2:
        prepare(Path(sys.argv[1]).read_bytes())
    else:
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'jni.tgz'
            with urllib.request.build_opener(NoRedirect).open(URL, timeout=90) as stream:
                path.write_bytes(stream.read(120_000_000))
            prepare(path.read_bytes())
