#!/usr/bin/env python3
"""Verify the bundled OpenCode runtimes against their checked-in manifest."""
import hashlib
import json
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = ROOT / "server/src/main/assets/opencode-runtime.json"


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> int:
    apk = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else None
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    if manifest.get("schemaVersion") != 1:
        raise SystemExit("Unsupported runtime manifest schema")
    failures = []
    for artifact in manifest["artifacts"]:
        path = ROOT / "server/src/main/jniLibs" / artifact["abi"] / artifact["file"]
        if not path.is_file():
            failures.append(f"{artifact['abi']}: missing {path.relative_to(ROOT)}")
            continue
        size = path.stat().st_size
        if size != artifact["size"]:
            failures.append(f"{artifact['abi']}: size {size} != {artifact['size']}")
            continue
        actual = sha256(path)
        if actual != artifact["sha256"]:
            failures.append(f"{artifact['abi']}: SHA-256 {actual} != {artifact['sha256']}")
            continue
        print(f"{artifact['abi']}: {manifest['version']} ({size} bytes, SHA-256 OK)")
        if apk is not None:
            entry = f"lib/{artifact['abi']}/{artifact['file']}"
            with zipfile.ZipFile(apk) as archive:
                try:
                    info = archive.getinfo(entry)
                except KeyError:
                    failures.append(f"APK {artifact['abi']}: missing {entry}")
                    continue
                if info.file_size != artifact["size"]:
                    failures.append(f"APK {artifact['abi']}: size {info.file_size} != {artifact['size']}")
                    continue
                digest = hashlib.sha256()
                with archive.open(entry) as stream:
                    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                        digest.update(chunk)
                if digest.hexdigest() != artifact["sha256"]:
                    failures.append(f"APK {artifact['abi']}: SHA-256 {digest.hexdigest()} != {artifact['sha256']}")
                    continue
                print(f"APK {artifact['abi']}: {info.file_size} bytes, SHA-256 OK")
    if failures:
        for failure in failures:
            print(f"ERROR: {failure}")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
