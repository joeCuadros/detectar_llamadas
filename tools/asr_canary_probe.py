#!/usr/bin/env python3
"""Local Canary 180M ONNX probe: external log-mel -> encoder -> decoder.

No network, downloads, device access or Android/firmware changes.
Model contract follows sherpa-onnx scripts/nemo/canary/{export_onnx,test}_180m_flash.py
(Xiaomi Corp., Fangjun Kuang, Apache-2.0). Scores are NOT calibrated confidence.
"""
import argparse
import hashlib
import json
import math
import time
import wave
from pathlib import Path

import numpy as np


def validate_features(features):
    x = np.asarray(features)
    if x.ndim == 3 and x.shape[0] == 1:
        x = x[0]
    if x.ndim != 2 or x.shape[1] != 128 or x.shape[0] < 2:
        raise ValueError("Expected unbatched [T,128] or [1,T,128], T >= 2")
    if not np.issubdtype(x.dtype, np.floating) or not np.isfinite(x).all():
        raise ValueError("Features must be finite floating point; INT8 needs explicit dequantization")
    return np.ascontiguousarray(x, dtype=np.float32)


def normalize_features(x):
    """Match official test script: population std per band, epsilon 1e-5."""
    x = validate_features(x)
    return np.ascontiguousarray((x - x.mean(0, keepdims=True)) /
                               (x.std(0, keepdims=True) + 1e-5), dtype=np.float32)


def read_tokens(path):
    mapping = {}
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        token, ident = line.rsplit(maxsplit=1)
        ident = int(ident)
        if ident in mapping:
            raise ValueError("Duplicate token ID")
        mapping[ident] = token
    return mapping


def spanish_prompt(tokens, pnc=True):
    inverse = {token: ident for ident, token in tokens.items()}
    names = ["<|startofcontext|>", "<|startoftranscript|>", "<|emo:undefined|>",
             "<|es|>", "<|es|>", "<|pnc|>" if pnc else "<|nopnc|>",
             "<|noitn|>", "<|notimestamp|>", "<|nodiarize|>"]
    return [inverse[name] for name in names], inverse["<|endoftext|>"]


def token_statistics(logits):
    z = np.asarray(logits, dtype=np.float64).reshape(-1)
    if not z.size or not np.isfinite(z).all():
        raise ValueError("Nonfinite or empty decoder logits")
    chosen = int(z.argmax())
    log_probs = z - (z.max() + np.log(np.exp(z - z.max()).sum()))
    entropy = -float((np.exp(log_probs) * log_probs).sum())
    return {"id": chosen, "log_probability": float(log_probs[chosen]),
            "probability_uncalibrated": float(np.exp(log_probs[chosen])),
            "entropy_nats": entropy}


def reference_frontend(wav_path):
    """Exact KNF options from official ONNX test, no substitute frontend."""
    with wave.open(str(wav_path), "rb") as wav:
        if (wav.getnchannels(), wav.getsampwidth(), wav.getframerate()) != (1, 2, 16000):
            raise ValueError("Reference WAV must be mono PCM16 16000 Hz; resample explicitly first")
        pcm = np.frombuffer(wav.readframes(wav.getnframes()), dtype="<i2")
    audio = pcm.astype(np.float32) / 32768.0
    return reference_audio(audio), len(audio) / 16000.0


def reference_audio(audio):
    """Normalized 16k mono float waveform, exact upstream KNF configuration."""
    import kaldi_native_fbank as knf
    audio = np.asarray(audio, dtype=np.float32)
    if audio.ndim != 1 or not np.isfinite(audio).all() or np.max(np.abs(audio), initial=0) > 1:
        raise ValueError("Expected finite normalized mono waveform")
    opts = knf.FbankOptions()
    opts.frame_opts.dither = 0
    opts.frame_opts.remove_dc_offset = False
    opts.frame_opts.window_type = "hann"
    opts.mel_opts.low_freq = 0
    opts.mel_opts.num_bins = 128
    opts.mel_opts.is_librosa = True
    fbank = knf.OnlineFbank(opts)
    fbank.accept_waveform(16000, audio)
    # Like upstream test, do not InputFinished/change snip_edges defaults.
    if fbank.num_frames_ready < 2:
        raise ValueError("Audio too short for reference frontend")
    raw = np.stack([np.array(fbank.get_frame(i)) for i in range(fbank.num_frames_ready)])
    return validate_features(raw)


