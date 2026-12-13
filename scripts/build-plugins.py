#!/usr/bin/env python3
"""Build official plugin artifacts locally; review and commit plugins/dist as a unit."""
import argparse
import base64
import hashlib
import json
import os
import re
from pathlib import Path
import runpy
import shutil
import struct
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
# A repository descriptor registers build tasks, not new runtime privileges.
POLICY = runpy.run_path(str(ROOT / "scripts/plugin-policy.py"))["POLICY"]
HOST_IDS = tuple(POLICY)


def discover_specs(root):
    specs = {}
    checks = {}
    for path in sorted(root.glob("*/plugin.json")):
        data = json.loads(path.read_text())
        identity = data["id"]
        if identity != path.parent.name or identity not in HOST_IDS or identity in specs:
            raise ValueError(f"Unknown or duplicate host-approved plugin: {identity}")
        trusted = POLICY[identity]
        if data["hostApi"] != trusted["hostApi"]:
            raise ValueError(f"{identity}: unsupported Host API")
        task, abi, native, limit = (data[k] for k in ("stageTask", "abi", "native", "maxDownloadBytes"))
        expected = (trusted["abi"], trusted["native"], trusted["maxDownloadBytes"])
        projection = trusted.get("connector") is not None
        expected_task = {"carplay": ":carplay-lab:dexCarPlayLab", "iccoa": ":iccoa-lab:dexIccoaLab"}.get(identity)
        valid_task = task == expected_task if projection else re.fullmatch(r"stage[A-Za-z0-9]+PluginPayload", task)
        if (abi, native, limit) != expected or not valid_task or data.get("localOnly", False) != trusted["localOnly"]:
            raise ValueError(f"{identity}: descriptor conflicts with host package policy")
        verify = data.get("verifyTasks", [])
        if not isinstance(verify, list) or len(verify) > 8 or not all(isinstance(v, str) and re.fullmatch(r"test[A-Za-z0-9]+", v) for v in verify):
            raise ValueError(f"{identity}: invalid verification task")
        if identity == "moonlight" and "testGameStreamEnetNative" not in verify:
            raise ValueError("Moonlight native verification is mandatory")
        specs[identity] = (task, abi, native, limit)
        checks[identity] = verify
    if set(specs) != set(HOST_IDS):
        raise ValueError("Missing host-approved plugin descriptor")
    return ({p: specs[p] for p in HOST_IDS}, checks)


SPECS, VERIFY_TASKS = discover_specs(ROOT / "plugins")
DIST = ROOT / "plugins/dist"
VERIFY = runpy.run_path(str(ROOT / "scripts/verify-official-plugin-artifacts.py"))["package"]
PARSE_VERSION = runpy.run_path(str(ROOT / "scripts/package-official-plugin.py"))["version_code"]
MAX_VERSION = 999999999


def run(*args, **kwargs):
    return subprocess.run(args, cwd=ROOT, check=True, **kwargs)


def path_for(root, identity):
    return root / identity / f"opaldesk-{identity}.oplugin"


def sidecar(path):
    return path.with_name(path.name + ".manifest")


def inspect(path, identity, public_key):
    if path.stat().st_size > SPECS[identity][3] or sidecar(path).stat().st_size > 2048:
        raise ValueError(f"{identity}: artifact exceeds download limit")
    VERIFY(path, identity, public_key)
    raw = path.read_bytes()
    header = sidecar(path).read_bytes()
    version = struct.unpack_from(">q", raw, 5 + raw[4])[0]
    if not 1 <= version <= 999999999:
        raise ValueError(f"{identity}: invalid version")
    return version, hashlib.sha256(raw[len(header):]).hexdigest()


