"""Score Vosk vs whisper.cpp on the V1-V8 scripted calls captured over USB (REF1 PCM 8 kHz)."""
import json, re, sys, time
from pathlib import Path

import numpy as np
import jiwer

from eval import norm, Vosk, Whisper

HERE = Path(__file__).resolve().parent
CALLS = HERE / "calls-final"
OUT = HERE / "results-calls"
OUT.mkdir(exist_ok=True)


def scripts():
    text = (HERE / "guiones.md").read_text(encoding="utf-8")
    refs = {}
    for block in re.split(r"^## ", text, flags=re.M)[1:]:
        title, _, body = block.partition("\n")
        body = "\n".join(l for l in body.splitlines() if l.strip() and not l.startswith("[") and not l.startswith("---"))
        refs[title.split(" ")[0]] = body.strip()
    return refs


def calls():
    out = {}
    for pcm in sorted(CALLS.glob("*-segment*.pcm")):
        session = pcm.name.rsplit("-segment", 1)[0]
        out.setdefault(session, []).append(np.fromfile(pcm, dtype="<i2"))
    return {k: np.concatenate(v) for k, v in out.items() if sum(map(len, v)) >= 20 * 8000}


def main():
    refs, audio = scripts(), calls()
    engines = {
        "vosk_small_8k": lambda: Vosk(HERE / "models/vosk-model-small-es-0.42", 8000),
        "vosk_small_16k": lambda: Vosk(HERE / "models/vosk-model-small-es-0.42", 16000),
        "whisper_base_beam5": lambda: Whisper("ggml-base.bin", beam=True),
        "whisper_large_v3_turbo": lambda: Whisper("ggml-large-v3-turbo.bin", beam=True),
    }
    cache = OUT / "hypotheses.json"
    hyp = json.loads(cache.read_text(encoding="utf-8")) if cache.exists() else {}
    for name, make in engines.items():
        if all(f"{name}|{s}" in hyp for s in audio):
            continue
        engine = make()
        for session, pcm in audio.items():
            key = f"{name}|{session}"
            if key in hyp:
                continue
            t0 = time.perf_counter()
            hyp[key] = dict(text=engine(pcm), seconds=time.perf_counter() - t0, audio_seconds=len(pcm) / 8000)
            print(name, session, f"{hyp[key]['seconds']:.1f}s", hyp[key]["text"][:80], flush=True)
            cache.write_text(json.dumps(hyp, ensure_ascii=False, indent=1), encoding="utf-8")
        del engine

    # Assign each call to its script using the strongest model.
    assign = {}
    for session in audio:
        t = norm(hyp[f"whisper_large_v3_turbo|{session}"]["text"])
        assign[session] = min(refs, key=lambda r: jiwer.wer(norm(refs[r]), t))
    report = {"assignment": assign, "per_call": {}, "overall": {}}
    for name in engines:
        R = [norm(refs[assign[s]]) for s in audio]
        H = [norm(hyp[f"{name}|{s}"]["text"]) for s in audio]
        report["overall"][name] = round(jiwer.wer(R, H), 4)
        for s, r, h in zip(audio, R, H):
            report["per_call"].setdefault(assign[s], {})[name] = round(jiwer.wer(r, h), 3)
    (OUT / "report.json").write_text(json.dumps(report, indent=1, ensure_ascii=False), encoding="utf-8")
    print(json.dumps(report, indent=1, ensure_ascii=False))


if __name__ == "__main__":
    sys.exit(main())
