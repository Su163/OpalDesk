import {TYPE_PING, TYPE_PONG, encodePingPong, decodePingPong} from "./protocol.js";
import {neutralGamepadState} from "./virtual_gamepad_state.js";

export const GAMEPAD_CAPABILITY_FLAG = 0x10; // UDP video owns PING/PONG flags 0x20 and 0x40.
export const GAMEPAD_CONTROL = 0x36;
export const GAMEPAD_STATE = 0x37;
const VERSION = 1, REQUEST = 1, LEAVE = 2;
const CLOSED = 0, WAITING = 1, GRANTED = 2, REJECTED = 3;

export function encodeVirtualGamepadReport(sequence, sample) {
  const bytes = new Uint8Array(16);
  const view = new DataView(bytes.buffer);
  view.setInt32(0, sequence, true);
  view.setUint16(4, sample.buttons & 0x3fff, true);
  ["lx", "ly", "rx", "ry"].forEach((name, index) => view.setInt16(6 + index * 2, sample[name], true));
  view.setUint8(14, sample.lt);
  view.setUint8(15, sample.rt);
  return bytes;
}

/** Owned by one verified authenticated transport. Eligibility checked before construction and every send. */
export class VirtualGamepadSession {
  constructor(send, change) {
    this.send = send;
    this.change = change;
    this.probeId = null;
    this.id = -1n;
    this.phase = "unavailable";
    this.slot = 0;
    this.sequence = 0;
    this.sample = neutralGamepadState();
  }

  set(phase, slot = 0) {
    if (phase === this.phase && slot === this.slot) return;
    this.phase = phase;
    this.slot = slot;
    this.change(phase, slot);
  }

  probe() {
    if (this.phase !== "unavailable" && this.phase !== "ready") return;
    this.probeId = this.id--;
    if (!this.send(TYPE_PING, GAMEPAD_CAPABILITY_FLAG, encodePingPong(this.probeId))) this.probeId = null;
  }

  receive(frame) {
    if (frame.type === TYPE_PONG && (frame.flags === 0 || frame.flags === GAMEPAD_CAPABILITY_FLAG) &&
        frame.payload?.length === 8 &&
        decodePingPong(frame.payload) === this.probeId) {
      this.probeId = null;
      if (this.phase === "unavailable" || this.phase === "ready") {
        this.set(frame.flags === GAMEPAD_CAPABILITY_FLAG ? "ready" : "unavailable");
      }
      return true;
    }
    if (frame.type !== GAMEPAD_CONTROL) return false;
    const [version, status, slot] = frame.payload || [];
    if (frame.payload?.length !== 3 || version !== VERSION ||
        status > REJECTED || (status === GRANTED ? slot < 1 || slot > 4 : slot !== 0)) return true;
    if (status === GRANTED && this.phase === "waiting") {
      this.sample = neutralGamepadState();
      this.sequence = 0;
      this.set("granted", slot);
    } else if (status === CLOSED || status === REJECTED) {
      this.set("unavailable");
    } else if (status === WAITING && this.phase === "waiting") {
      // The waiting state was entered when sending the request.
    }
    return true;
  }

  request() {
    if (this.phase !== "ready") return false;
    if (!this.send(GAMEPAD_CONTROL, 0, Uint8Array.of(VERSION, REQUEST))) return false;
    this.set("waiting");
    return true;
  }

  report(sample = this.sample) {
    if (this.phase !== "granted" || this.sequence >= 0x7fffffff) return false;
    this.sample = {...sample};
    return this.send(GAMEPAD_STATE, 0, encodeVirtualGamepadReport(++this.sequence, this.sample));
  }

  leave() {
    if (this.phase !== "granted" && this.phase !== "waiting") return;
    if (this.phase === "granted") this.report(neutralGamepadState());
    this.send(GAMEPAD_CONTROL, 0, Uint8Array.of(VERSION, LEAVE));
    this.set("closing");
  }

  drop() {
    this.probeId = null;
    this.set("unavailable");
  }
}
