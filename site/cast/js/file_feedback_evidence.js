const events = new Set(['drop_started','read_failed','session_lost','queued','overlay_open','overlay_closed',
  'native_open','native_closed','native_failed','no_route','drop_blocked','drop_disarmed']);
const budgets = new WeakMap();

// Only fixed event names; never include paths, filenames, device IDs or exception messages.
export function recordFileEvent(app, kind, now = Date.now()) {
  if (!app?.diagnostics?.log || !events.has(kind)) return;
  let b = budgets.get(app);
  if (!b || now < b.start || now-b.start >= 30_000) {
    b={start:now,used:0,seen:new Map()}; budgets.set(app,b);
  }
  if (b.used >= 12 || now-(b.seen.get(kind) ?? -Infinity) < 1000) return;
  b.used++; b.seen.set(kind,now);
  app.diagnostics.log('I','FileWorkspace','phase='+kind);
}
