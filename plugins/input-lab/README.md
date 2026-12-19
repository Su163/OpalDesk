# Input Lab / 输入实验室

Beta-only, host-verified data companion. This separate artifact uses the existing
official EC release identity but is **not** an executable OPLUGIN or part of the
executable plugin catalog. Import a signed `.opinput` from the Input Lab panel.
No public beta asset is implied by this source manifest. When publishing,
include the signed data artifact in the beta release's inputs; never distribute
an official private key or add this artifact to the stable feed.

Build locally using the existing official signing key:
`python3 scripts/package-input-lab.py --key /path/to/official.pem --layout classic --output opaldesk-input-lab-v1.opinput`

OPIL bytes 0–9 are magic "OPIL", schema 1, beta channel 1, required Input Lab Host
API 1, capability bit mask (1 physical / 2 advanced / 4 remote / 8 virtual),
and the default virtual controller layout (0 modern / 1 classic), then unsigned release revision 1–255. The
  highest installed signed revision remains the minimum after uninstall. The remaining
bytes are the DER ECDSA SHA-256 signature of that header. No arbitrary files,
classes, URL, input commands or permission grants are included. The preset is
used only before the user saves a controller layout preference.

Package validation is independent of UI. The installed artifact plus the host
and official plugin beta preferences are required before each feature may be
individually enabled. Clear the session state upon revocation; preserve mappings,
per-app exceptions, device selection and layout overrides. Ordinary keyboard
and mouse input and existing right-click passthrough remain unchanged. The
advanced action lease only governs new local physical-key/mouse bindings for
launch app and media mute, not the actions explicitly mapped to an admitted
handheld controller. Cast players still require a separate invitation and
explicit Host approval; the Host round lease additionally requires a verified
pack and regular Host-side state. Timeout is bounded, and no feature negotiates
over Cast when no Host round is active.

## Online Beta installation

The independent catalog lives in the **Su163** fork, in
`plugin-beta:plugins/input-lab-beta/` (not `plugins/dist-beta/registry.json`).
For an existing signed package, prepare:

```sh
python3 scripts/package-input-lab-catalog.py \
  --pack opaldesk-input-lab-v1.opinput --output catalog.opim
```

Provide `OPALDESK_PLUGIN_KEY_FILE` or pass `--key` to select the existing
official key. The script verifies the exact OPIL input before generating
catalog metadata. An already published signed Input Lab revision, such as
the R4 revision 1 package, may be reused **byte-for-byte**. Never re-sign
or regenerate a revision already published: even signing identical data
changes the complete package hash. For a new package use
`package-input-lab.py --version <higher-revision>` and a matching filename.

For an authorized release, add the revision-specific payload to that
catalog directory before or in the same beta branch commit as `catalog.opim`;
keep older revisions available for any in-flight reads. Verify the files
anonymously before advertising online installation or shipping a build
that depends on it. The release can still carry the same standalone
`.opinput` for SAF import. This workflow does not change OPB1, the stable
catalog, or official APK deployment.

OPIM is a compact binary descriptor: `OPIM`, schema 1, beta track 1, required
Host API, revision, byte count (the last five fields are unsigned single
bytes), then the complete OPIL's 32-byte SHA-256 and DER ECDSA SHA-256 signature
of those 41 bytes. The Host only fetches this exact catalog or a derived
versioned filename through the selected trusted download route. Missing,
stale, malformed or incompatible metadata does not provide an online
install and never falls back to Stable; SAF remains available. The signed
metadata is rechecked before and after download. A different revision under
the same filename cannot overwrite an existing verified installation.
