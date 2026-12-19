import test from "node:test";
import assert from "node:assert/strict";
import {createVirtualGamepadState, gamepadStick, neutralGamepadState} from "../js/virtual_gamepad_state.js";

test("published semantic layout uses stable bits independent of display layout", () => {
  const states = [];
  const pad = createVirtualGamepadState(state => states.push(state));
  pad.set(1, {button: "south"});
  pad.set(2, {button: "left"});
  pad.set(3, {button: "r3"});
  assert.equal(pad.snapshot().buttons, (1 << 0) | (1 << 9) | (1 << 13));
  pad.release(1);
  assert.equal(pad.snapshot().buttons, (1 << 9) | (1 << 13));
  assert.equal(states.at(0).buttons, 1);
});
test("independent holds of same button release only when last owner ends", () => {
  const states = [];
  const pad = createVirtualGamepadState(state => states.push(state));
  pad.set("keyboard", {button: "south"});
  pad.set(9, {button: "south"});
  pad.release("keyboard");
  assert.equal(states.length, 1);
  assert.equal(pad.snapshot().buttons, 1);
  pad.release(9);
  assert.deepEqual(states.at(-1), neutralGamepadState());
});
test("sticks retain signed bounded radial magnitudes and release independently", () => {
  const [x, y] = gamepadStick(9, -9);
  assert.equal(x, -y);
  assert.ok(Math.abs(Math.hypot(x, y) - 32767) < 1);
  assert.deepEqual(gamepadStick(NaN, Infinity), [0, 0]);
  const pad = createVirtualGamepadState(() => {});
  pad.set(1, {lx: x, ly: y});
  pad.set(2, {rx: -90000, ry: 0, rt: 9000});
  pad.release(1);
  assert.deepEqual(pad.snapshot(), {...neutralGamepadState(), rx: -32767, rt: 255});
  pad.reset();
  assert.deepEqual(pad.snapshot(), neutralGamepadState());
});

import {eligibleDesktopGamepad} from "../js/desktop_virtual_gamepad.js";
import {VirtualGamepadSession, GAMEPAD_CONTROL, GAMEPAD_STATE, GAMEPAD_CAPABILITY_FLAG} from "../js/virtual_gamepad_session.js";
import {TYPE_PING, TYPE_PONG, SESSION_ROLE_DESKTOP} from "../js/protocol.js";

test("desktop requires a native, exact authenticated permanent TLS peer", () => {
  const fp = "a".repeat(64);
  const app = {desktop: {enabled: true}, transportMode: "wifi", sessionRole: SESSION_ROLE_DESKTOP,
    activeVerifiedFingerprint: fp};
  const auth = {permanent: true, authToken: "opaque", certFingerprint: fp};
  assert.equal(eligibleDesktopGamepad(app, auth), true);
  for (const changed of [{desktop: {enabled: false}}, {transportMode: "usb"}, {castPreviewActive: true}]) {
    assert.equal(eligibleDesktopGamepad({...app, ...changed}, auth), false);
  }
  assert.equal(eligibleDesktopGamepad(app, {...auth, certFingerprint: "b".repeat(64)}), false);
  assert.equal(eligibleDesktopGamepad(app, {...auth, permanent: false}), false);
});

test("matched flagged challenge and explicit lease only; close sends neutral then leave", () => {
  const frames = [];
  const pad = new VirtualGamepadSession((type, flags, payload) => frames.push({type, flags, payload}), () => {});
  assert.equal(pad.request(), false);
  assert.equal(pad.report(), false);
  pad.probe();
  assert.equal(frames.at(-1).type, TYPE_PING);
  const challenge = frames.at(-1).payload;
  assert.equal(frames.at(-1).flags, 0x10);
  // Existing UDP fence/progress packets do not complete a gamepad challenge.
  assert.equal(pad.receive({type: TYPE_PONG, flags: 0x40, payload: challenge}), false);
  assert.equal(pad.receive({type: TYPE_PONG, flags: 0x20, payload: challenge}), false);
  assert.equal(pad.receive({type: TYPE_PONG, flags: GAMEPAD_CAPABILITY_FLAG, payload: Uint8Array.of(0)}), false);
  pad.receive({type: TYPE_PONG, flags: 0, payload: challenge});
  assert.equal(pad.request(), false);
  pad.probe();
  pad.receive({type: TYPE_PONG, flags: GAMEPAD_CAPABILITY_FLAG, payload: frames.at(-1).payload});
  assert.equal(pad.request(), true);
  assert.equal(frames.at(-1).type, GAMEPAD_CONTROL);
  assert.equal(pad.report(), false);
  pad.receive({type: GAMEPAD_CONTROL, payload: Uint8Array.of(1, 2, 2)});
  assert.equal(pad.phase, "granted");
  const state = {...neutralGamepadState(), buttons: 1 << 13, lx: -32767, rt: 255};
  pad.report(state);
  const report = frames.at(-1);
  assert.equal(report.type, GAMEPAD_STATE);
  assert.deepEqual([...report.payload], [1, 0, 0, 0, 0, 32, 1, 128, 0, 0, 0, 0, 0, 0, 0, 255]);
  pad.leave();
  assert.deepEqual([...frames.at(-2).payload], [2, ...Array(15).fill(0)]);
  assert.deepEqual([...frames.at(-1).payload], [1, 2]);
  pad.receive({type: GAMEPAD_CONTROL, payload: Uint8Array.of(1, 2, 2)});
  assert.equal(pad.phase, "closing");
  assert.equal(pad.report(), false);
});
