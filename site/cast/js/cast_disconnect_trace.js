import { SESSION_ROLE_DESKTOP, SESSION_ROLE_STANDALONE_APP } from './protocol.js';

let nextAttempt = 0;

function closeFields(event) {
  const code = event?.code;
  return `code=${Number.isInteger(code) && code >= 0 && code <= 65535 ? code : 'unknown'}` +
    ` wasClean=${typeof event?.wasClean === 'boolean' ? event.wasClean : 'unknown'}`;
}

// One object per media WebSocket, never shared with a replacement or companion socket.
export class CastDisconnectTrace {
  constructor(diagnostics, isUsb, desktop, role, ownsRenderer) {
    this.diagnostics = diagnostics;
    this.ownsRenderer = ownsRenderer;
    const transport = isUsb ? 'usb_ws' : (desktop ? 'wifi_tls_tunnel' : 'wifi_wss');
    const mediaRole = [SESSION_ROLE_DESKTOP, SESSION_ROLE_STANDALONE_APP].includes(role) ? role : 'unknown';
    this.identity = `attempt=${++nextAttempt} transport=${transport} role=${mediaRole}`;
    this.startedAt = performance.now();
    this.authAt = null;
    this.authFrameUs = 'unknown';
    this.phase = 'connecting';
    this.videoConfigReceived = false;
    this.videoPacketReceived = false;
    this.socketError = false;
    this.ended = false;
    this.closeRecorded = false;
  }

  authenticated(timestampUs) {
    if (this.authAt !== null) return;
    this.authAt = performance.now();
    this.phase = 'authenticated';
    // The timestamp already on the AUTH_RESULT header is common to both reports.
    if (typeof timestampUs === 'bigint') this.authFrameUs = timestampUs;
    this.diagnostics?.log('I', 'Session', `连接认证通过 ${this.identity} authFrameUs=${this.authFrameUs}`);
  }

  end(observed, hasRenderedFrame, closeEvent) {
    if (this.ended) return;
    this.ended = true;
    this.closeRecorded = Boolean(closeEvent);
    const now = performance.now();
    const rendered = this.ownsRenderer && typeof hasRenderedFrame === 'boolean' ? hasRenderedFrame : 'unknown';
    const phase = rendered === true ? 'first_frame_rendered' : this.videoPacketReceived ? 'video_packet_received' :
      this.videoConfigReceived ? 'video_config_received' : this.phase;
    const authAgeMs = this.authAt === null ? 'unknown' : Math.round(now - this.authAt);
    const level = ['local_disconnect', 'socket_replaced', 'codec_fallback', 'host_exit_notice'].includes(observed) ? 'I' : 'W';
    this.diagnostics?.log(level, 'Transport', `CAST_END ${this.identity} observed=${observed} phase=${phase}` +
      ` elapsedMs=${Math.round(now - this.startedAt)} authAgeMs=${authAgeMs} authFrameUs=${this.authFrameUs}` +
      ` videoConfig=${this.videoConfigReceived} videoPacket=${this.videoPacketReceived} firstFrameRendered=${rendered}` +
      ` socketError=${this.socketError} ${closeFields(closeEvent)}`);
  }

  recordLateClose(event) {
    // Local teardown removes the UI callback. Keep only this attempt's eventual browser result.
    if (!this.ended || this.closeRecorded || !event) return;
    this.closeRecorded = true;
    this.diagnostics?.log('I', 'Transport', `CAST_WS_CLOSE ${this.identity} authFrameUs=${this.authFrameUs} ${closeFields(event)}`);
  }
}
