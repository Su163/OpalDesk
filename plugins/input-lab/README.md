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
