"""Offline A/B: Vosk small-es vs whisper.cpp base on the same 8 kHz call audio.

Scored sets:
  human  - real call with a human reference transcript
  tts    - telephone-band TTS fixtures with known script text
Unscored set:
  real   - other real calls; compared against large-v3-turbo as a pseudo-reference
"""
import json, re, sys, time, unicodedata, wave
from pathlib import Path

import numpy as np
from scipy.signal import resample_poly
from num2words import num2words
import jiwer
from vosk import Model as VoskModel, KaldiRecognizer, SetLogLevel
from pywhispercpp.model import Model as WhisperModel

BUILD = Path(__file__).resolve().parent.parent
OUT = Path(__file__).resolve().parent / "results"
OUT.mkdir(exist_ok=True)
APP_MODELS = BUILD.parent.parent / "aplicativo/build/models"
SetLogLevel(-1)


def norm(text):
    text = text.lower()
    text = re.sub(r"\d+", lambda m: " " + num2words(int(m.group()), lang="es") + " ", text)
    text = unicodedata.normalize("NFD", text)
    text = "".join(c for c in text if unicodedata.category(c) != "Mn")
    text = re.sub(r"[^a-zñ ]+", " ", text)
    return re.sub(r"\s+", " ", text).strip()


def load_pcm8(path, max_samples=None):
    pcm = np.fromfile(path, dtype="<i2")
    return pcm[:max_samples] if max_samples else pcm


def to16k_float(pcm8):
    return resample_poly(pcm8.astype(np.float32) / 32768.0, 2, 1).astype(np.float32)


def corpus():
    items = []
    ref = json.loads((BUILD / "asr-benchmark-20261004/real-human-reference.json").read_text(encoding="utf-8"))
    items.append(dict(id="real_reference_call", set="human",
                      pcm=BUILD / ref["source_pcm_project_path"].removeprefix("firmware/build/"),
                      max=ref["source_span_samples_8khz"][1], ref=ref["reference_verbatim"]))
    recipes = json.loads((BUILD / "asr-benchmark-20261004/tts/recipes.json").read_text(encoding="utf-8"))
    for r in recipes:
        pcm = BUILD / "asr-benchmark-20261004/fixtures" / r["id"] / "source8.pcm"
        if pcm.exists():
            items.append(dict(id=r["id"], set="tts", pcm=pcm, max=None, ref=r["text"]))
    for pattern in ["audio-analysis/*.pcm", "dsp-*/*.pcm", "spp-*/*.pcm"]:
        for pcm in sorted(BUILD.glob(pattern)):
            if pcm.stat().st_size >= 100_000:
                items.append(dict(id=pcm.stem, set="real", pcm=pcm, max=None, ref=None))
    return items


class Vosk:
    def __init__(self, path, rate):
        self.model, self.rate = VoskModel(str(path)), rate

    def __call__(self, pcm8):
        if self.rate == 8000:
            data = pcm8.astype("<i2").tobytes()
        else:
            data = (np.clip(to16k_float(pcm8), -1, 1) * 32767).astype("<i2").tobytes()
        rec = KaldiRecognizer(self.model, self.rate)
        chunk = self.rate // 5 * 2
        for i in range(0, len(data), chunk):
            rec.AcceptWaveform(data[i:i + chunk])
        return json.loads(rec.FinalResult())["text"]


class Whisper:
    def __init__(self, name, beam):
        params = dict(language="es", n_threads=8, print_progress=False, print_realtime=False)
        if beam:
            self.model = WhisperModel(str(APP_MODELS / name), params_sampling_strategy=1,
                                      beam_search={"beam_size": 5, "patience": -1.0}, **params)
        else:
            self.model = WhisperModel(str(APP_MODELS / name), **params)

    def __call__(self, pcm8):
        return " ".join(s.text.strip() for s in self.model.transcribe(to16k_float(pcm8)))


def main():
    items = corpus()
    engines = {
        "vosk_small_8k": lambda: Vosk(Path(__file__).parent / "models/vosk-model-small-es-0.42", 8000),
        "vosk_small_16k": lambda: Vosk(Path(__file__).parent / "models/vosk-model-small-es-0.42", 16000),
        "whisper_base_beam5": lambda: Whisper("ggml-base.bin", beam=True),
        "whisper_large_v3_turbo": lambda: Whisper("ggml-large-v3-turbo.bin", beam=True),
    }
    results = {}
    cache = OUT / "hypotheses.json"
    if cache.exists():
        results = json.loads(cache.read_text(encoding="utf-8"))
    for name, make in engines.items():
        if all(f"{name}|{it['id']}" in results for it in items):
            continue
        engine = make()
        for it in items:
            key = f"{name}|{it['id']}"
            if key in results:
                continue
            pcm = load_pcm8(it["pcm"], it["max"])
            t0 = time.perf_counter()
            text = engine(pcm)
            results[key] = dict(text=text, seconds=time.perf_counter() - t0, audio_seconds=len(pcm) / 8000)
            print(f"{name:24s} {it['id'][:34]:34s} {results[key]['seconds']:6.1f}s  {text[:90]}", flush=True)
            cache.write_text(json.dumps(results, ensure_ascii=False, indent=1), encoding="utf-8")
        del engine

    report = {}
    for name in engines:
        for subset in ["human", "tts"]:
            scored = [it for it in items if it["set"] == subset]
            refs = [norm(it["ref"]) for it in scored]
            hyps = [norm(results[f"{name}|{it['id']}"]["text"]) for it in scored]
            report[f"{name}|{subset}"] = round(jiwer.wer(refs, hyps), 4)
        real = [it for it in items if it["set"] == "real"]
        pseudo = [norm(results[f"whisper_large_v3_turbo|{it['id']}"]["text"]) for it in real]
        hyps = [norm(results[f"{name}|{it['id']}"]["text"]) for it in real]
        keep = [(p, h) for p, h in zip(pseudo, hyps) if p]
        report[f"{name}|real_vs_turbo"] = round(jiwer.wer([p for p, _ in keep], [h for _, h in keep]), 4)
        rtf = [results[f"{name}|{it['id']}"]["seconds"] / max(results[f"{name}|{it['id']}"]["audio_seconds"], 0.1) for it in items]
        report[f"{name}|rtf_host"] = round(float(np.mean(rtf)), 3)
    (OUT / "report.json").write_text(json.dumps(report, indent=1), encoding="utf-8")
    print(json.dumps(report, indent=1))


if __name__ == "__main__":
    sys.exit(main())