def fetch_asset(url, target, limit):
    result = subprocess.run(["curl", "--fail", "--silent", "--show-error", "--location", "--max-redirs", "5",
                             "--proto", "=https", "--proto-redir", "=https", "--connect-timeout", "15", "--max-time", "120",
                             "--max-filesize", str(limit), "--output", str(target), "--write-out", "%{http_code}", url],
                            cwd=ROOT, capture_output=True, text=True)
    if result.returncode == 22 and result.stdout == "404":
        target.unlink(missing_ok=True)
        return False
    if result.returncode != 0:
        raise ValueError(f"Cannot verify published plugin baseline (curl {result.returncode}, HTTP {result.stdout or 'unknown'}). "
                         "Check network or supply a verified --baseline-dir; no version was changed.")
    if result.stdout != "200":
        raise ValueError(f"Unexpected response from official plugin channel: {result.stdout}")
    return True


def github_baseline(identity, existing):
    # Pin both assets to one main commit. The GitHub CLI provides an alternative
    # when raw.githubusercontent.com is unreachable on the build machine.
    ref = run("gh", "api", "repos/lengsukq/OpalDesk/commits/main", "--jq", ".sha", capture_output=True, text=True).stdout.strip()
    if not re.fullmatch(r"[a-f0-9]{40}", ref):
        raise ValueError("Cannot resolve official repository revision")
    endpoint = f"repos/lengsukq/OpalDesk/contents/plugins/dist/{identity}/{existing.name}"
    def read(suffix, target, limit):
        result = subprocess.run(["gh", "api", f"{endpoint}{suffix}?ref={ref}", "-H", "Accept: application/vnd.github.raw+json"],
                                cwd=ROOT, capture_output=True, timeout=120)
        if result.returncode != 0:
            if b"HTTP 404" in result.stderr:
                return False
            raise ValueError(f"Cannot fetch {identity} from official repository via gh")
        if not 0 < len(result.stdout) <= limit:
            raise ValueError(f"{identity}: invalid downloaded asset length")
        target.write_bytes(result.stdout)
        return True
    if read(".manifest", sidecar(existing), 2048):
        if not read("", existing, SPECS[identity][3]):
            raise ValueError(f"{identity}: published manifest has no matching package")
        return existing
    # Missing manifest does not permit silently masking a partially published package.
    if read("", existing, SPECS[identity][3]):
        raise ValueError(f"{identity}: repository package is missing manifest")
    if POLICY[identity].get("connector"):
        return None
    run("gh", "release", "download", f"plugins-{identity}", "--repo", "lengsukq/OpalDesk",
        "--pattern", existing.name, "--pattern", existing.name + ".manifest", "--dir", str(existing.parent))
    return existing


def download_baseline(identity, work, legacy_gh=False, github_cli=False):
    existing = path_for(work / "baseline", identity)
    existing.parent.mkdir(parents=True, exist_ok=True)
    repo = f"https://raw.githubusercontent.com/lengsukq/OpalDesk/main/plugins/dist/{identity}/{existing.name}"
    legacy = f"https://github.com/lengsukq/OpalDesk/releases/download/plugins-{identity}/{existing.name}"
    if github_cli:
        return github_baseline(identity, existing)
    if legacy_gh:
        # Explicit migration path only; check the repository index at the current main ref first.
        probe = subprocess.run(["gh", "api", "repos/lengsukq/OpalDesk/contents/plugins/dist?ref=main"],
                               cwd=ROOT, capture_output=True, text=True)
        if probe.returncode == 0:
            listing = json.loads(probe.stdout)
            if not isinstance(listing, list) or any(e.get("name") == identity for e in listing):
                raise ValueError(f"{identity}: repository channel already exists; use normal verified baseline")
        else:
            try:
                missing = json.loads(probe.stdout).get("status") == "404"
            except (ValueError, AttributeError):
                missing = False
            if not missing or "HTTP 404" not in probe.stderr:
                raise ValueError("Cannot confirm repository channel absence through GitHub API")
        run("gh", "release", "download", f"plugins-{identity}", "--repo", "lengsukq/OpalDesk",
            "--pattern", existing.name, "--pattern", existing.name + ".manifest", "--dir", str(existing.parent))
        return existing
    # Probe the repository manifest first. Only a missing manifest allows legacy fallback.
    if fetch_asset(repo + ".manifest", sidecar(existing), 2048):
        url = repo
    elif POLICY[identity].get("connector"):
        if fetch_asset(repo, existing, SPECS[identity][3]):
            raise ValueError(f"{identity}: repository package is missing manifest")
        return None
    else:
        url = legacy
    if url == legacy and not fetch_asset(legacy + ".manifest", sidecar(existing), 2048):
        raise ValueError(f"{identity}: no published signed version baseline")
    if not fetch_asset(url, existing, SPECS[identity][3]):
        raise ValueError(f"{identity}: published manifest has no matching package")
    return existing


