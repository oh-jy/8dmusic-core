import argparse
import hashlib
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile


EXPECTED = {
    "libsherpa-onnx-jni.so": "b4a53d915c19cb6d09b1cdc9a8084be54419b647aab9097ffdfb46f30c3c4dd8",
    "libonnxruntime.so": "52329b7c8e5fcd5c1aa88b01093215faaef362e3f3d0e374cb8b10d1e4704677",
}


def default_onnx_aar() -> Path:
    root = Path.home() / ".gradle/caches/modules-2/files-2.1"
    matches = sorted(root.glob("com.microsoft.onnxruntime/onnxruntime-android/1.20.0/*/*.aar"))
    if not matches:
        raise SystemExit("Cannot find onnxruntime-android-1.20.0.aar; pass --onnx-aar")
    return matches[0]


def main():
    parser = argparse.ArgumentParser(description="Package external native inference runtime libraries.")
    parser.add_argument("--sherpa-aar", type=Path,
                        default=Path(__file__).resolve().parents[1] / "app/libs/sherpa-onnx-static-link-onnxruntime-1.13.8.aar")
    parser.add_argument("--onnx-aar", type=Path)
    parser.add_argument("--notice", type=Path,
                        default=Path(__file__).resolve().parents[1] / "docs/models/inference-runtime-NOTICE.txt")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    onnx_aar = args.onnx_aar or default_onnx_aar()
    entries = {
        "libsherpa-onnx-jni.so": (args.sherpa_aar, "jni/arm64-v8a/libsherpa-onnx-jni.so"),
        "libonnxruntime.so": (onnx_aar, "jni/arm64-v8a/libonnxruntime.so"),
    }
    payloads = {}
    for name, (archive, entry) in entries.items():
        with ZipFile(archive) as package:
            data = package.read(entry)
        digest = hashlib.sha256(data).hexdigest()
        if digest != EXPECTED[name]:
            parser.error(f"Unsupported runtime library: {name} SHA-256 {digest}")
        payloads[name] = data
    if not 0 < args.notice.stat().st_size <= 65536:
        parser.error("Notice must be between 1 byte and 64 KiB")
    license_text = args.notice.read_text(encoding="utf-8").strip()
    if not license_text:
        parser.error("Supply the actual runtime notice")
    license_text += "\n\n" + (Path(__file__).resolve().parents[1] / "LICENSE").read_text(encoding="utf-8")
    with ZipFile(args.output, "x", compression=ZIP_DEFLATED) as package:
        for name, data in payloads.items():
            package.writestr(name, data)
        package.writestr("LICENSE.txt", license_text)
    print(f"Created {args.output}:")
    for name, data in payloads.items():
        print(f"  {name} {len(data)} SHA256 {hashlib.sha256(data).hexdigest()}")


if __name__ == "__main__":
    main()
