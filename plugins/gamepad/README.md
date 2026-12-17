# Gamepad Mapping (experimental)

An optional, host-bundled Android feature. It is not a downloadable daemon plugin:
Android's foreground input dispatch needs a Helper-side capability, which the
daemon plugin runtime does not currently expose. The mapping model is kept in
this module; the Helper validates the foreground desktop owner and translates a
bounded set of pointer and keyboard actions. No system-wide capture is used.

Open **OpalDesk → Extension Center → Plugins → Gamepad Mapping → Configure**.
Pair the controller in Android or plug it in over USB, choose it, and enable
mapping. Play with the preview before opening a local or wired desktop. The
default View/Select button pauses/resumes mapping; leave it mapped if you want
to switch to game input quickly. Wireless Cast and simultaneous controllers
are not supported in this revision. The physical mouse and the Moonlight
plugin keep their existing bindings.

Validation checklist: check joystick drift, sustained pointer velocity, light
deflection, both sticks swapped, native right-click menu, drag with concurrent
keyboard, loss of focus, unpairing while holding a click, and USB/Bluetooth
configurations across all three modes. Verify native Android event delivery on
a real controller before promoting the experimental feature.

Hold **LB + RB** to choose an already open window. These buttons are reserved
while mapping is active. Use the controller's direction buttons and A/B or
tap the list. Hold LB + RB again, or tap Unlock, to leave the group of inputs
without closing the app. Inputs while locked use the original render
authorization and exact task, display and surface. Workspace shortcuts,
muting and opening another app never run while a window is locked.

Split/view/launch mappings share the Android Host's action catalog with the
keyboard and mouse mapper. Quick launch selects a launchable app in the
primary profile only; it cannot launch a URI or command. Key/mouse custom
remaps are temporarily bypassed while a controller is actively bound to this
desktop session and resume on pause, focus loss, disconnect, or session end.
Raw keyboard/mouse input is not disabled. New media/launch rules are local
only; older mappings retain their identifiers and Cast behavior.