def newest_baseline(local, remote):
    if remote is None:
        return local
    if local is None:
        return remote
    lv, ld = local[1]
    rv, rd = remote[1]
    if lv == rv and ld != rd:
        raise ValueError("Same plugin version has conflicting signed payloads; resolve before building")
    return local if lv >= rv else remote


def baseline(identity, work, public_key, supplied, legacy_gh=False, github_cli=False):
    existing = path_for(DIST, identity)
    local = (existing, inspect(existing, identity, public_key)) if existing.exists() or sidecar(existing).exists() else None
    # A stale local clone must not silently reuse an already published version.
    remote = path_for(supplied, identity) if supplied is not None else download_baseline(identity, work, legacy_gh, github_cli)
    if supplied is not None and POLICY[identity].get("connector") and not remote.exists() and not sidecar(remote).exists():
        remote = None
    return newest_baseline(local, (remote, inspect(remote, identity, public_key)) if remote is not None else None)


def payload_digest(dex, native):
    d = dex.read_bytes()
    n = native.read_bytes() if native else b""
    return hashlib.sha256(b"OPC2" + struct.pack(">II", len(d), len(n)) + d + n).hexdigest()


def version_name(code):
    return f"{code // 1000000}.{code // 1000 % 1000}.{code % 1000}"


