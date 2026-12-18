import { test } from 'node:test';
import assert from 'node:assert/strict';
import { standalonePreferenceSize } from '../js/standalone_events.js';
import { bindCastNativeTitlebar, castTitlebarMetrics, defaultFloatingToolbar, isNativePopout } from '../js/cast_native_titlebar.js';

test('native title metrics fail closed and require a system caption exclusion zone', () => {
  assert.deepEqual(castTitlebarMetrics({ height: 24, captionInset: 140 }), { height: 24, captionInset: 140 });
  for (const input of [null, {}, { height: 0, captionInset: 140 }, { height: 24, captionInset: 0 }]) {
    assert.equal(castTitlebarMetrics(input), null);
  }
});

test('only unset native preferences default to title controls; retain both explicit settings and Web', () => {
  assert.equal(defaultFloatingToolbar(null, false, false), true);
  assert.equal(defaultFloatingToolbar(null, true, false), false);
  assert.equal(defaultFloatingToolbar(null, false, true), false);
  assert.equal(defaultFloatingToolbar('0', false, false), false);
  assert.equal(defaultFloatingToolbar('1', true, true), true);
});

test('only native standalone app sessions use the dedicated popout caption', () => {
  const app = { sessionRole: 'standalone_app', desktop: { enabled: true } };
  assert.equal(isNativePopout(app), true);
  assert.equal(isNativePopout({ ...app, desktop: { enabled: false } }), false);
  assert.equal(isNativePopout({ ...app, sessionRole: 'desktop' }), false);
});

test('independent caption survives a main-window floating preference, DWM fallback and fullscreen', async t => {
  const properties = new Map();
  const classes = new Set();
  const stage = {
    hidden: false,
    classList: {
      add: name => classes.add(name),
      remove: name => classes.delete(name),
      toggle: (name, show) => show ? classes.add(name) : classes.delete(name),
    },
    style: { setProperty: (name, value) => properties.set(name, value) },
    querySelector: () => ({ addEventListener() {}, append() {} }),
  };
  const globals = { document: { getElementById: () => stage, createElement: () => ({}) }, window: { addEventListener() {} },
    MutationObserver: class { observe() {} } };
  for (const [k, value] of Object.entries(globals)) {
    const saved = globalThis[k];
    t.after(() => { if (saved === undefined) delete globalThis[k]; else globalThis[k] = saved; });
    globalThis[k] = value;
  }
  const app = {
    authenticated: true, savedReceiverToolbar: '1', sessionRole: 'standalone_app', standaloneAppLabel: 'QQ',
    desktop: { enabled: true, invoke: async () => ({ height: 26, captionInset: 138 }) },
  };
  bindCastNativeTitlebar(app);
  await app.syncNativeCastTitlebar();
  assert.ok(classes.has('cast-popout-window') && classes.has('cast-native-caption'));
  assert.equal(properties.get('--cast-caption-inset'), '138px');
  assert.equal(properties.get('--cast-caption-height'), '26px');
  assert.equal(app.popoutExtendedHeight, 26);
  await app.syncNativeCastTitlebar({ suspend: true });
  assert.ok(!classes.has('cast-native-caption'));
  app.desktop.invoke = async () => null;
  await app.syncNativeCastTitlebar();
  assert.ok(classes.has('cast-native-caption'));
  assert.equal(properties.get('--cast-caption-inset'), '0px');
  assert.equal(properties.get('--cast-caption-height'), '32px');
  assert.equal(app.popoutExtendedHeight, 0);
  app.castPreviewActive = true;
  await app.syncNativeCastTitlebar();
  assert.ok(!classes.has('cast-native-caption'));
  app.castPreviewActive = false;
  app.desktop.invoke = async () => { throw Error('DWM unavailable'); };
  await app.syncNativeCastTitlebar();
  assert.ok(classes.has('cast-native-caption'));
  app.isNativeFullscreen = true;
  await app.syncNativeCastTitlebar();
  assert.ok(!classes.has('cast-native-caption'));
});

test('reopening a Windows popout never adds DWM or outer chrome to its saved size', () => {
  const regular = { innerWidth: 440, innerHeight: 880, outerWidth: 456, outerHeight: 920 };
  const extended = { ...regular, innerHeight: 906 };
  const saved = { width: 440, height: 880 };
  assert.deepEqual(standalonePreferenceSize(regular, 0), saved);
  assert.deepEqual(standalonePreferenceSize(extended, 26), saved);
});

test('desktop caption ignores DWM-induced client resizes but retries a real external change', async t => {
  const calls = [];
  const timers = new Map();
  const listeners = new Map();
  let serial = 0;
  let allow = false;
  const stage = {
    hidden: false,
    style: { setProperty() {} },
    classList: { toggle() {}, remove() {} },
  };
  const view = {
    outerWidth: 1600, outerHeight: 1000, innerHeight: 960, devicePixelRatio: 1,
    addEventListener: (name, listener) => listeners.set(name, listener),
  };
  const globals = { window: view, document: { getElementById: () => stage },
    MutationObserver: class { observe() {} } };
  for (const [key, value] of Object.entries(globals)) {
    const old = globalThis[key];
    t.after(() => { if (old === undefined) delete globalThis[key]; else globalThis[key] = old; });
    globalThis[key] = value;
  }
  t.mock.method(globalThis, 'setTimeout', fn => { timers.set(++serial, fn); return serial; });
  t.mock.method(globalThis, 'clearTimeout', id => timers.delete(id));
  const tick = async () => {
    const callbacks = [...timers.values()];
    timers.clear();
    await Promise.all(callbacks.map(fn => fn()));
  };
  const resize = () => listeners.get('resize')();
  const app = { authenticated: true, sessionRole: 'desktop', desktop: {
    enabled: true,
    invoke: async (command, { enabled }) => {
      assert.equal(command, 'set_cast_titlebar');
      calls.push(enabled);
      // Windows can resize WebView2's *client* area when the DWM probe
      // installs/restores the caption, without changing the outer frame.
      if (enabled) resize();
      return enabled && allow ? { height: 26, captionInset: 138 } : null;
    },
  } };
  bindCastNativeTitlebar(app);
  await app.syncNativeCastTitlebar();
  view.innerHeight -= 26;
  resize();
  await tick(); await tick();
  assert.deepEqual(calls, [true], 'a rejected native band keeps its floating fallback');
  assert.equal(app.hasNativeCastTitlebar, false);

  allow = true;
  view.outerWidth += 120;
  resize(); resize();
  await tick(); await tick();
  assert.deepEqual(calls, [true, true], 'genuine window resize retries once');
  assert.equal(app.hasNativeCastTitlebar, true);
  view.devicePixelRatio = 1.25;
  resize(); await tick(); await tick();
  assert.deepEqual(calls, [true, true, true], 'moving to another display scale retries');

  app.isNativeFullscreen = true;
  await app.syncNativeCastTitlebar();
  app.isNativeFullscreen = false;
  await app.syncNativeCastTitlebar();
  await tick();
  assert.deepEqual(calls, [true, true, true, false, true], 'explicit fullscreen transitions still take effect');
});
