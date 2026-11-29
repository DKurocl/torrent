"""Record or apply the public Android signature of a tested Actions artifact."""
import argparse
import base64
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess

from apksigcopier import extract_v2_sig, patch_v2_sig

manifest = Path(".github/distribution.json")
fingerprint = Path(".github/release-key.sha256").read_text().strip()


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verify(apk, version, code):
    info = subprocess.check_output(["apksigner", "verify", "--print-certs", str(apk)], text=True)
    certificates = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)", info)
    if certificates != [fingerprint]:
        raise ValueError("Unexpected signing certificate")
    badging = subprocess.check_output(["aapt", "dump", "badging", str(apk)], text=True)
    if f"package: name='dev.dkurocl.torrent' versionCode='{code}' versionName='{version}'" not in badging:
        raise ValueError("Unexpected package or version")
    if "native-code: 'arm64-v8a'" not in badging:
        raise ValueError("Unexpected APK architecture")
    subprocess.run(["zipalign", "-c", "-P", "16", "4", apk], check=True)


def restore(spec, unsigned, output):
    if digest(unsigned) != spec["unsigned_sha256"]:
        raise ValueError("The unsigned APK differs from the signed build")
    shutil.copyfile(unsigned, output)
    block = base64.b64decode(spec["signing_block"], validate=True)
    patch_v2_sig((spec["offset"], block), str(output))
    if digest(output) != spec["signed_sha256"]:
        raise ValueError("Could not reproduce the signed APK")
    verify(output, spec["version"], spec["version_code"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    record = commands.add_parser("record")
    record.add_argument("unsigned", type=Path)
    record.add_argument("signed", type=Path)
    record.add_argument("run", type=int)
    record.add_argument("source")
    record.add_argument("version")
    record.add_argument("code", type=int)
    apply = commands.add_parser("apply")
    apply.add_argument("unsigned", type=Path)
    apply.add_argument("output", type=Path)
    args = parser.parse_args()
    if args.command == "apply":
        restore(json.loads(manifest.read_text()), args.unsigned, args.output)
        return
    if not re.fullmatch(r"[a-f0-9]{40}", args.source) or not re.fullmatch(r"\d+\.\d+\.\d+", args.version):
        parser.error("Expected a source commit and a numeric release version")
    verify(args.signed, args.version, args.code)
    offset, block = extract_v2_sig(str(args.signed))
    spec = dict(run=args.run, source=args.source, version=args.version, version_code=args.code,
                unsigned_sha256=digest(args.unsigned), signed_sha256=digest(args.signed),
                offset=offset, signing_block=base64.b64encode(block).decode())
    import tempfile
    with tempfile.TemporaryDirectory() as directory:
        restore(spec, args.unsigned, Path(directory) / "check.apk")
    manifest.write_text(json.dumps(spec, indent=2) + "\n")


if __name__ == "__main__":
    main()
