"""Set matching package versions in a disposable CI checkout, never in Git."""

import json
from pathlib import Path
import plistlib
import re
import sys

from release_plan import VERSION


def replace(path, pattern, value):
    path = Path(path)
    text, count = re.subn(pattern, lambda m: m[1] + value, path.read_text(encoding="utf-8"))
    if count != 1:
        raise ValueError(f"Expected one version field for {path}, found {count}")
    path.write_text(text, encoding="utf-8")


def stamp(version, code):
    if not VERSION.fullmatch(version) or not 2048 < code <= 2_100_000_000:
        raise ValueError("Invalid production version or build code")
    for name in ("package.json", "package-lock.json", "src-tauri/tauri.conf.json"):
        path = Path(name)
        data = json.loads(path.read_text(encoding="utf-8"))
        data["version"] = version
        if name == "package-lock.json":
            data["packages"][""]["version"] = version
        path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    for name in ("Cargo.toml", "Cargo.lock"):
        replace(f"src-tauri/{name}", r'(?m)(^name = "omnix"\s+version = ")[^"]+', version)
    gradle = "src-tauri/gen/android/app/build.gradle.kts"
    replace(gradle, r'(tauri\.android\.versionName", ")[^"]+', version)
    replace(gradle, r'(environmentVariable\("OMNIX_ANDROID_VERSION_CODE"\)\s*\.orElse\(")\d+', str(code))
    apple = Path("src-tauri/gen/apple")
    path = apple / "omnix_iOS/Info.plist"
    plist = plistlib.loads(path.read_bytes())
    for key, value in (("CFBundleShortVersionString", version), ("CFBundleVersion", str(code))):
        replace(apple / "project.yml", f'({key}: ")[^"]+', value)
        plist[key] = value
    path.write_bytes(plistlib.dumps(plist, sort_keys=False))


if __name__ == "__main__":
    stamp(sys.argv[1], int(sys.argv[2]))