def fingerprint(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def decode(model_dir, features, normalized=False, max_tokens=256, threads=2, pnc=True, model_cache=None):
    import onnxruntime as ort
    if max_tokens <= 0 or threads <= 0:
        raise ValueError("max_tokens and threads must be positive")
    directory = Path(model_dir)
    paths = {name: directory / filename for name, filename in
             [("encoder", "encoder.int8.onnx"), ("decoder", "decoder.int8.onnx"),
              ("tokens", "tokens.txt")]}
    for path in paths.values():
        if not path.is_file():
            raise FileNotFoundError(path)
    started = time.perf_counter()
    options = ort.SessionOptions()
    options.intra_op_num_threads = threads
    options.inter_op_num_threads = 1
    cache_key = (str(directory.resolve()), threads)
    resident = model_cache is not None and cache_key in model_cache
    if resident:
        encoder, decoder, hashes = model_cache[cache_key]
    else:
        encoder = ort.InferenceSession(str(paths["encoder"]), options, providers=["CPUExecutionProvider"])
        decoder = ort.InferenceSession(str(paths["decoder"]), options, providers=["CPUExecutionProvider"])
        hashes = {k: fingerprint(v) for k, v in paths.items()}
        if model_cache is not None:
            model_cache[cache_key] = (encoder, decoder, hashes)
    load_seconds = time.perf_counter() - started
    meta = encoder.get_modelmeta().custom_metadata_map
    if meta.get("feat_dim") != "128" or meta.get("normalize_type") != "per_feature":
        raise ValueError(f"Unexpected model metadata: {meta}")
    ei, di = encoder.get_inputs(), decoder.get_inputs()
    if len(ei) != 2 or len(encoder.get_outputs()) != 3 or len(di) != 9 or len(decoder.get_outputs()) != 7:
        raise ValueError("Unexpected Canary encoder/decoder IO contract")
    tokens = read_tokens(paths["tokens"])
    prompt, eos = spanish_prompt(tokens, pnc)
    raw = validate_features(features)
    x = raw if normalized else normalize_features(raw)
    inference_start = time.perf_counter()
    states, lengths, mask = encoder.run(None, {ei[0].name: x[None],
                                            ei[1].name: np.array([len(x)], dtype=np.int64)})
    encoder_seconds = time.perf_counter() - inference_start
    caches = [np.zeros((1, 0, 1024), np.float32) for _ in range(6)]

    def step(ident, position):
        nonlocal caches
        feed = {di[0].name: np.array([[ident, position]], dtype=np.int32),
                di[7].name: states, di[8].name: mask}
        feed.update({di[i + 1].name: cache for i, cache in enumerate(caches)})
        out = decoder.run(None, feed)
        caches = out[1:]
        return out[0]

    decoder_start = time.perf_counter()
    for position, ident in enumerate(prompt):
        logits = step(ident, position)
    generated = []
    ended = False
    for i in range(max_tokens):
        score = token_statistics(logits)
        if score["id"] not in tokens:
            raise ValueError("Decoder emitted unknown token ID")
        score["piece"] = tokens[score["id"]]
        generated.append(score)
        if score["id"] == eos:
            ended = True
            break
        # Absolute position of consumed token, after all prompt tokens.
        logits = step(score["id"], len(prompt) + i)
    text = "".join(t["piece"] for t in generated if t["id"] != eos).replace("\u2581", " ").strip()
    decoder_seconds = time.perf_counter() - decoder_start
    return {"text": text, "eos_reached": ended,
            "termination": "eos" if ended else "token_limit_incomplete",
            "language_source": "es", "language_target": "es", "tokens": generated,
            "scores_are_calibrated": False, "features_shape": list(x.shape),
            "features_sha256": hashlib.sha256(x.tobytes()).hexdigest(),
            "model_metadata": meta, "model_sha256": hashes, "model_cache_hit": resident,
            "ort_version": ort.__version__, "provider": "CPUExecutionProvider", "threads": threads,
            "model_load_seconds": load_seconds, "encoder_seconds": encoder_seconds,
            "decoder_seconds": decoder_seconds, "inference_seconds": encoder_seconds + decoder_seconds,
            "position_policy": "absolute_prompt_plus_generated", "peak_rss_bytes": None,
            "wer": None, "cer": None,
            "limitations": ["Host benchmark, not Android", "No ground truth WER/CER",
                            "Token probabilities are uncalibrated, not fraud confidence"]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model-dir", type=Path, required=True)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--features", type=Path, help="External log-mel .npy, [T,128]")
    source.add_argument("--wav", type=Path, help="Local 16k PCM16 mono reference only")
    parser.add_argument("--features-normalized", action="store_true")
    parser.add_argument("--duration", type=float, help="Actual source duration for external features")
    parser.add_argument("--save-features", type=Path, help="Save raw reference log-mel .npy")
    parser.add_argument("--max-tokens", type=int, default=256)
    parser.add_argument("--threads", type=int, default=2)
    parser.add_argument("--no-pnc", action="store_true")
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    if args.wav and args.features_normalized:
        parser.error("--features-normalized only applies to --features")
    frontend_start = time.perf_counter()
    if args.wav:
        features, duration = reference_frontend(args.wav)
        if args.save_features:
            args.save_features.parent.mkdir(parents=True, exist_ok=True)
            np.save(args.save_features, features)
    else:
        features = validate_features(np.load(args.features, allow_pickle=False))
        duration = args.duration
    frontend_seconds = time.perf_counter() - frontend_start
    report = decode(args.model_dir, features, args.features_normalized, args.max_tokens,
                    args.threads, not args.no_pnc)
    report.update(source_mode="external_logmel" if args.features else "reference_knf_from_local_pcm",
                  source_path=str((args.features or args.wav).resolve()),
                  frontend_seconds=frontend_seconds, duration_seconds=duration)
    report["rtf_inference"] = (report["inference_seconds"] / duration
                               if duration is not None and math.isfinite(duration) and duration > 0 else None)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({k: report[k] for k in ["text", "eos_reached", "source_mode", "rtf_inference"]},
                     ensure_ascii=True))


if __name__ == "__main__":
    main()
