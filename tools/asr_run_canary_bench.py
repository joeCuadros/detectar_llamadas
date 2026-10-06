#!/usr/bin/env python3
"""Sequential local Canary feature-input benchmark on existing manifest fixtures.

Uses source8 -> declared-linear2x float PCM as primary comparison, source16 WAV
as separate wideband control. No fixture edits, references as prompts, network,
device access, or claims of calibrated confidence/Android performance.
"""
import argparse
import json
import time
from pathlib import Path

import numpy as np

from asr_canary_probe import decode, fingerprint, reference_audio, reference_frontend


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, required=True)
    parser.add_argument("--model-dir", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--all", action="store_true")
    parser.add_argument("--threads", type=int, default=2)
    args = parser.parse_args()
    manifest = json.loads((args.root / "manifest.json").read_text(encoding="utf-8"))
    selected = set(manifest["samsung_selected"])
    cases = [f for f in manifest["fixtures"] if args.all or f["id"] in selected or
             f["id"].startswith("control_") or f["label_status"].startswith("unlabel") or
             f["id"] == "prior_accuracy30"]
    args.output.mkdir(parents=True, exist_ok=True)
    cache = {}
    records = []
    replay_done = False
    for fixture in cases:
        modes = ["narrowband8_linear2x"]
        if fixture["id"] in selected:
            modes.append("wideband16_control")
        for mode in modes:
            started = time.perf_counter()
            if mode == "narrowband8_linear2x":
                path = args.root / fixture["files"]["declared-linear2x.pcm.f32"]["path"]
                audio = np.fromfile(path, dtype="<f4")
                raw = reference_audio(audio)
                duration = len(audio) / 16000
            else:
                path = args.root / fixture["files"]["source16.wav"]["path"]
                raw, duration = reference_frontend(path)
            frontend_seconds = time.perf_counter() - started
            report = decode(args.model_dir, raw, threads=args.threads, model_cache=cache)
            report.update(id=fixture["id"], fixture_id=fixture["id"], mode=mode,
                          engine="canary-180m-flash-int8", reference=fixture.get("reference"),
                          label_status=fixture["label_status"], source_path=str(path.resolve()),
                          source_sha256=fingerprint(path), source_mode="external_knf_logmel128",
                          duration_seconds=duration, frontend_seconds=frontend_seconds,
                          rtf_inference=report["inference_seconds"] / duration,
                          input_coverage="all_source_samples_frontend_snip_edges_default",
                          truncated=not report["eos_reached"],
                          complete=bool(fixture.get("complete", True)) and report["eos_reached"],
                          scored_against_reference=False)
            # Reference text is recorded only after inference, never used by decode.
            target = args.output / (fixture["id"] + "__" + mode + ".json")
            target.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
            records.append(report)
            (args.output / "records.json").write_text(json.dumps(records, ensure_ascii=False, indent=2),
                                                      encoding="utf-8")
            print(json.dumps({"id": fixture["id"], "mode": mode, "text": report["text"],
                              "eos": report["eos_reached"], "rtf": report["rtf_inference"]},
                             ensure_ascii=True), flush=True)
            if not replay_done and fixture["id"] in selected:
                feature_path = args.output / "external_replay_raw128.npy"
                np.save(feature_path, raw)
                replay = decode(args.model_dir, np.load(feature_path, allow_pickle=False),
                                threads=args.threads, model_cache=cache)
                replay.update(feature_file=str(feature_path.resolve()),
                              feature_file_sha256=fingerprint(feature_path),
                              match_feature_hash=replay["features_sha256"] == report["features_sha256"],
                              match_token_ids=[t["id"] for t in replay["tokens"]] ==
                                              [t["id"] for t in report["tokens"]],
                              reference_fixture=fixture["id"], reference_mode=mode)
                (args.output / "external_replay_report.json").write_text(
                    json.dumps(replay, ensure_ascii=False, indent=2), encoding="utf-8")
                if not replay["match_feature_hash"] or not replay["match_token_ids"]:
                    raise RuntimeError("External feature replay differs")
                replay_done = True


if __name__ == "__main__":
    main()
