import test from 'node:test';
import assert from 'node:assert/strict';
import { startCastConnection, disconnectCast } from '../js/cast_session_transport.js';
import { handleDownlinkFrame } from '../js/cast_frame_router.js';
import { OpalDiagnosticsController } from '../js/diagnostics_controller.js';
import { OpalDesktopBridge } from '../js/desktop_bridge.js';
import { OpalVideoDecoder } from '../js/video_decoder.js';
import {
  encodeFrame, TYPE_AUTH_RESULT, TYPE_VIDEO_CONFIG, TYPE_VIDEO_FRAME,
  TYPE_DEVICE_STATE, DISPLAY_MODE_DEX, SESSION_ROLE_DESKTOP,
} from '../js/protocol.js';

const HOST = 'private-endpoint.example';
const REASON = 'private server text with authToken=do-not-log';
const AUTH = new Uint8Array([1, ...new TextEncoder().encode(JSON.stringify({
  ok: true, deviceName: 'private device label', authToken: 'private-pairing-grant',
}))]);

class Socket extends EventTarget {
  static OPEN = 1;
  readyState = 0;
  async open() { this.readyState = 1; await this.onopen(); }
  receive(type, bytes, timeUs = 0n) {
    this.onmessage?.({ data: encodeFrame(type, 0, timeUs, bytes).buffer });
  }
  close() { if (this.readyState < 2) this.readyState = 2; }
  finish(code, wasClean, reason = '') {
    this.readyState = 3;
    const event = Object.assign(new Event('close'), { code, wasClean, reason });
    this.dispatchEvent(event);
    this.onclose?.(event);
  }
}

function setup(t) {
  const saved = { document: globalThis.document, window: globalThis.window, WebSocket: globalThis.WebSocket };
  t.after(() => Object.assign(globalThis, saved));
  const nodes = Object.fromEntries(['castTrustBox', 'connectCastBtn', 'lobbyView', 'stageView', 'stagePeerName',
    'approvalOverlay', 'qualityPopover', 'appsPopover'].map(id => [id, {}]));
  Object.assign(nodes, { castHostInput: { value: HOST }, castPortInput: { value: '19878' },
    castFpsSelect: { value: '60' }, castAudioCheck: {}, paneLogs: { hidden: true } });
  globalThis.document = { getElementById: id => nodes[id] || null };
  globalThis.WebSocket = Socket;
  const entries = [], displayed = [], exported = [];
  const fingerprint = 'a'.repeat(64);
  const invoke = async (cmd, args) => {
    switch (cmd) {
      case 'list_trusted_devices': return [];
      case 'probe_tls_certificate': return { fingerprint };
      case 'start_tls_ws_tunnel': return { localWsUrl: 'ws://localhost:23456/ws', verifiedFingerprint: fingerprint };
      case 'append_client_log': entries.push(args); return;
      case 'get_client_logs': return [...entries];
      case 'build_diagnostic_report': return entries.map(e => e.message).join('\n');
      case 'export_diagnostic_report': exported.push(args.content); return 'test.txt';
      default: assert.fail(cmd);
    }
  };
  globalThis.window = { innerWidth: 800, innerHeight: 600, __TAURI__: { core: { invoke } } };
  const desktop = new OpalDesktopBridge();
  const diagnostics = new OpalDiagnosticsController({ desktop, showToast() {} });
  const draws = [];
  const video = new OpalVideoDecoder({ width: 16, height: 16,
    getContext: () => ({ drawImage: frame => draws.push(frame) }) });
  const app = {
    desktop, diagnostics, video, sessionRole: SESSION_ROLE_DESKTOP, transportMode: 'wifi',
    explicitCertPin: fingerprint, clientId: 'private-client-id', pingSentMap: new Map(),
    audio: { setMuted() {}, reset() {} }, input: { setEnabled() {} }, mic: { stop() {} }, camera: { stop() {} },
    standalone: { syncStandaloneToolbarPrefsUi() {} }, companion: { renderCompanionHub() {} },
    enterStageView() { nodes.lobbyView.hidden = true; nodes.stageView.hidden = false; },
    resolveSelectedBitrateConfig: () => ({ mode: 'auto', bitrateKbps: 0 }),
    sendOpalFrame: () => true, handleDownlinkFrame: frame => handleDownlinkFrame(app, frame),
    bumpToolbarVisibility() {}, startHeartbeat() {}, renderRecentDevices() {}, showToast() {},
    syncMicUi() {}, syncCameraUi() {}, syncBlackoutUi() {}, syncRemoteFullscreenUi() {},
    setCastError(message, logMessage = message) {
      displayed.push(message);
      if (message && logMessage) diagnostics.log('W', 'Cast', logMessage);
    },
  };
  async function connect() {
    await startCastConnection(app, { codecOverride: 'h264' });
    assert.ok(app.ws, displayed.at(-1));
    await app.ws.open();
    return app.ws;
  }
  return { app, entries, displayed, nodes, draws, connect,
    async exportReport() { await diagnostics.exportDiagnosticReport(); return exported.at(-1); } };
}

