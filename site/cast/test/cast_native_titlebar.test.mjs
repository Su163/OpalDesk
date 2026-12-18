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

function mockDesktopCaption(t) {
  const calls = [];
  const timers = new Map();
  const listeners = new Map();
  let serial = 0;
  const host = { frame: { width: 1600, height: 1000 }, scale: 1, acceptsCaption: false, readFailed: false };
  const stage = {
    hidden: false,
    style: { setProperty() {} },
    classList: { toggle() {}, remove() {} },
  };
  const view = {
    outerHeight: 960, innerHeight: 960,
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
  const clientResize = delta => {
    // For an embedded WebView2, DOM outerHeight can follow the client height.
    view.innerHeight += delta;
    view.outerHeight = view.innerHeight;
    resize();
  };
  const readNativeBounds = () => {
    if (host.readFailed) throw Error('No active monitor');
    return { frame: { ...host.frame }, scale: host.scale };
  };
  const app = { authenticated: true, sessionRole: 'desktop', desktop: {
    enabled: true,
    castWindowBounds: async () => readNativeBounds(),
    invoke: async (command, { enabled }) => {
      assert.equal(command, 'set_cast_titlebar');
      calls.push(enabled);
      if (!enabled) return null;
      clientResize(26);
      if (!host.acceptsCaption) {
        clientResize(-26);
        return null;
      }
      return { height: 26, captionInset: 138 };
    },
  } };
  return { app, calls, host, tick, resize, clientResize, readNativeBounds };
}

test('desktop caption ignores client and DOM outer resizes but retries actual native size and scale changes', async t => {
  const { app, calls, host, tick, resize, clientResize } = mockDesktopCaption(t);
  bindCastNativeTitlebar(app);
  await app.syncNativeCastTitlebar();
  await tick(); await tick();
  assert.deepEqual(calls, [true], 'a rejected native band keeps its floating fallback');
  assert.equal(app.hasNativeCastTitlebar, false);

  host.readFailed = true;
  clientResize(8);
  await tick();
  assert.deepEqual(calls, [true], 'missing native bounds never fall back to changing DOM dimensions');
  host.readFailed = false;
  host.acceptsCaption = true;
  host.frame.width += 120;
  resize(); resize();
  await tick(); await tick();
  assert.deepEqual(calls, [true, true], 'genuine window resize retries once');
  assert.equal(app.hasNativeCastTitlebar, true);
  host.scale = 1.25;
  resize(); await tick(); await tick();
  assert.deepEqual(calls, [true, true, true], 'moving to another display scale retries');

  app.isNativeFullscreen = true;
  await app.syncNativeCastTitlebar();
  app.isNativeFullscreen = false;
  await app.syncNativeCastTitlebar();
  await tick();
  assert.deepEqual(calls, [true, true, true, false, true], 'explicit fullscreen transitions still take effect');
});

test('desktop caption checks newer native geometry if another resize arrives during lookup', async t => {
  const { app, calls, host, tick, resize, readNativeBounds } = mockDesktopCaption(t);
  bindCastNativeTitlebar(app);
  await app.syncNativeCastTitlebar();
  await tick();
  assert.deepEqual(calls, [true]);

  const oldBounds = readNativeBounds();
  const started = Promise.withResolvers();
  const delayed = Promise.withResolvers();
  app.desktop.castWindowBounds = async () => {
    app.desktop.castWindowBounds = async () => readNativeBounds();
    started.resolve();
    return delayed.promise;
  };
  resize();
  const first = tick();
  await started.promise;
  host.frame.height += 100;
  resize();
  const second = tick();
  delayed.resolve(oldBounds);
  await Promise.all([first, second]);
  await tick();
  assert.deepEqual(calls, [true, true], 'the genuine resize is checked after an older snapshot returns');
});
