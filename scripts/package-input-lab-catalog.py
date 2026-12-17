#!/usr/bin/env python3
"""Build the signed OPIM metadata for an existing, unmodified official OPIL package."""
import argparse
import base64
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--key", type=Path, default=os.environ.get("OPALDESK_PLUGIN_KEY_FILE"))
    parser.add_argument("--pack", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    if not args.key or args.key.resolve().is_relative_to(root):
        parser.error("supply the official plugin key outside the repository")
    if args.output.exists() or args.output.resolve() in {args.pack.resolve(), args.key.resolve()}:
        parser.error("output must be a new file")
    pinned = base64.b64decode((root / "plugins/official-public-key.txt").read_text().strip(), validate=True)
    public = subprocess.run(["openssl", "pkey", "-in", str(args.key), "-pubout", "-outform", "DER"],
                            check=True, capture_output=True).stdout
    if public != pinned:
        parser.error("key does not match the pinned official plugin identity")
    with args.pack.open("rb") as target:
        pack = target.read(129)
    if (not 10 < len(pack) <= 128 or pack[:7] != b"OPIL\x01\x01\x01"
            or not 1 <= pack[7] <= 15 or pack[8] not in (0, 1) or pack[9] == 0):
        parser.error("not a supported beta OPIL policy")
    if args.pack.name != f"opaldesk-input-lab-v{pack[9]}.opinput":
        parser.error("pack filename must contain the authenticated revision")
    with tempfile.TemporaryDirectory(prefix="input-lab-catalog-") as temp:
        key = Path(temp) / "trusted.der"
        sig = Path(temp) / "pack.sig"
        key.write_bytes(pinned)
        sig.write_bytes(pack[10:])
        subprocess.run(["openssl", "dgst", "-sha256", "-verify", str(key), "-keyform", "DER",
                        "-signature", str(sig)], input=pack[:10], check=True)
    header = b"OPIM" + bytes((1, 1, 1, pack[9], len(pack))) + hashlib.sha256(pack).digest()
    signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(args.key)],
                               input=header, check=True, capture_output=True).stdout
    if not 41 < len(header) + len(signature) <= 164:
        raise ValueError("invalid catalog signature length")
    with args.output.open("xb") as output:
        output.write(header + signature)


if __name__ == "__main__":
    main()
