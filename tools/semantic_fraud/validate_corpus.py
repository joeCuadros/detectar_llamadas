"""Validate authored text/span contracts and grouped splits; never certify accuracy."""
from __future__ import annotations
import argparse
from collections import Counter
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
SCHEMA = HERE / "annotation_schema.json"

def load_rows(path: Path) -> list[dict]:
    if path.stat().st_size > 8 * 1024 * 1024:
        raise ValueError("pilot file exceeds 8 MiB cap")
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]

def _schema(value, schema, root, location="record"):
    if "$ref" in schema:
        target = root
        for part in schema["$ref"].removeprefix("#/").split("/"):
            target = target[part]
        return _schema(value, target, root, location)
    if "const" in schema and (type(value) is not type(schema["const"]) or value != schema["const"]):
        raise ValueError(f"{location}: const mismatch")
    if "enum" in schema and value not in schema["enum"]:
        raise ValueError(f"{location}: unknown enum")
    kinds = schema.get("type", [])
    kinds = [kinds] if isinstance(kinds, str) else kinds
    types = {"object": dict, "array": list, "string": str, "integer": int, "null": type(None)}
    if kinds and not any(type(value) is types[k] for k in kinds):
        raise ValueError(f"{location}: type mismatch")
    if isinstance(value, dict):
        missing = set(schema.get("required", [])) - value.keys()
        if missing:
            raise ValueError(f"{location}: missing {sorted(missing)}")
        props = schema.get("properties", {})
        if schema.get("additionalProperties") is False and value.keys() - props.keys():
            raise ValueError(f"{location}: unexpected field")
        for key, child in value.items():
            if key in props:
                _schema(child, props[key], root, f"{location}.{key}")
    elif isinstance(value, list):
        if schema.get("uniqueItems") and len({json.dumps(x, sort_keys=True) for x in value}) != len(value):
            raise ValueError(f"{location}: duplicate item")
        for item in value:
            _schema(item, schema.get("items", {}), root, location + "[]")
    elif isinstance(value, str) and len(value) < schema.get("minLength", 0):
        raise ValueError(f"{location}: empty string")
    elif type(value) is int and value < schema.get("minimum", value):
        raise ValueError(f"{location}: below minimum")

def validate(rows: list[dict], schema_path: Path = SCHEMA, *, required_splits=("train", "dev", "test")) -> dict:
    required_splits = set(required_splits)
    if required_splits not in ({"train", "dev"}, {"train", "dev", "test"}):
        raise ValueError("Only full or explicit development-only partitions are supported")
    schema = json.loads(schema_path.read_text(encoding="utf-8"))
    ids, grouped, by_id, texts = set(), {}, {}, {}
    for row in rows:
        _schema(row, schema, schema)
        rid = row["id"]
        if rid in ids:
            raise ValueError(f"duplicate id {rid}")
        ids.add(rid); by_id[rid] = row
        if row["group"] != row["family"]:
            raise ValueError("group must be the conservative script-family unit")
        for key in ("group", "call_group", "family"):
            group = (key, row[key])
            if group in grouped and grouped[group] != row["split"]:
                raise ValueError(f"split leakage in {group}")
            grouped[group] = row["split"]
        # Exact duplicates across partitions also leak even if identifiers differ.
        text = row["text"]
        if text in texts and texts[text] != row["split"]:
            raise ValueError("duplicate text across splits")
        texts[text] = row["split"]
        supported = set()
        if (row["source"]["kind"] == "synthetic_asr_perturbation") != (row["source"]["variant"] == "perturbation"):
            raise ValueError("perturbation provenance mismatch")
        for evidence in row["reference_evidence"]:
            start, end = evidence["start"], evidence["end"]
            if not 0 <= start < end <= len(text) or text[start:end] != evidence["text"]:
                raise ValueError(f"invalid exact span in {rid}")
            supported.add(evidence["label"])
            if evidence["label"].startswith("REQUEST_") and (
                evidence["modality"] != "DIRECT" or evidence["actor"] != "ADDRESSEE"
            ):
                raise ValueError("current request requires direct addressee evidence")
            expected_objects = {"REQUEST_CREDENTIAL": "credential", "REQUEST_CODE": "code",
                                "REQUEST_MONEY": "money", "REQUEST_REMOTE_ACCESS": "remote_access"}
            if evidence["label"] in expected_objects and evidence["object"] != expected_objects[evidence["label"]]:
                raise ValueError("request/object mismatch")
            if evidence["label"] == "ACTION_UNRESOLVED" and (
                evidence["modality"] != "AMBIGUOUS" or evidence["actor"] != "UNKNOWN"
            ):
                raise ValueError("unresolved action must remain ambiguous/unknown")
            expected_modalities = {"NEGATED_REQUEST": {"NEGATED"}, "ADVICE": {"ADVICE"},
                                  "REPORTED_REQUEST": {"REPORTED", "HYPOTHETICAL"}}
            if evidence["label"] in expected_modalities and evidence["modality"] not in expected_modalities[evidence["label"]]:
                raise ValueError("label/modality mismatch")
        if supported != set(row["labels"]):
            raise ValueError(f"labels/evidence mismatch in {rid}")
    for row in rows:
        reference = row["source"]["revision_of"]
        if reference is not None:
            if reference not in by_id or reference == row["id"]:
                raise ValueError("invalid revision reference")
            other = by_id[reference]
            if any(other[k] != row[k] for k in ("family", "call_group", "split")):
                raise ValueError("revision reference crosses group/split")
    splits = Counter(r["split"] for r in rows)
    if not rows or set(splits) != required_splits:
        raise ValueError("nonempty exact partitions required: " + ",".join(sorted(required_splits)))
    train_labels = {x for r in rows if r["split"] == "train" for x in r["labels"]}
    all_labels = {x for r in rows for x in r["labels"]}
    if all_labels - train_labels:
        raise ValueError("labels outside training vocabulary")
    return {"records": len(rows), "families": len({r["family"] for r in rows}),
            "splits": dict(splits), "labels": dict(Counter(x for r in rows for x in r["labels"])),
            "scope": "structural synthetic-corpus checks only; no independent annotation/accuracy"}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("path", type=Path, nargs="?", default=HERE / "public_synthetic_corpus.jsonl")
    parser.add_argument("--development-only", action="store_true", help="Require train/dev only; no held-out evaluation claim")
    args = parser.parse_args()
    splits = ("train", "dev") if args.development_only else ("train", "dev", "test")
    print(json.dumps(validate(load_rows(args.path), required_splits=splits), ensure_ascii=False, sort_keys=True))

if __name__ == "__main__":
    main()
