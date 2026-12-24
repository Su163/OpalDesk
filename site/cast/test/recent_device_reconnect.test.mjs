import test from 'node:test';
import assert from 'node:assert/strict';
import { startCastConnection } from '../js/cast_session_transport.js';
import { t as label } from '../js/i18n.js';
import { formatShortFingerprint } from '../js/desktop_bridge_policy.js';
import { renderRecentDevices } from '../js/cast_toolbar_actions.js';

const PIN = 'ad'.repeat(32);
const OTHER = 'c2'.repeat(32);
const saved = { id: 'phone', displayName: 'Phone', host: '192.168.1.10', port: 19878, certFingerprint: PIN };
const found = (host, fingerprintPrefix = PIN, port = 20878) => ({ host, port, fingerprintPrefix, displayName: 'Phone' });

function element() {
  const events = new Map();
  return {
    dataset: {}, children: [],
    append(...nodes) { this.children.push(...nodes); },
    appendChild(node) { this.children.push(node); },
    addEventListener(name, callback) { events.set(name, callback); },
    setAttribute() {},
    click() { events.get('click')(); },
  };
}

function lobby(t, advertisements = [], record = saved) {
  const previousDocument = globalThis.document;
  t.after(() => {
    if (previousDocument) globalThis.document = previousDocument;
    else delete globalThis.document;
  });
  const names = ['recentDevicesList', 'recentDevicesWrap', 'castHostInput', 'castPortInput', 'castTrustBox', 'connectCastBtn'];
  const ids = Object.fromEntries(names.map(id => [id, element()]));
  globalThis.document = { getElementById: id => ids[id], createElement: element };
  const calls = [];
  const app = {
    desktop: { enabled: true, trustedDevices: [record], mdnsDevices: advertisements },
    explicitCertPin: '',
    selectTransportMode() {},
    startCastConnection(options) {
      calls.push({ host: ids.castHostInput.value, port: Number(ids.castPortInput.value), options });
    },
    standalone: { openLobbyAppPicker(target) { calls.push(target); } },
  };
  renderRecentDevices(app);
  const [cast, apps] = ids.recentDevicesList.children[0].children;
  return { app, calls, cast, apps, ids };
}

test('recent cast and standalone launch use newly discovered address without replacing stored identity', t => {
  const { app, calls, cast, apps } = lobby(t);
  app.desktop.mdnsDevices = [found('192.168.1.45'), found('192.168.1.20', OTHER)];
  cast.click();
  apps.click();
  assert.deepEqual(calls[0], { host: '192.168.1.45', port: 20878, options: { expectedFingerprint: PIN } });
  assert.equal(calls[1].host, '192.168.1.45');
  assert.equal(calls[1].port, 20878);
  assert.equal(calls[1].certFingerprint, PIN);
  assert.equal(app.explicitCertPin, '');
  assert.equal(saved.host, '192.168.1.10');
});

test('ambiguous, partial or invalid announcements never redirect a saved connection', t => {
  const { app, calls, cast } = lobby(t);
  const announcements = [
    [found('a', PIN.slice(0, 16))], [found('a'), found('b')],
    [found('a', OTHER)], [found('a', PIN, 0)], [],
  ];
  for (const entries of announcements) {
    app.desktop.mdnsDevices = entries;
    cast.click();
    assert.deepEqual(calls.at(-1), { host: saved.host, port: saved.port, options: { expectedFingerprint: PIN } });
  }
});

test('identical announcements are one route', t => {
  const { cast, calls } = lobby(t, [found('new-host'), found('new-host', PIN.toUpperCase())]);
  cast.click();
  assert.equal(calls[0].host, 'new-host');
});

test('a saved address without a full pin is not redirected', t => {
  const { cast, calls } = lobby(t, [found('new-host')], { ...saved, certFingerprint: '' });
  cast.click();
  assert.equal(calls[0].host, saved.host);
  assert.equal(calls[0].options.expectedFingerprint, '');
});

test('a recent cast rejects the wrong peer before opening a tunnel or reading its token', async t => {
  const { app, calls, cast, ids } = lobby(t, [found('new-host')]);
  cast.click();
  const checked = [];
  app.setCastError = error => { if (error) checked.push(error); };
  ids.castPortInput.value = String(calls[0].port);
  app.desktop.refreshTrustedDevices = () => {};
  app.desktop.probeCertificate = (host, port) => {
    assert.deepEqual([host, port], ['new-host', 20878]);
    return { fingerprint: OTHER };
  };
  // The unexpected peer is also in our trust store; that alone must not authorize
  // connecting to it when the user explicitly selected a different phone.
  app.desktop.trustedDevices.push({ certFingerprint: OTHER, host: 'new-host', port: 20878 });
  app.desktop.startTlsWsTunnel = () => assert.fail('wrong peer must not open a tunnel');
  app.desktop.getTrustedToken = () => assert.fail('wrong peer must not read an authorization token');
  await startCastConnection(app, calls[0].options);
  assert.deepEqual(checked, [label('cast.errCertMismatch', {
    expected: formatShortFingerprint(PIN), actual: formatShortFingerprint(OTHER),
  })]);
  assert.equal(app.castConnectInFlight, false);
  assert.equal(ids.connectCastBtn.disabled, false);
});

test('saved peer is verified at its new address before tunneling', async t => {
  const { app, calls, cast } = lobby(t, [found('new-host')]);
  cast.click();
  const events = [];
  app.setCastError = message => { if (message) events.push(message); };
  app.desktop.refreshTrustedDevices = () => {};
  app.desktop.probeCertificate = (host, port) => {
    events.push(['probe', host, port]);
    return { fingerprint: PIN };
  };
  app.desktop.startTlsWsTunnel = (...args) => { events.push(['tunnel', ...args]); return null; };
  await startCastConnection(app, calls[0].options);
  assert.deepEqual(events, [['probe', 'new-host', 20878], ['tunnel', 'new-host', 20878, '/ws', PIN]]);
});
