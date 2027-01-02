const FILE_DRAG_TYPE = 'Files';
export const FILE_DRAG_IDLE_TIMEOUT_MS = 2000;

function hasFiles(transfer) {
  return Boolean(transfer && (
    Array.from(transfer.types || []).includes(FILE_DRAG_TYPE) || transfer.files?.length > 0
  ));
}

// The visual hint and the drop handler share one owner. Native drags can end
// outside the browser without a dragleave/drop, so the hint has a bounded lifetime.
export function attachStageFileDrop(controller, add) {
  const target = controller.fileDropSurface;
  const overlay = controller.fileDropOverlay;
  if (!target || !controller.onFileDrop) return null;

  let active = false;
  let idleTimer = null;
  function clear() {
    active = false;
    clearTimeout(idleTimer);
    idleTimer = null;
    if (overlay) overlay.hidden = true;
  }

  const canSend = () => controller.enabled && !controller.isInputBlocked();
  function hover(event) {
    if (!hasFiles(event.dataTransfer)) {
      clear();
      return;
    }
    event.preventDefault();
    if (!canSend()) {
      event.dataTransfer.dropEffect = 'none';
      clear();
      return;
    }
    event.dataTransfer.dropEffect = 'copy';
    active = true;
    if (overlay) overlay.hidden = false;
    clearTimeout(idleTimer);
    idleTimer = setTimeout(clear, FILE_DRAG_IDLE_TIMEOUT_MS);
  }
  function leave(event) {
    if (event.relatedTarget?.nodeType && target.contains(event.relatedTarget)) return;
    clear();
  }
  function drop(event) {
    const allowed = canSend();
    const accepted = active && allowed;
    // Disarm before transferring: a duplicate drop must not send a second copy.
    clear();
    if (!hasFiles(event.dataTransfer)) return;
    event.preventDefault();
    if (!accepted) { controller.onFileDropState?.(allowed ? 'drop_disarmed' : 'drop_blocked'); return; }
    const files = Array.from(event.dataTransfer.files || []);
    if (files.length > 0) controller.onFileDrop(files);
  }
  function cancelWithEscape(event) {
    if (!active || event.key !== 'Escape') return;
    clear();
    event.preventDefault();
    event.stopImmediatePropagation();
  }

  add(target, 'dragenter', hover);
  add(target, 'dragover', hover);
  add(target, 'dragleave', leave);
  add(target, 'drop', drop);
  const doc = target.ownerDocument;
  const host = doc?.defaultView;
  add(host, 'keydown', cancelWithEscape, { capture: true });
  for (const type of ['dragend', 'drop', 'blur', 'pagehide', 'pointerdown']) {
    add(host, type, clear);
  }
  add(doc, 'visibilitychange', () => { if (doc.hidden) clear(); });
  return clear;
}
