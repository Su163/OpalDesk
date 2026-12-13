import hashlib
import json
import shutil
import runpy
import struct
import tempfile
from unittest.mock import patch
from subprocess import CompletedProcess
from pathlib import Path

module = runpy.run_path(str(Path(__file__).with_name("build-plugins.py")))
policy = runpy.run_path(str(Path(__file__).with_name("plugin-policy.py")))
rows = list(policy["POLICY"].values())
assert set(module["HOST_IDS"]) == {"moonlight", "ipv6", "carplay", "iccoa"}
for invalid in (rows + [rows[0]], [dict(r, localOnly=False) for r in rows]):
    try:
        policy["load_policy"](invalid)
        raise AssertionError("Duplicate IDs or publishing experimental CarPlay must be rejected")
    except ValueError:
        pass
next_version = module["next_version"]
assert next_version(1000000, "same", "same") == 1000000
assert next_version(1000999, "old", "new") == 1001000
assert module["version_name"](1001000) == "1.1.0"
assert next_version(1002003, "old", "new", bump="major") == 2000000
assert next_version(1002003, "old", "new", bump="minor") == 1003000
assert next_version(1002003, "same", "same", bump="patch") == 1002004
assert next_version(1002003, "old", "new", requested=2000000) == 2000000
assert next_version(1002003, "same", "same", requested=1002003) == 1002003
assert module["PARSE_VERSION"]("2.10.3") == 2010003
for kwargs in ({"requested": 1002002}, {"requested": 1002003}, {"requested": 1000000000},
               {"requested": 2000000, "bump": "patch"}):
    try:
        next_version(1002003, "old", "new", **kwargs)
        raise AssertionError("Expected invalid requested version to fail")
    except ValueError:
        pass
newest = module["newest_baseline"]
local = (Path("local"), (1000000, "a"))
remote = (Path("remote"), (1000001, "b"))
assert newest(local, remote) == remote
assert newest(remote, local) == remote
assert newest(None, remote) == remote
assert newest(local, None) == local
assert newest(None, None) is None
assert newest(local, (Path("remote"), (1000000, "a"))) == local
try:
    newest(local, (Path("remote"), (1000000, "b")))
    raise AssertionError("Expected same-version digest collision to fail")
except ValueError:
    pass
try:
    next_version(999999999, "old", "new")
    raise AssertionError("Expected exhausted version to fail")
except ValueError:
    pass
with tempfile.TemporaryDirectory() as tmp:
    dex = Path(tmp) / "plugin.dex"
    native = Path(tmp) / "plugin.so"
    dex.write_bytes(b"dex")
    native.write_bytes(b"elf")
    for lib in (None, native):
        n = lib.read_bytes() if lib else b""
        expected = hashlib.sha256(b"OPC2" + struct.pack(">II", 3, len(n)) + b"dex" + n).hexdigest()
        assert module["payload_digest"](dex, lib) == expected
    asset = Path(tmp) / "asset"
    for exit_code, status, expected in ((0, "200", True), (22, "404", False), (56, "000", None), (22, "403", None), (0, "302", None)):
        with patch("subprocess.run", return_value=CompletedProcess([], exit_code, status, "")):
            if expected is None:
                try:
                    module["fetch_asset"]("https://example.invalid", asset, 2048)
                    raise AssertionError("Unexpected network response must stop")
                except ValueError:
                    pass
            else:
                assert module["fetch_asset"]("https://example.invalid", asset, 2048) == expected
print("PASS: automatic/explicit version, semantic bumps, downgrade/collision rejection, newest verified baseline, payload digest")
print("PASS: only HTTP 404 permits fallback; network and other HTTP errors fail closed")
with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp)
    source = Path(__file__).resolve().parents[1] / "plugins"
    for identity in module["HOST_IDS"]:
        (root / identity).mkdir()
        shutil.copyfile(source / identity / "plugin.json", root / identity / "plugin.json")
    specs, checks = module["discover_specs"](root)
    assert set(specs) == set(module["HOST_IDS"])
    assert "testGameStreamEnetNative" in checks["moonlight"]
    (root / "unknown").mkdir()
    (root / "unknown" / "plugin.json").write_text(json.dumps({"id": "unknown"}))
    try:
        module["discover_specs"](root)
        raise AssertionError("Unknown host ID must be rejected")
    except ValueError:
        pass
print("PASS: directory build registration and host capability boundary")
