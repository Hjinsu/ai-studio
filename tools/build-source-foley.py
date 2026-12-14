"""Match the provider's original file descriptions to verified local Foley timing."""

import argparse
import array
import csv
import hashlib
import json
import math
import re
import subprocess
import zipfile
from pathlib import Path


SOURCE = "https://opengameart.org/content/100-cc0-sfx-2"
DOWNLOAD = "https://opengameart.org/sites/default/files/sfx_100_v2.zip"
EXPLICIT = re.compile(r"sfx100v2_(metal_hit|wood_hit|footstep_wood)_\d+\.ogg")


def sha(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def timing(path, count, ffmpeg):
    result = subprocess.run(
        [ffmpeg, "-nostdin", "-v", "error", "-i", str(path), "-ac", "1",
         "-ar", "48000", "-f", "f32le", "pipe:1"],
        capture_output=True, check=True, timeout=15,
    )
    pcm = array.array("f")
    pcm.frombytes(result.stdout)
    if len(pcm) != count or not pcm or any(not math.isfinite(sample) for sample in pcm):
        return None
    block = 240
    envelope = [math.sqrt(sum(s * s for s in pcm[i:i + block]) / block)
                for i in range(0, len(pcm), block)]
    peak = max(envelope)
    if peak < 0.01 or envelope[-1] > peak * 0.18:
        return None
    audible = [i for i, rms in enumerate(envelope) if rms >= max(0.003, peak * 0.08)]
    dominant = [i for i, rms in enumerate(envelope) if rms >= peak * 0.40]
    if not dominant or dominant[-1] - audible[0] > 20:
        return None
    onset = audible[0] * block
    return {"sampleRate": 48000, "sampleCount": count, "impactSample": onset,
            "leadingBelowThresholdSamples": onset,
            "trailingBelowThresholdSamples": max(0, count - (audible[-1] + 1) * block),
            "peakDbfs": 20 * math.log10(max(map(abs, pcm))),
            "rmsDbfs": 20 * math.log10(math.sqrt(sum(s * s for s in pcm) / count)),
            "method": "5ms-rms-single-attack-1"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("audio", type=Path)
    parser.add_argument("metadata", type=Path)
    parser.add_argument("measurements", type=Path)
    parser.add_argument("original_zip", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    args = parser.parse_args()
    root = args.audio.resolve(strict=True)
    catalog = json.loads((root / "library.json").read_text(encoding="utf-8-sig"))
    originals = {row["id"]: row for row in json.loads(args.metadata.read_text(encoding="utf-8-sig"))}
    with args.measurements.open(encoding="utf-8-sig", newline="") as source:
        measurements = {row["assetId"]: row for row in csv.DictReader(source, delimiter="\t")}
    snapshots = {}
    inventory = []
    features = []
    with zipfile.ZipFile(args.original_zip) as archive:
        for sound in catalog["sounds"]:
            original = originals.get(sound["id"], {})
            relative = original.get("originalFile")
            filename = Path(relative).name if relative else None
            rights = sound["rights"]
            reference = rights["evidenceRef"]
            if reference not in snapshots:
                snapshot = (root / reference).resolve(strict=True)
                if not snapshot.is_relative_to(root):
                    raise ValueError("Rights evidence path escapes catalog")
                snapshots[reference] = sha(snapshot)
            classification = EXPLICIT.fullmatch(filename or "")
            measurement = measurements.get(sound["id"])
            entry = {
                "assetId": sound["id"], "sha256": sound["sha256"], "sourceUrl": sound["sourceUrl"],
                "license": rights["license"], "licenseEvidence": reference, "author": original.get("author"),
                "originalFile": relative, "originalSha256": original.get("originalSha256"),
                "downloadUrl": original.get("downloadUrl"), "catalogTags": sound["tags"],
                "sourceDescription": filename if classification and original.get("downloadUrl") == DOWNLOAD else None,
                "eligible": False, "exclusion": "NO_EXPLICIT_PROVIDER_ACTION_AND_MATERIAL",
            }
            inventory.append(entry)
            if (not classification or sound["sourceUrl"] != SOURCE or original.get("downloadUrl") != DOWNLOAD
                    or rights["license"] != "CC0-1.0" or not measurement):
                continue
            if hashlib.sha256(archive.read(filename)).hexdigest() != original["originalSha256"]:
                raise ValueError(f"Original asset hash differs: {filename}")
            path = (root / sound["file"]).resolve(strict=True)
            if (not path.is_relative_to(root) or sha(path) != sound["sha256"]
                    or measurement["catalogSha256"] != sound["sha256"]):
                raise ValueError(f"Local asset hash differs: {sound['id']}")
            measured = timing(path, int(measurement["sampleCount48k"]), args.ffmpeg)
            if measured is None or measured["impactSample"] >= sound["durationMs"] * 48:
                entry["exclusion"] = "SINGLE_IMPACT_NOT_MEASURABLE"
                continue
            label = classification[1]
            material = "METAL" if label == "metal_hit" else "WOOD"
            is_step = label == "footstep_wood"
            action = "FOOTSTEP" if is_step else "HIT"
            object_name = "footstep" if is_step else material.lower() + " object"
            entry.update(eligible=True, exclusion=None, timing=measured, action=action,
                         material=material, object=object_name, space=None)
            features.append({
                "sha256": sound["sha256"], "actions": [action], "materials": [material],
                "impactSample": measured["impactSample"], "surfaces": [material] if is_step else [],
                "source": {"policy": "foley-source-onset-1", "originalSha256": original["originalSha256"],
                           "sourceUrl": SOURCE, "license": rights["license"], "object": object_name, "space": None},
            })
    evidence = args.output / "foley-source-evidence-1.json"
    with evidence.open("x", encoding="utf-8") as output:
        json.dump({"schema": "foley-source-evidence-1", "catalogSha256": sha(root / "library.json"),
                   "originalZipSha256": sha(args.original_zip), "licenseSnapshots": snapshots,
                   "sounds": inventory}, output, ensure_ascii=False, indent=2)
        output.write("\n")
    evidence_sha = sha(evidence)
    for feature in features:
        feature["source"]["evidenceSha256"] = evidence_sha
    with (args.output / "sound-features-1.json").open("x", encoding="utf-8") as output:
        json.dump({"schema": "sound-features-1", "sounds": features}, output, indent=2)
        output.write("\n")
    print(f"Inventoried {len(inventory)} sounds; {len(features)} have provider and measured timing evidence.")


if __name__ == "__main__":
    main()
