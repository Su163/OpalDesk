# Per-app touch controls (Input Lab beta)

In **Input Lab → Physical gamepad → Per-app touch points**, select an app and
Android user/profile. Set normalized positions with the grid, choose tap or
hold for a button, and optionally place a left/right stick zone. Save, enable
the per-app profile, and use the selected physical controller on a local or
wired desktop. Focus the intended app and hold **LB + RB**, then explicitly
choose that window. Holding the chord again or using the on-screen unlock
returns to ordinary behavior. The diagnostic view only observes controller
input; it never dispatches a touch. The grid is a coordinate guide, not a
capture of the app.

When locked to a mapped app, one stick and one button can share a native
touch sequence. Other buttons aren’t queued. Native mouse or touch takes over
normally and ends the mapping lock. A toolbar choice, focus change, profile
edit, resize, disconnect, or foreground/renderer lease loss ends the mapped
gesture instead of transferring it to a different window. Normal pointer and
other mapping modes are unchanged outside the lock. App touch mode does
not relay over Cast and does not add macros or automated inputs.