test('Windows connect → AUTH_RESULT → close before first frame → lobby and diagnostic export', async t => {
  const f = setup(t);
  let now = 100;
  t.mock.method(performance, 'now', () => now);
  const socket = await f.connect();
  now += 7;
  socket.receive(TYPE_AUTH_RESULT, AUTH, 789123n);
  now += 12;
  socket.finish(1006, false, REASON);
  assert.equal(f.app.ws, null);
  assert.equal(f.nodes.lobbyView.hidden, false);
  assert.equal(f.displayed.at(-1), REASON);  // visible locally, not sent to diagnostics
  const report = await f.exportReport();
  assert.match(report, /CAST_END attempt=\d+ transport=wifi_tls_tunnel role=desktop observed=socket_close phase=authenticated elapsedMs=19 authAgeMs=12 authFrameUs=789123/);
  assert.match(report, /videoConfig=false videoPacket=false firstFrameRendered=false socketError=false code=1006 wasClean=false/);
  for (const secret of [HOST, REASON, 'private-client-id', 'private device label', 'private-pairing-grant', 'localhost:23456', 'a'.repeat(64)])
    assert.ok(!report.includes(secret), secret);
});

test('received config/packet, decoded output pending paint, and successful canvas draw are distinct', async t => {
  const f = setup(t);
  let paint;
  const priorRaf = globalThis.requestAnimationFrame;
  globalThis.requestAnimationFrame = cb => { paint = cb; return 2; };
  t.after(() => { globalThis.requestAnimationFrame = priorRaf; });
  for (const phase of ['video_config_received', 'video_packet_received', 'first_frame_rendered']) {
    const s = await f.connect();
    s.receive(TYPE_AUTH_RESULT, AUTH, 98n);
    s.receive(TYPE_VIDEO_CONFIG, new Uint8Array(11));
    if (phase !== 'video_config_received') {
      s.receive(TYPE_VIDEO_FRAME, new Uint8Array([1]));
      // Substitute the decoder's external output, but use its real paint queue and canvas draw path.
      f.app.video.handleDecodedFrame({ displayWidth: 16, displayHeight: 16, close() {} }, f.app.video.decoderGen);
      if (phase === 'first_frame_rendered') paint();
    }
    s.finish(1000, true);
    const end = f.entries.findLast(entry => entry.message.startsWith('CAST_END')).message;
    assert.match(end, new RegExp('phase=' + phase + ' '));
    assert.match(end, /code=1000 wasClean=true/);
    assert.match(end, new RegExp('firstFrameRendered=' + (phase === 'first_frame_rendered')));
  }
  assert.equal(f.draws.length, 1);
});

test('old socket events cannot affect a new attempt and in-flight output on a reused renderer has unknown ownership', async t => {
  const f = setup(t);
  const old = await f.connect();
  old.receive(TYPE_AUTH_RESULT, AUTH, 51n);
  const oldGen = f.app.video.decoderGen;
  const [staleData, staleClose, staleError, staleOpen] = [old.onmessage, old.onclose, old.onerror, old.onopen];
  const s = await f.connect();  // tears down a live socket, not the ordinary disconnect path
  s.receive(TYPE_AUTH_RESULT, AUTH, 52n);
  const staleFrame = { displayWidth: 16, displayHeight: 16, close() {} };
  assert.equal(f.app.video.decoderGen, oldGen); // Direct replacement never resets or reconfigures the renderer.
  f.app.video.handleDecodedFrame(staleFrame, oldGen);
  staleData({ data: encodeFrame(TYPE_VIDEO_FRAME, 0, 1n, [1]).buffer });
  staleClose({ code: 1008, reason: REASON, wasClean: true });
  staleError(); await staleOpen();
  old.finish(1000, true, REASON);
  assert.equal(f.app.ws, s);
  assert.equal(f.app.authenticated, true);
  assert.equal(f.draws.length, 1); // The old renderer is free to finish painting; do not claim that as new.
  assert.equal(f.displayed.at(-1), '');
  s.finish(1001, true);
  const ends = f.entries.filter(e => e.message.startsWith('CAST_END')).map(e => e.message);
  const late = f.entries.filter(e => e.message.startsWith('CAST_WS_CLOSE')).map(e => e.message);
  assert.equal(ends.length, 2);
  assert.match(ends[0], /observed=socket_replaced phase=authenticated .*authFrameUs=51 .*code=unknown wasClean=unknown/);
  assert.match(ends[1], /observed=socket_close phase=authenticated .*authFrameUs=52 .*firstFrameRendered=unknown .*code=1001 wasClean=true/);
  assert.equal(late.length, 1);
  assert.match(late[0], /authFrameUs=51 code=1000 wasClean=true/);
  assert.equal(late[0].match(/attempt=(\d+)/)[1], ends[0].match(/attempt=(\d+)/)[1]);
});

test('handshake errors, explicit Host exit and a local disconnect do not masquerade as a peer close', async t => {
  const f = setup(t);
  const failed = await f.connect();
  failed.onerror();
  failed.finish(1006, false);
  const hostExit = await f.connect();
  hostExit.receive(TYPE_AUTH_RESULT, AUTH, 100n);
  hostExit.receive(TYPE_DEVICE_STATE, new TextEncoder().encode(JSON.stringify({
    displayMode: DISPLAY_MODE_DEX, sessionEndReason: 'dex_user_exit',
  })));
  hostExit.finish(1000, true);
  const local = await f.connect();
  local.receive(TYPE_AUTH_RESULT, AUTH, 101n);
  disconnectCast(f.app);
  local.finish(1000, true);
  const report = await f.exportReport();
  assert.match(report, /observed=socket_error phase=hello_sent .*socketError=true code=unknown wasClean=unknown/);
  assert.match(report, /CAST_WS_CLOSE .*authFrameUs=unknown code=1006 wasClean=false/);
  assert.match(report, /observed=host_exit_notice phase=authenticated .*authFrameUs=100/);
  assert.match(report, /observed=local_disconnect phase=authenticated .*authFrameUs=101/);
});
