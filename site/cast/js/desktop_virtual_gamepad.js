import {mountVirtualGamepad} from "./virtual_gamepad.js";
import {VirtualGamepadSession} from "./virtual_gamepad_session.js";
import {SESSION_ROLE_DESKTOP} from "./protocol.js";

const pin = value => String(value || "").toLowerCase();
export function eligibleDesktopGamepad(app, auth) {
  const verified = pin(app.activeVerifiedFingerprint);
  return app.desktop?.enabled === true && app.transportMode === "wifi" &&
    app.sessionRole === SESSION_ROLE_DESKTOP && !app.castPreviewActive &&
    auth.permanent === true && Boolean(auth.authToken) &&
    /^[a-f0-9]{64}$/.test(verified) && pin(auth.certFingerprint) === verified;
}

export function attachDesktopVirtualGamepad(app, auth) {
  app.virtualGamepad?.dispose();
  app.virtualGamepad = null;
  if (!eligibleDesktopGamepad(app, auth)) return;
  const doc = document;
  const owner = app.ws;
  const parent = doc.getElementById("stageView");
  if (!owner || !parent) return;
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
  const send = (type, flags, payload) => {
    if (app.ws !== owner || !app.authenticated || app.castPreviewActive) return false;
    try { return app.sendOpalFrame(type, flags, payload); } catch { return false; }
  };
  function change(phase, slot) {
    entry.hidden = phase === "unavailable" || phase === "closing" || phase === "granted";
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
    if (doc.hidden || !doc.hasFocus()) { session.leave(); return; }
    panel = mountVirtualGamepad(panelMount, {
      language: doc.documentElement.lang,
      onReport: sample => session.report(sample),
      onClose: () => session.leave(),
    });
    panelMount.firstElementChild?.setAttribute("role", "dialog");
    panelMount.firstElementChild?.setAttribute("aria-description", zh ? "玩家 " + slot : "Player " + slot);
    heartbeat = setInterval(() => session.report(), 250);
  }
  const session = new VirtualGamepadSession(send, change);
  entry.addEventListener("click", () => session.request(), {signal: abort.signal});
  const leave = () => session.leave();
  doc.addEventListener("visibilitychange", () => { if (doc.hidden) leave(); }, {signal: abort.signal});
  window.addEventListener("pagehide", leave, {signal: abort.signal});
  window.addEventListener("blur", leave, {signal: abort.signal});
  const probe = setInterval(() => { if (!doc.hidden && doc.hasFocus()) session.probe(); }, 2500);
  session.probe();
  app.virtualGamepad = {
    receive: frame => app.ws === owner && session.receive(frame),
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
