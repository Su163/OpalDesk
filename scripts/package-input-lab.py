#!/usr/bin/env python3
"""Emit an official signed beta Input Lab policy; never package code."""
import argparse
import base64
import os
from pathlib import Path
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--key", type=Path, default=os.getenv("OPALDESK_PLUGIN_KEY_FILE"),
                        help="existing official EC PEM signing key")
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--layout", choices=("modern", "classic"), default="modern")
    parser.add_argument("--version", type=int, choices=range(1, 256), default=1)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    if not args.key or args.key.resolve().is_relative_to(root):
        parser.error("supply the existing official key outside the repository")
    anchor = (root / "plugins/official-public-key.txt").read_text().strip()
    public = subprocess.run(["openssl", "pkey", "-in", str(args.key), "-pubout", "-outform", "DER"],
                            capture_output=True, check=True).stdout
    if base64.b64encode(public).decode("ascii") != anchor:
        parser.error("key does not match the pinned official plugin identity")
    if args.output.exists() or args.output.resolve() == args.key.resolve():
        parser.error("output must be a new file")
    header = b"OPIL" + bytes((1, 1, 1, 15, int(args.layout == "classic"), args.version))  # schema, beta track, Host API, capabilities
    signature = subprocess.run(
        ["openssl", "dgst", "-sha256", "-sign", str(args.key)], input=header, capture_output=True, check=True
    ).stdout
    if not 0 < len(signature) <= 118:
        raise ValueError("unexpected official EC signature length")
    with args.output.open("xb") as file:
        file.write(header + signature)


if __name__ == "__main__":
    main()
