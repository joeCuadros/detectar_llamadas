#!/usr/bin/env python3
"""Prepare local resampler/quantization control matrices; NOT a live DSP profile.

No inference/downloads/devices. Preserve whole-call STFT context before trim.
Whisper uses pinned Slaney128/FFT400/hop160; Canary is independently KNF128.
"""
import argparse
import hashlib
import json
from pathlib import Path

import numpy as np
import torch
from scipy.signal import resample_poly

import compare_call_capture as capture
from asr_canary_probe import reference_audio


def sha(data):
    return hashlib.sha256(data).hexdigest()


def logs(audio, mel, frame_count):
    a = torch.cat((torch.from_numpy(np.asarray(audio, np.float32)), torch.zeros(400)))
    ft = torch.stft(a, 400, 160, window=torch.hann_window(400), return_complex=True)
    energy = torch.from_numpy(mel) @ (ft[..., :frame_count].abs() ** 2)
    return torch.clamp(energy, min=1e-10).log10().numpy().T


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pcm", type=Path, required=True)
    parser.add_argument("--filters", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--existing", type=Path, required=True)
    args = parser.parse_args()
    torch.set_num_threads(1)
    pcm = np.fromfile(args.pcm, dtype="<i2")
    if len(pcm) != 303840 or sha(args.pcm.read_bytes()) != "88742a15479a85665dc63c917e1ed912f8368e3df0d0b90e98bfef6d1ca60bbf":
        raise ValueError("Wrong same-call source")
    asset = args.filters.read_bytes()
    if sha(asset) != capture.benchmark.EXPECTED_MEL_SHA256:
        raise ValueError("Official mel asset hash differs")
    with np.load(args.filters, allow_pickle=False) as data:
        mel = data["mel_128"].astype(np.float32)
    if mel.shape != (128, 201):
        raise ValueError("Wrong mel filter shape")
    args.output.mkdir(parents=True, exist_ok=True)
    audio = pcm.astype(np.float32) / 32768
    sources = {"linear2x": capture.benchmark.upsample2(pcm),
               "polyphase2x": resample_poly(audio, 2, 1).astype(np.float32)}
    records = []
    raw_by_source = {}
    for source, a in sources.items():
        raw = logs(a, mel, len(pcm) // 80)[1000:3798].copy()
        raw_by_source[source] = raw
        raw.astype("<f4").tofile(args.output / (source + ".trim.rawlog128.f32"))
        q = capture.benchmark.quantize(raw)
        dequant = q.astype(np.float32) / 16 - 10
        matrices = {}
        for mode, l in [("float", raw), ("q8", dequant)]:
            pad = np.full((3000, 128), -10, np.float32)
            pad[:len(l)] = l
            matrix = capture.benchmark.normalize(pad).T.astype("<f4")
            name = source + ".trim." + mode + "128.mel.f32"
            matrix.tofile(args.output / name)
            matrices[mode] = matrix
            records.append({"name": name, "source": source, "quantization": mode,
                            "sha256": sha(matrix.tobytes()), "bytes": matrix.nbytes,
                            "source_span_samples8": [80000, 303840],
                            "source_frame_span": [1000, 3798], "real_frames": len(raw),
                            "shape": [128, 3000], "layout": "float32LE_mel_major",
                            "profile": "Whisper128_resampling_control_NOT_live",
                            "whole_call_stft_context_preserved": True})
        difference = np.abs(matrices["float"] - matrices["q8"])
        records[-1]["normalized_quant_error"] = {"max": float(difference.max()),
                                                  "mean": float(difference.mean()),
                                                  "p95": float(np.quantile(difference, .95))}
        records[-1]["raw_q8_clipped_values"] = int(np.count_nonzero((raw < -10) | (raw > 5.9375)))
    checks = {}
    for mode, oldname in [("float", "float128"), ("q8", "q8_128")]:
        previous = args.existing / ("source_80000_to_303840." + oldname + ".mel.f32")
        new = args.output / ("linear2x.trim." + mode + "128.mel.f32")
        checks[mode] = {"existing_sha256": sha(previous.read_bytes()),
                        "new_sha256": sha(new.read_bytes()),
                        "exact": previous.read_bytes() == new.read_bytes()}
    if not all(item["exact"] for item in checks.values()):
        raise ValueError("Linear baseline changed; stop before inference")
    raw_diff = np.abs(raw_by_source["linear2x"] - raw_by_source["polyphase2x"])
    canary_audio = sources["polyphase2x"][160000:607680]
    canary = reference_audio(canary_audio)
    np.save(args.output / "canary.polyphase2x.trim.raw128.npy", canary)
    canary_audio.astype("<f4").tofile(args.output / "polyphase2x.trim.pcm16k.f32")
    report = {"source_path": str(args.pcm.resolve()), "source_sha256": sha(args.pcm.read_bytes()),
              "source8_samples": len(pcm), "source_last_sample": int(pcm[-1]),
              "official_filters_sha256": sha(asset), "variants": records,
              "linear_baseline_identity": checks,
              "rawlog_resampler_difference": {"max": float(raw_diff.max()),
                                               "mean": float(raw_diff.mean()),
                                               "p95": float(np.quantile(raw_diff, .95))},
              "canary": {"path": "canary.polyphase2x.trim.raw128.npy",
                         "shape": list(canary.shape), "knf_reference": "same official Canary test configuration",
                         "waveform_context": "whole-call polyphase then trim; KNF starts anew at trim",
                         "duration_seconds": 27.98,
                         "sha256_file": sha((args.output / "canary.polyphase2x.trim.raw128.npy").read_bytes()),
                         "no_Whisper_feature_reuse": True},
              "resample_poly": {"up": 2, "down": 1, "window": ["kaiser", 5.0],
                                "padtype": "constant", "normalized_float_no_pcm_requantization": True},
              "inference_performed": False, "live_compatible": False,
              "privacy": "LOCAL_ONLY_NO_UPLOAD", "reference_used_for_frontend": False}
    (args.output / "manifest.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps({"prepared": len(records), "linear_exact": checks,
                      "rawlog_resampler_difference": report["rawlog_resampler_difference"]}))


if __name__ == "__main__":
    main()
