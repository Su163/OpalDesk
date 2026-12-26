# Display stability evidence (host)

This diagnostic is intended for the external-display input timeout and graphics
failure groups, including #7/#16 (ANR), #1T (renderer wait) and #5V (native
abort). Their sampled stacks do not prove a shared cause. In particular, an
idle sampled main thread or a system RenderThread abort is not evidence that
OpalDesk's surface handling caused the failure.

The next beta records the following host transitions without changing the
navigation, focus, rendering or input routing behavior:

- Activity and presentation lifecycle, window focus gain/loss, target display
  change/removal; these report Android callback observations, not actual input
  delivery or verified Android top-focus state.
- A TextureView's availability, first observed updated frame (once per
  attachment), destruction, and slow resize callbacks (at least 80 ms).
- The existing surface-binding worker's queued/begin/end stages, stale
  attachment, Binder call elapsed time and release/deferred-release stages.
  A positive attachment reply is just an assigned display ID, and successful
  detach is the Binder result; neither proves a frame has reached a panel.
- One coalesced main-queue callback posted after a real transition. A
  `MAIN_DISPATCH_DELAY` indicates an observed late callback; lack of that marker
  does not prove that the main thread remained responsive (e.g. process death).

In the Sentry event, `display_stability_transitions` contains up to 64
recent fixed-schema records. The same evidence is included in a manual log
report. `run` is a new random token per process, not a device identifier;
`t` is monotonic uptime in milliseconds within a boot. Use the log timestamp
and process token together when comparing recovered and current-process
records. `display` may denote the host display (TextureView/lifecycle) or the
assigned app VirtualDisplay (attachment reply), depending on `source`.
`wid` and `holder` identify local short-lived objects; `-1` is unavailable.
`elapsed` and `queue` are bounded milliseconds; `omitted` reports suppressed
records before the next sampled event. No input content, coordinates, user
labels, display names, or addresses are collected by this trace.

Separate fixed budgets for host and surface events prevent surface churn
from silencing all focus evidence. There are no per-frame logs, continuous
probes, or main-thread disk/network calls. Evidence is persisted using the
existing bounded asynchronous log store, sharing its existing UTF-8 disk
cap and explicit-clear generation. Disk writes not completed before an
abrupt process death, and automatic events emitted before startup log
recovery completes, may lack historical evidence. In the latter case
`stability_startup_log_read_finished=false` explicitly identifies the
uncompleted startup read. No extra event is generated or submitted; the
existing Sentry enablement and log-feedback scope apply.

## Device validation procedure

Use a separate test session and keep the same signed host APK, display mode,
receiver, and refresh rate for each comparison.

1. Record a baseline: launch the normal local desktop, open two apps, switch
   focus several times, enter/exit a text field, and close both apps.
2. On an actual wired external display, repeat the sequence above, including
   activity/presentation mode transitions if supported. Alternate focus
   between phone and external display; repeat with a physical mouse and
   keyboard. Verify the intended current screen receives input.
3. Resize a live window, rotate an app when supported, change a workspace
   preset, minimize/restore and close a window; repeat connect/disconnect
   cycles and trigger ordinary system app switching. Keep the existing
   configured frame rate and do not change debug settings or disable
   platform safeguards merely to force a failure.
4. If a timeout or native abort is observed, reopen the app and submit a report
   promptly. Inspect the automatic exception's OS reason and native/main/
   RenderThread stack where provided; align the lifecycle transitions with
   the last return/pending stage. A missing after-marker is an observation,
   not proof that its operation caused the failure.
5. Confirm that the independent power/CAST_END/startup/crash retention and
   explicit-clear behavior still work. Do not treat emulator-only pressure
   tests as physical-display or OEM RenderThread validation.
