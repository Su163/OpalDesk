# Standalone OpalCast window diagnostics

A Mac window drag scales the existing picture locally. The receiver sends one
settled canvas size after the drag ends, not each AppKit layout pass. The host
resizes the same VirtualDisplay and swaps its encoder surface when necessary;
a codec, frame-rate or bit-rate change alone does not resize Android. A size
or density change can still make Android recreate an Activity that does not
handle that configuration change. This is distinct from terminating the app
process or tearing down its OpalCast session.

To diagnose a resize or reload, record the action in the Mac log and gather an
OpalDesk host report from the same reproduction. Do not infer a force-stop from
a new VIDEO_CONFIG or a changed layout. Compare these markers:

- Mac: `Standalone geometry`, `Standalone authenticated`, and
  `Standalone first sample` show the requested pixels/DPI and local connection
  timing. A received audio configuration does not establish video readiness.
- Host: `OPALDESK_STANDALONE_TASK_READY` identifies task and display at launch.
  `OPALDESK_STANDALONE_GEOMETRY` shows requested versus applied pixels/DPI on
  the same display; the debounced `standalone_resize` task sample shows Android's
  configuration if the platform reports it. A matching task ID does not prove
  that its Activity or process was never recreated.
- `OPALDESK_REMOTE_VIDEO_FIRST_FRAME` and `OPALDESK_ENCODER_FIRST_FRAME_TIMEOUT`
  identify the encoder phase; `OPALDESK_STANDALONE_HANDOFF_TIMEOUT` means the
  old host display did not finish cleanup in the bounded handoff interval.

On an authorized phone, reproduce one slow drag with pauses, one aspect preset
change, and one explicit reload. Confirm tap coordinates after each settled
resize. Compare Auto with an explicit DPI and fixed compatibility resolution
without changing other apps' or the phone's settings. For a suspected process
restart, look for Android process/task lifecycle evidence rather than relying
on Mac frames or the task configuration sample alone.