def next_version(previous, old_digest, new_digest, requested=None, bump=None):
    if not 1 <= previous <= MAX_VERSION:
        raise ValueError("Invalid baseline plugin version")
    if requested is not None and bump is not None:
        raise ValueError("Choose either an explicit version or a bump")
    if requested is not None:
        candidate = requested
    elif bump == "major":
        candidate = (previous // 1000000 + 1) * 1000000
    elif bump == "minor":
        candidate = (previous // 1000 + 1) * 1000
    elif bump == "patch" or old_digest != new_digest:
        candidate = previous + 1
    else:
        candidate = previous
    if not previous <= candidate <= MAX_VERSION:
        raise ValueError("Plugin version downgrade or exhaustion")
    if candidate == previous and old_digest != new_digest:
        raise ValueError("Changed payload requires a higher version")
    return candidate


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("plugins", nargs="*", help="registered plugin IDs; omit to build all")
    parser.add_argument("--all", action="store_true", help="Build all supported plugins")
    parser.add_argument("--key", type=Path, default=os.environ.get("OPALDESK_PLUGIN_KEY_FILE"), help="External official EC PEM key path")
    parser.add_argument("--baseline-dir", type=Path, help="Optional previously verified release artifacts, same directory layout")
    parser.add_argument("--import-signed", type=Path, help="Verify already signed candidates and place them in the same repository distribution directory")
    versions = parser.add_mutually_exclusive_group()
    versions.add_argument("--version", type=PARSE_VERSION, help="Explicit MAJOR.MINOR.PATCH for a single selected plugin")
    versions.add_argument("--bump", choices=("major", "minor", "patch"), help="Force the selected plugin version increment")
    versions.add_argument("--status", action="store_true", help="Display verified current versions without building or signing")
    versions.add_argument("--migrate", action="store_true", help="Copy verified existing packages into plugins/dist without compiling, signing or changing versions")
    parser.add_argument("--legacy-gh", action="store_true", help="For initial migration only, use authenticated gh downloads after verifying repository channel absence")
    parser.add_argument("--github-cli", action="store_true", help="Read the current signed baseline through authenticated gh instead of Raw URLs")
    args = parser.parse_args()
    if args.all and args.plugins or any(p not in SPECS for p in args.plugins):
        parser.error("Choose registered plugin IDs or --all")
    selected = list(dict.fromkeys(args.plugins or SPECS))
    if (args.version is not None or args.bump is not None) and len(selected) != 1:
        parser.error("Explicit versions and bumps require exactly one plugin")
    if args.legacy_gh and (not args.migrate or args.baseline_dir is not None):
        parser.error("--legacy-gh requires --migrate and cannot be combined with --baseline-dir")
    if args.github_cli and (args.legacy_gh or args.baseline_dir is not None):
        parser.error("--github-cli cannot be combined with --legacy-gh or --baseline-dir")
    if args.import_signed and (args.status or args.migrate or args.version or args.bump):
        parser.error("--import-signed cannot be combined with version selection, status or migration")
    if not (args.status or args.migrate or args.import_signed) and args.key is None:
        parser.error("Supply --key or OPALDESK_PLUGIN_KEY_FILE")
    key = None if args.status or args.migrate or args.import_signed else Path(args.key).expanduser().resolve(strict=True)
    if key is not None and key.is_relative_to(ROOT):
        parser.error("Signing key must be outside the repository")
    baseline_dir = args.baseline_dir.resolve() if args.baseline_dir else None
    pinned = (ROOT / "plugins/official-public-key.txt").read_text().strip()
    if key is not None:
        actual = run("openssl", "pkey", "-in", str(key), "-pubout", "-outform", "DER", capture_output=True).stdout
        if base64.b64encode(actual).decode() != pinned:
            parser.error("Signing key does not match pinned official public key")
    with tempfile.TemporaryDirectory(prefix="opaldesk-plugins-") as tmp:
        work = Path(tmp)
        public_key = work / "public.pem"
        run("openssl", "pkey", "-pubin", "-inform", "DER", "-out", str(public_key), input=base64.b64decode(pinned, validate=True))
        previous = {p: baseline(p, work, public_key, baseline_dir, args.legacy_gh, args.github_cli) for p in selected}
        for identity, item in previous.items():
            if item is None:
                print(f"{identity}: no published baseline")
            else:
                _, (code, digest) = item
                print(f"{identity}: verified baseline {version_name(code)} ({code}), SHA-256 {digest}")
        if args.status:
            return
        if not args.migrate and not args.import_signed:
            tasks = [SPECS[p][0] if SPECS[p][0].startswith(":") else f":bridge:{SPECS[p][0]}" for p in selected]
            if "carplay" in selected:
                tasks += ["-PcarplayLab=true", ":helper:testDebugUnitTest"]
            if "iccoa" in selected:
                tasks += ["-PiccoaLab=true", ":iccoa-lab:test"]
            checks = list(dict.fromkeys(f":bridge:{task}" for p in selected for task in VERIFY_TASKS[p]))
            gradle = ["bash", "scripts/verify-android.sh"] if Path("/Volumes/Su-SSD/dependencies/gradle").is_dir() else ["./gradlew"]
            run(*gradle, "-PofficialPluginMode=official", ":bridge:test", *checks, *tasks)
        staged = {}
        for identity in selected:
            if args.import_signed:
                target = path_for(args.import_signed.resolve(), identity)
                code, digest = inspect(target, identity, public_key)
                header = sidecar(target).read_bytes()
                if struct.unpack_from(">i", header, 5 + header[4] + 8)[0] != POLICY[identity]["hostApi"]:
                    raise ValueError(f"{identity}: signed candidate has wrong API for this source")
                if previous[identity] is not None:
                    _, (old_code, old_digest) = previous[identity]
                    next_version(old_code, old_digest, digest, requested=code)
                staged[identity] = target
                continue
            if args.migrate:
                if previous[identity] is None:
                    raise ValueError(f"{identity}: no package to migrate")
                old, _ = previous[identity]
                target = path_for(work / "publish", identity)
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(old, target)
                shutil.copyfile(sidecar(old), sidecar(target))
                staged[identity] = target
                continue
            _, abi, native_name, _ = SPECS[identity]
            source = ROOT / "bridge/build/plugins" / identity
            projection = POLICY[identity].get("connector") is not None
            dex = ROOT / "plugins" / identity / "build/lab/dex/classes.dex" if projection else source / "plugin.dex"
            native = source / native_name if native_name else None
            new_digest = payload_digest(dex, native)
            if previous[identity] is None:
                descriptor = json.loads((ROOT / "plugins" / identity / "plugin.json").read_text())
                version = 0
                code = args.version or PARSE_VERSION(descriptor["version"])
            else:
                old, (version, digest) = previous[identity]
                code = next_version(version, digest, new_digest, args.version, args.bump)
            target = path_for(work / "publish", identity)
            target.parent.mkdir(parents=True, exist_ok=True)
            if code == version:
                shutil.copyfile(old, target)
                shutil.copyfile(sidecar(old), sidecar(target))
                print(f"{identity}: unchanged ({version_name(code)})")
            else:
                extra = ["--native", str(native)] if native else []
                if projection:
                    extra += [f"--experimental-{identity}"]
                run(sys.executable, "scripts/package-official-plugin.py", "--id", identity, "--abi", abi,
                    "--version", str(code), "--dex", str(dex), *extra, "--key", str(key), "--output", str(target))
            if inspect(target, identity, public_key) != (code, new_digest):
                raise ValueError(f"{identity}: staged artifact mismatch")
            staged[identity] = target
        entries = []
        for identity in SPECS:
            target = staged.get(identity, path_for(DIST, identity))
            if target.exists() or sidecar(target).exists():
                code, digest = inspect(target, identity, public_key)
                header = sidecar(target).read_bytes()
                signed_api = struct.unpack_from(">i", header, 5 + header[4] + 8)[0]
                entries.append(dict(id=identity, version=version_name(code), versionCode=code,
                                    hostApi=signed_api, abi=SPECS[identity][1], payloadSha256=digest,
                                    path=f"{identity}/{target.name}", manifest=f"{identity}/{target.name}.manifest"))
        # Commit both files and registry together; never publish a partially built set.
        for identity, target in staged.items():
            dest = path_for(DIST, identity)
            dest.parent.mkdir(parents=True, exist_ok=True)
            for src, dst in ((target, dest), (sidecar(target), sidecar(dest))):
                if dst.exists() and dst.read_bytes() == src.read_bytes():
                    continue
                with tempfile.NamedTemporaryFile(dir=dst.parent, delete=False) as f:
                    pending = Path(f.name)
                    try:
                        f.write(src.read_bytes())
                        f.close()
                        os.replace(pending, dst)
                    finally:
                        pending.unlink(missing_ok=True)
        registry = DIST / "registry.json"
        contents = json.dumps({"schema": 1, "plugins": entries}, indent=2) + "\n"
        with tempfile.NamedTemporaryFile(dir=DIST, mode="w", delete=False) as f:
            pending = Path(f.name)
            try:
                f.write(contents)
                f.close()
                os.replace(pending, registry)
            finally:
                pending.unlink(missing_ok=True)
    print("Verified local artifacts: plugins/dist. Review and commit this directory together; nothing pushed.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        print(f"Plugin build stopped: {error}", file=sys.stderr)
        sys.exit(1)
