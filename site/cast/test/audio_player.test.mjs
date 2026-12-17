import test from 'node:test';
import assert from 'node:assert/strict';
import { OpalAudioPlayer } from '../js/audio_player.js';

const config = { sampleRate: 48000, channels: 2 };

function installAudioMocks(t) {
  const contexts = [];
  const decoders = [];
  const posted = [];
  const hooks = { addModule: async () => {} };
  t.mock.method(URL, 'createObjectURL', () => 'blob:mock-worklet');
  t.mock.method(URL, 'revokeObjectURL', () => {});
  const globals = {
    AudioContext: class {
      state = 'running';
      destination = {};
      audioWorklet = { addModule: (...args) => hooks.addModule(...args) };
      constructor() { contexts.push(this); }
      createGain() { return { gain: { value: 1 }, connect() {}, disconnect() {} }; }
      async close() { this.state = 'closed'; }
    },
    AudioWorkletNode: class {
      port = { postMessage: (frame) => posted.push(frame) };
      connect(gain) { return gain; }
      disconnect() {}
    },
    EncodedAudioChunk: class { constructor(data) { Object.assign(this, data); } },
    AudioDecoder: class {
      decode() {}
      constructor(callbacks) { Object.assign(this, callbacks); decoders.push(this); }
      configure() { this.state = 'configured'; }
      close() { this.state = 'closed'; }
    },
  };
  for (const [name, value] of Object.entries(globals)) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, name);
    Object.defineProperty(globalThis, name, { value, configurable: true, writable: true });
    t.after(() => {
      if (previous) Object.defineProperty(globalThis, name, previous);
      else delete globalThis[name];
    });
  }
  return { hooks, contexts, decoders, posted };
}

function pcm() {
  return {
    closed: false,
    numberOfFrames: 1,
    numberOfChannels: 1,
    format: 'f32-planar',
    copyTo(destination) { destination[0] = 0.25; },
    close() { this.closed = true; },
  };
}

test('worklet initialization failure returns false and permits a retry', async (t) => {
  const { hooks, contexts } = installAudioMocks(t);
  const player = new OpalAudioPlayer();
  t.after(() => player.reset());
  hooks.addModule = async () => { throw new Error('Worklet module blocked'); };

  assert.equal(await player.configure(config), false);
  assert.equal(player.configured, false);
  assert.equal(contexts[0].state, 'closed');

  hooks.addModule = async () => {};
  assert.equal(await player.configure(config), true);
  assert.equal(player.configured, true);
});

test('callbacks from a closed decoder cannot affect the reconnected stream', async (t) => {
  const { decoders, posted } = installAudioMocks(t);
  const player = new OpalAudioPlayer();
  t.after(() => player.reset());
  assert.equal(await player.configure(config), true);
  player.reset();
  assert.equal(await player.configure(config), true);

  const oldFrame = pcm();
  decoders[0].output(oldFrame);
  decoders[0].error(new Error('Late decoder error'));
  assert.equal(oldFrame.closed, true);
  assert.equal(posted.length, 0);
  assert.equal(player.configured, true);

  const newFrame = pcm();
  decoders[1].output(newFrame);
  assert.equal(newFrame.closed, true);
  assert.equal(posted.length, 1);
  assert.deepEqual([...posted[0].left, ...posted[0].right], [0.25, 0.25]);
});

test('a superseded worklet failure cannot clear a newer audio configuration', async (t) => {
  const { hooks } = installAudioMocks(t);
  const player = new OpalAudioPlayer();
  t.after(() => player.reset());
  let rejectPrevious;
  hooks.addModule = () => new Promise((_, reject) => { rejectPrevious = reject; });
  const previous = player.configure(config);
  player.reset();
  hooks.addModule = async () => {};
  assert.equal(await player.configure(config), true);

  rejectPrevious(new Error('Previous worklet failed'));
  assert.equal(await previous, false);
  assert.equal(player.configured, true);
});

test('audio diagnostics track decode, output and the preceding session', async (t) => {
  const { contexts, decoders } = installAudioMocks(t);
  const player = new OpalAudioPlayer();
  t.after(() => player.reset());
  const au = new Uint8Array([1, 2, 3]);
  assert.equal(await player.configure(config), true);
  player.decodeFrame(au, 1);
  decoders[0].output(pcm());
  contexts[0].state = 'suspended';
  decoders[0].output(pcm());
  decoders[0].decodeQueueSize = 9;
  player.decodeFrame(au, 2);
  decoders[0].error(new Error('test'));
  player.decodeFrame(au, 3);
  const summary = player.diagnosticSummary();
  assert.match(summary, /configs=1 received=3 enqueued=1 decoded=2 posted=1/);
  assert.match(summary, /decoderErrors=1/);
  assert.match(summary, /droppedUnconfigured=1 droppedBacklog=1 droppedContext=1/);
  assert.match(summary, /output=suspended/);
  player.reset();
  player.reset();
  assert.match(player.diagnosticSummary(), /Audio: configs=0 .*Previous audio: configs=1 received=3/);
});
