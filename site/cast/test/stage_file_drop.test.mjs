import test from 'node:test';
import assert from 'node:assert/strict';
import { OpalInputController } from '../js/input_mapper.js';
import { FILE_DRAG_IDLE_TIMEOUT_MS } from '../js/stage_file_drop.js';

const snapshot = new File(['test'], 'test.txt');
const hoverFiles = () => ({ types: ['Files'], files: [], dropEffect: 'none' });
const droppedFiles = () => ({ types: ['Files'], files: [snapshot], dropEffect: 'none' });

function event(target, type, properties = {}) {
  const e = Object.assign(new Event(type, { cancelable: true, bubbles: true }), properties);
  target.dispatchEvent(e);
  return e;
}

function fixture(t) {
  const host = new EventTarget();
  const doc = new EventTarget();
  doc.defaultView = host;
  doc.hidden = false;
  const canvas = new EventTarget();
  canvas.nodeType = 1;
  const surface = new EventTarget();
  surface.ownerDocument = doc;
  surface.contains = (node) => node === canvas || node === surface;
  const overlay = { hidden: true };
  const uploads = [];
  let modalOpen = false;
  const controller = new OpalInputController(canvas, null, {
    fileDropSurface: surface, fileDropOverlay: overlay,
    onFileDrop: (files) => uploads.push(files),
    virtualKeyboardDevice: false,
    isInputBlocked: () => modalOpen,
  });
  controller.attach();
  controller.setEnabled(true);
  t.after(() => controller.detach());
  const begin = () => {
    const transfer = hoverFiles();
    const e = event(surface, 'dragenter', { dataTransfer: transfer });
    assert.equal(e.defaultPrevented, true);
    assert.equal(transfer.dropEffect, 'copy');
    assert.equal(overlay.hidden, false);
  };
  const drop = (transfer = droppedFiles()) => event(surface, 'drop', { dataTransfer: transfer });
  return {
    host, doc, canvas, surface, overlay, uploads, controller, begin, drop,
    setModal: (open) => { modalOpen = open; },
  };
}

test('one stage owner keeps file hover across children and uploads once on release', (t) => {
  const f = fixture(t);
  f.begin();
  event(f.surface, 'dragleave', { relatedTarget: f.canvas });
  assert.equal(f.overlay.hidden, false);
  const transfer = hoverFiles();
  assert.equal(event(f.surface, 'dragover', { dataTransfer: transfer }).defaultPrevented, true);
  assert.equal(transfer.dropEffect, 'copy');
  assert.equal(f.drop().defaultPrevented, true);
  assert.equal(f.overlay.hidden, true);
  assert.deepEqual(f.uploads, [[snapshot]]);
  f.drop();
  assert.deepEqual(f.uploads, [[snapshot]]);
  f.begin();
  f.drop();
  assert.deepEqual(f.uploads, [[snapshot], [snapshot]]);
});

test('stage does not capture text drags, external file picker drops, or blocked input', (t) => {
  const f = fixture(t);
  const text = { types: ['text/plain'], files: [], dropEffect: 'none' };
  assert.equal(event(f.surface, 'dragenter', { dataTransfer: text }).defaultPrevented, false);
  assert.equal(event(f.surface, 'dragover', { dataTransfer: text }).defaultPrevented, false);
  assert.equal(f.drop(text).defaultPrevented, false);
  assert.equal(event(f.host, 'drop', { dataTransfer: droppedFiles() }).defaultPrevented, false);
  assert.equal(f.overlay.hidden, true);

  f.setModal(true);
  const blocked = hoverFiles();
  assert.equal(event(f.surface, 'dragover', { dataTransfer: blocked }).defaultPrevented, true);
  assert.equal(blocked.dropEffect, 'none');
  assert.equal(f.overlay.hidden, true);
  assert.equal(f.drop().defaultPrevented, true);
  f.setModal(false);
  f.begin();
  f.setModal(true);
  f.drop();
  assert.equal(f.overlay.hidden, true);
  assert.deepEqual(f.uploads, []);
});

test('canceled and abandoned drags disarm upload; normal pointer and Escape remain available', (t) => {
  const f = fixture(t);
  const cancel = [
    () => event(f.surface, 'dragleave', { relatedTarget: null }),
    () => event(f.host, 'dragend'),
    () => event(f.host, 'blur'),
    () => event(f.host, 'pagehide'),
    () => event(f.host, 'drop'),
    () => { assert.equal(event(f.host, 'pointerdown').defaultPrevented, false); },
    () => { assert.equal(event(f.host, 'keydown', { key: 'Escape' }).defaultPrevented, true); },
    () => { f.doc.hidden = true; event(f.doc, 'visibilitychange'); f.doc.hidden = false; },
  ];
  for (const action of cancel) {
    f.begin();
    action();
    assert.equal(f.overlay.hidden, true);
    f.drop(); // A stale drop cannot send after cancellation.
    assert.deepEqual(f.uploads, []);
  }
  assert.equal(event(f.host, 'keydown', { key: 'Escape' }).defaultPrevented, false);
});

test('watchdog clears a missing dragleave but renews with real dragover', (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const f = fixture(t);
  f.begin();
  t.mock.timers.tick(FILE_DRAG_IDLE_TIMEOUT_MS - 1);
  assert.equal(f.overlay.hidden, false);
  event(f.surface, 'dragover', { dataTransfer: hoverFiles() });
  t.mock.timers.tick(FILE_DRAG_IDLE_TIMEOUT_MS - 1);
  assert.equal(f.overlay.hidden, false);
  t.mock.timers.tick(1);
  assert.equal(f.overlay.hidden, true);
  f.drop();
  assert.deepEqual(f.uploads, []);
});

test('connection teardown and detach clear the hint and discard stale releases', (t) => {
  const f = fixture(t);
  f.begin();
  f.controller.setEnabled(false);
  assert.equal(f.overlay.hidden, true);
  f.controller.setEnabled(true);
  f.drop();
  assert.deepEqual(f.uploads, []);
  f.begin();
  f.controller.detach();
  assert.equal(f.overlay.hidden, true);
  assert.equal(f.drop().defaultPrevented, false);
  assert.deepEqual(f.uploads, []);
  f.controller.attach();
  f.begin();
  f.drop();
  assert.deepEqual(f.uploads, [[snapshot]]);
});
