import {mountVirtualGamepad} from "./virtual_gamepad.js";
import {VirtualGamepadSession} from "./virtual_gamepad_session.js";
import {SESSION_ROLE_DESKTOP} from "./protocol.js";

const pin = value => String(value || "").toLowerCase();

export function trustedGamepadPeer(desktop, fingerprint, auth) {
  const verified = pin(fingerprint);
  return desktop?.enabled === true && auth.permanent === true &&
    /^[a-f0-9]{64}$/.test(verified) && pin(auth.certFingerprint) === verified &&
    Boolean(auth.authToken || desktop.getTrustedToken?.(verified));
}
export function eligibleDesktopGamepad(app, auth) {
  return app.transportMode === "wifi" && app.sessionRole === SESSION_ROLE_DESKTOP &&
    !app.castPreviewActive && trustedGamepadPeer(app.desktop, app.activeVerifiedFingerprint, auth);
}

export function attachDesktopVirtualGamepad(app, auth) {
  app.virtualGamepad?.dispose();
  app.virtualGamepad = null;
  if (!eligibleDesktopGamepad(app, auth)) return;
  const owner = app.ws;
  const parent = document.getElementById("stageView");
  if (!owner || !parent) return;
  const owns = () => app.ws === owner && app.authenticated && !app.castPreviewActive;
  app.virtualGamepad = createDesktopGamepadControl(parent, {
    current: owns, visible: owns, send: (...frame) => app.sendOpalFrame(...frame),
  });
}

export function attachCompanionVirtualGamepad(hub, entry, auth) {
  entry.virtualGamepad?.dispose();
  entry.virtualGamepad = null;
  if (entry.target.transport !== "wifi" || !trustedGamepadPeer(hub.desktop, entry.lobbyVerifiedFingerprint, auth)) return;
  const parent = document.getElementById("lobbyView");
  const owner = entry.ws;
  const generation = entry.generation;
  if (!parent || !owner) return;
  const current = () => hub.pool.contains(entry) && entry.ws === owner && entry.generation === generation &&
    hub.isOnline(entry);
  entry.virtualGamepad = createDesktopGamepadControl(parent, {
    current, visible: () => current() && hub.selectedEntry === entry && !hub.app.authenticated,
    send: (...frame) => hub.sendEntryFrame(entry, ...frame),
  });
}

function createDesktopGamepadControl(parent, {current, visible, send}) {
  const doc = parent.ownerDocument;
  const zh = doc.documentElement.lang.startsWith("zh");
  const entry = doc.createElement("button");
  entry.type = "button";
  entry.className = "tb-btn virtual-gamepad-entry";
  entry.hidden = true;
  entry.textContent = zh ? "虚拟手柄" : "Controller";
  entry.setAttribute("aria-haspopup", "dialog");
  parent.append(entry);
  const panelMount = doc.createElement("div");
  panelMount.className = "virtual-gamepad-mount";
  parent.append(panelMount);
  const abort = new AbortController();
  let panel = null;
  let heartbeat = null;
  function change(phase, slot) {
    entry.hidden = !visible() || phase === "unavailable" || phase === "closing" || phase === "granted";
    entry.disabled = phase === "waiting";
    entry.textContent = phase === "waiting" ?
      (zh ? "等待主机授权…" : "Waiting for host approval…") : (zh ? "虚拟手柄" : "Controller");
    if (phase !== "granted") {
      clearInterval(heartbeat);
      heartbeat = null;
      panel?.dispose();
      panel = null;
      return;
    }
    if (!visible() || doc.hidden || !doc.hasFocus()) { session.leave(); return; }
    panel = mountVirtualGamepad(panelMount, {
      language: doc.documentElement.lang,
      onReport: sample => session.report(sample),
      onClose: () => session.leave(),
    });
    panelMount.firstElementChild?.setAttribute("role", "dialog");
    panelMount.firstElementChild?.setAttribute("aria-description", zh ? "玩家 " + slot : "Player " + slot);
    heartbeat = setInterval(() => session.report(), 250);
  }
  const session = new VirtualGamepadSession((...frame) => {
    if (!current()) return false;
    try { return send(...frame); } catch { return false; }
  }, change);
  entry.addEventListener("click", () => { if (visible()) session.request(); }, {signal: abort.signal});
  const leave = () => session.leave();
  doc.addEventListener("visibilitychange", () => { if (doc.hidden) leave(); }, {signal: abort.signal});
  window.addEventListener("pagehide", leave, {signal: abort.signal});
  window.addEventListener("blur", leave, {signal: abort.signal});
  function syncVisibility() {
    if (!visible()) {
      session.leave();
      entry.hidden = true;
    } else if (session.phase === "ready") {
      entry.hidden = false;
    }
  }
  const probe = setInterval(() => {
    syncVisibility();
    if (visible() && !doc.hidden && doc.hasFocus()) session.probe();
  }, 2500);
  if (visible()) session.probe();
  return {
    receive: frame => current() && session.receive(frame),
    syncVisibility,
    dispose() {
      session.leave();
      session.drop();
      clearInterval(probe);
      clearInterval(heartbeat);
      abort.abort();
      entry.remove();
      panelMount.remove();
    }
  };
}
