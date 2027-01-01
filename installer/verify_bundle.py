"""Check the signed setup APK and both nested, independently signed packages."""
import hashlib
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def verify_app(tools, path, package, code, signer):
    suffix = ".exe" if sys.platform == "win32" else ""
    manifest = subprocess.check_output(
        [tools / ("aapt" + suffix), "dump", "badging", path], encoding="utf-8", errors="replace"
    )
    expected = f"package: name='{package}' versionCode='{code}'"
    require(expected in manifest.splitlines()[0], "Unexpected package or version for " + path.name)
    report = subprocess.check_output(
        ["java", "-jar", tools / "lib/apksigner.jar", "verify", "--print-certs", path],
        encoding="utf-8", errors="replace",
    )
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$", report, re.M)
    require(certs == [signer], "Unexpected signer for " + path.name)
    print(package, "verified")


def verify_notices(archive):
    root = Path(__file__).resolve().parent
    notices = root / "app/src/main/assets/notices"
    expected = {"maps/LICENSE": root.parent / "LICENSE", "maps/NOTICE": root.parent / "NOTICE"}
    for entry in ("README.txt", "microg/LICENSE", "microg/Apache-2.0.txt",
                  "microg/CC-BY-4.0.txt", "microg/CC0-1.0.txt"):
        expected[entry] = notices / entry
    for name, path in expected.items():
        embedded = archive.read("assets/notices/" + name)
        # Windows checkouts may use CRLF for notices tracked as text.
        require(embedded.strip() and embedded.splitlines() == path.read_bytes().splitlines(),
                "Missing or modified notice: " + name)


def main():
    if len(sys.argv) != 4:
        raise SystemExit("Usage: python verify_bundle.py SETUP.apk BUILD_TOOLS_DIR EXPECTED_SETUP_CERT_SHA256")
    bundle, tools = map(Path, sys.argv[1:3])
    source = Path(__file__).parent / "app/src/main/assets/payload.properties"
    pins = dict(line.split("=", 1) for line in source.read_text().splitlines() if line and not line.startswith("#"))
    verify_app(tools, bundle, "dev.customtts.gmaps.setup", "1", sys.argv[3].lower())
    with zipfile.ZipFile(bundle) as archive, tempfile.TemporaryDirectory() as work:
        names = archive.namelist()
        require(len(names) == len(set(names)), "Duplicate entry")
        apks = sorted(n for n in names if n.lower().endswith(".apk"))
        require(apks == ["assets/maps.apk", "assets/microg.apk"], "Incorrect embedded APK list")
        require(archive.read("assets/payload.properties") == source.read_bytes(), "Embedded pins changed")
        verify_notices(archive)
        for key in ["microg", "maps"]:
            path = Path(work) / (key + ".apk")
            digest = hashlib.sha256()
            with archive.open("assets/" + path.name) as src, path.open("wb") as target:
                while data := src.read(262144):
                    digest.update(data)
                    target.write(data)
            require(path.stat().st_size == int(pins[key + ".bytes"]), "Size mismatch")
            require(digest.hexdigest() == pins[key + ".sha256"], "Hash mismatch")
            verify_app(tools, path, pins[key + ".package"], pins[key + ".code"], pins[key + ".signer"])
    print("Both payloads and the setup APK verified.")


if __name__ == "__main__":
    main()
