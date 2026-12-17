const BUTTONS = ["south", "east", "west", "north", "lb", "rb", "view", "menu",
  "l3", "r3", "up", "right", "down", "left"];
const BITS = new Map(BUTTONS.map((name, bit) => [name, 1 << bit]));
const AXES = ["lx", "ly", "rx", "ry", "lt", "rt"];

export function neutralGamepadState() {
  return {buttons: 0, lx: 0, ly: 0, rx: 0, ry: 0, lt: 0, rt: 0};
}
function bound(value, min, max) {
  return Math.min(max, Math.max(min, Number.isFinite(value) ? value : 0));
}
export function gamepadStick(x, y) {
  const a = bound(x, -1, 1);
  const b = bound(y, -1, 1);
  const radius = Math.max(1, Math.hypot(a, b));
  return [Math.round(a / radius * 32767), Math.round(b / radius * 32767)];
}

export function createVirtualGamepadState(emit) {
  const inputs = new Map();
  let value = neutralGamepadState();
  function update() {
    const next = neutralGamepadState();
    for (const input of inputs.values()) {
      if (input.button) next.buttons |= BITS.get(input.button) ?? 0;
      for (const axis of AXES) {
        if (input[axis] === undefined) continue;
        const trigger = axis === "lt" || axis === "rt";
        next[axis] = Math.round(bound(input[axis], trigger ? 0 : -32767, trigger ? 255 : 32767));
      }
    }
    if (Object.keys(next).some(key => next[key] !== value[key])) {
      value = next;
      emit({...value});
    }
  }
  return {
    set(owner, input) { inputs.set(owner, {...input}); update(); },
    release(owner) { if (inputs.delete(owner)) update(); },
    reset() { inputs.clear(); update(); },
    snapshot() { return {...value}; },
  };
}
