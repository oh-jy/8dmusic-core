import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile


def main():
    parser = argparse.ArgumentParser(description="Package licensed separation or supported ASR weights for offline import.")
    parser.add_argument("--kind", choices=("separation", "asr"), default="separation")
    parser.add_argument("--model", type=Path, required=True)
    parser.add_argument("--config", type=Path)
    parser.add_argument("--license", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if not 0 < args.license.stat().st_size <= 65536:
        parser.error("License must be between 1 byte and 64 KiB")
    license_text = args.license.read_text(encoding="utf-8")
    if not license_text.strip():
        parser.error("Supply the actual model license")
    if args.kind == "asr":
        hashes = {
            "model.int8.onnx": "68c9c943840f7d9cf3e8a4970ba50f404feb5277f611fa82b7e72267786fa84a",
            "tokens.txt": "6fed8c6c248516f38e7faa19404b57413e8ce259f1cbc1fa4aebc86eac32fdfd",
            "bbpe.model": "503204e0690eff065e30d0e01898c9ab06d0e6dc376a741eb6846198f95b2f82",
        }
        for name, expected in hashes.items():
            with (args.model / name).open("rb") as source:
                if hashlib.file_digest(source, "sha256").hexdigest() != expected:
                    parser.error(f"Unsupported ASR model file: {name}")
        license_text += "\n\n" + (Path(__file__).resolve().parents[1] / "LICENSE").read_text(encoding="utf-8")
        with ZipFile(args.output, "x", compression=ZIP_DEFLATED) as package:
            for name in hashes:
                package.write(args.model / name, name)
            package.writestr("LICENSE.txt", license_text)
        print(f"Created {args.output}: verified Chinese Zipformer CTC weights")
        return
    if not 0 < args.model.stat().st_size <= 256*1024*1024:
        parser.error("Model must be between 1 byte and 256 MiB")
    if args.config is None or not 0 < args.config.stat().st_size <= 65536:
        parser.error("Config must be between 1 byte and 64 KiB")
    manifest = json.loads(args.config.read_text(encoding="utf-8"))
    if manifest.get("format") != "mdx-stft-v1":
        parser.error("Expected mdx-stft-v1 configuration")
    with args.model.open("rb") as source:
        manifest["sha256"] = hashlib.file_digest(source, "sha256").hexdigest()
    with ZipFile(args.output, "x", compression=ZIP_DEFLATED) as package:
        package.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False, indent=2))
        package.write(args.model, "model.onnx")
        package.writestr("LICENSE.txt", license_text)
    print(f"Created {args.output}: model SHA-256 {manifest['sha256']}")


if __name__ == "__main__":
    main()
