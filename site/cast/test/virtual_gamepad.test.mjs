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
