"""Build non-production Foley evidence from existing 48 kHz measurements."""

import argparse
import csv
import hashlib
import json
from pathlib import Path


def sha256(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def analyze(audio_dir, measurements_path):
    catalog_path = audio_dir / "library.json"
    catalog = json.loads(catalog_path.read_text(encoding="utf-8-sig"))
    sounds = {
        sound["id"]: sound
        for sound in catalog["sounds"]
        if sound["category"] in {"FOLEY", "SFX"}
    }
    with measurements_path.open(encoding="utf-8-sig", newline="") as source:
        rows = list(csv.DictReader(source, delimiter="\t"))
    if len(rows) != len(sounds) or {row["assetId"] for row in rows} != sounds.keys():
        raise ValueError("Measurement IDs must match the Foley/SFX catalog exactly.")

    evidence = []
    for row in rows:
        sound = sounds[row["assetId"]]
        tags = sound["tags"]
        path = (audio_dir / sound["file"]).resolve(strict=True)
        if (
            not path.is_relative_to(audio_dir)
            or row["file"] != sound["file"]
            or row["category"] != sound["category"]
            or row["catalogSha256"] != sound["sha256"]
            or row["catalogTags"].split(";") != tags
            or sha256(path) != sound["sha256"]
        ):
            raise ValueError(f"Measurement provenance mismatch for {sound['id']}.")

        sample_count = int(row["sampleCount48k"])
        peak_sample = int(row["peakSample48k"])
        if not 0 <= peak_sample < sample_count:
            raise ValueError(f"Invalid peak location for {sound['id']}.")
        action = row["candidateActions"] or None
        material = row["candidateMaterials"] or None
        reasons = ["NO_INDEPENDENT_CLASSIFIER_EVIDENCE", "PEAK_IS_NOT_CONFIRMED_IMPACT"]
        if not action:
            reasons.append("ACTION_UNKNOWN")
        if not material:
            reasons.append("MATERIAL_UNKNOWN")
        evidence.append({
            "assetId": sound["id"],
            "sha256": sound["sha256"],
            "category": sound["category"],
            "catalog": {
                "file": sound["file"], "tags": tags, "sourceUrl": sound["sourceUrl"],
                "license": sound["rights"]["license"], "mood": sound.get("mood"),
            },
            "classification": {
                "action": action, "object": row["candidateObjects"] or None,
                "material": material, "space": None, "impactSample": None,
                "provenance": "CATALOG_TAGS", "confidence": "UNVERIFIED",
            },
            "measurement": {
                "sampleRate": 48000, "samples": sample_count, "peakSample": peak_sample,
                "peakDbfs": row["peakDbFS"], "rmsDbfs": row["rmsDbFS"],
            },
            "selectionEligible": False,
            "exclusions": reasons,
        })
    return {
        "schema": "foley-analysis-evidence-1",
        "catalogSha256": sha256(catalog_path),
        "measurementsSha256": sha256(measurements_path),
        "sounds": evidence,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("audio_directory", type=Path)
    parser.add_argument("measurements", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    if args.output.name.lower() == "sound-features-1.json":
        parser.error("Evidence cannot be written to the production sound features file.")
    result = analyze(args.audio_directory.resolve(strict=True), args.measurements)
    with args.output.open("x", encoding="utf-8") as output:
        json.dump(result, output, ensure_ascii=False, indent=2)
        output.write("\n")
    print(f"Recorded evidence for {len(result['sounds'])} assets. No production approvals generated.")


if __name__ == "__main__":
    main()
