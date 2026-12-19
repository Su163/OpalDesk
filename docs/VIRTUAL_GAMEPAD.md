# Virtual gamepad (experimental)

This is intentionally separate from the physical gamepad mapping plugin and
Moonlight's single logical gamepad. A player is one independent Android HID
gamepad attached to a specific OpalDesk virtual display, never a keyboard or a
second alias for the same Android device. The target app decides whether
multiple gamepads are useful.

The signed Android Host starts a round on an already focused live window.
The daemon checks the current renderer generation, task identity, and the
display's unique ID, and rechecks them while the round is active. Opening a
device does not succeed unless Android reports the exact expected display
association and both game-controller and joystick sources. If it cannot prove
routing, it refuses that player and never injects fallback events. Losing the
focus/target/grant, closing the panel, losing trust, disconnecting, or missing
the heartbeat releases the device rather than keeping its buttons held.

Remote users need an existing permanently trusted TLS desktop or companion
connection, must explicitly request a slot, and need a fresh, individual host
approval for that connection. Wi-Fi and USB-tether TLS can qualify; ADB
transport, temporary pairing, app-catalog and standalone-app roles cannot.
The client never supplies the selected target, a peer identity, or arbitrary
keycodes. Up to four slots are permitted, subject to the underlying number of
available Cast/companion connections.

## v1 transport

Probe using the existing 8-byte ping challenge and flag `0x10` (distinct from UDP fence `0x40` and progress `0x20`). Require an
exact matching Pong nonce and flag. A legacy host's Pong lacks the flag.
During a host-activated round Cast control frame `0x36` takes `[1,1]` to
request and `[1,2]` to leave. The host responds `[1,status,slot]` where status
is 0 (closed), 1 (pending), 2 (granted), or 3 (rejected). Report frame `0x37`
is little-endian: positive i32 sequence, u16 button mask, two signed i16 X/Y
axis pairs, and two u8 triggers. First report must be neutral. Send fresh
ordered full state and heartbeat every 250 ms; disconnect/idle cutoff is
1,250 ms. Unknown flags on regular Cast input and old clients are unaffected.

Button mask low to high: A, B, X, Y, LB, RB, View, Menu, left-stick click,
right-stick click, up, right, down, left. Bits 14 and 15 are reserved.

The signed Android Helper supplies a positive per-round nonce after the
operation number on Binder transaction 126. Every local controller report,
approval and closure must match both the active renderer generation and this
nonce; queued packets from a retired control panel cannot affect a newer
round on the same renderer. The approval UI receives a sanitized label
followed by a stable short ID derived from the authenticated device identity.
