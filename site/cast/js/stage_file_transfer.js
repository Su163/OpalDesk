import { encodeFileTransferChunk, FILE_FLAG_DATA, FILE_FLAG_START, FILE_FLAG_END, FILE_FLAG_ABORT, TYPE_FILE_TRANSFER_CHUNK } from './protocol.js';
import { FILE_CHUNK_SIZE } from './cast_storage.js';
import { recordFileEvent } from './file_feedback_evidence.js';
import { t } from './i18n.js';

export async function sendDroppedFiles(app, files) {
  // A transient loss of the session must never replay files against its replacement.
  const socket = app.ws;
  const current = () => !!socket && app.ws === socket && app.authenticated && socket.readyState === WebSocket.OPEN;
  const failed = kind => {
    recordFileEvent(app, kind);
    app.showToast(t('cast.fileFailToast', {error: t(kind === 'read_failed' ? 'fm.localReadFailed' : 'cast.errDisconnected')}));
    return false;
  };
  if (!files?.length) return false;
  if (!current()) return failed('session_lost');
  recordFileEvent(app, 'drop_started');
  for (const file of files) {
    if (!current()) return failed('session_lost');
    const transferId = app.transferSeq++;
    const canSlice = typeof file.slice === 'function' && Number.isFinite(Number(file.size));
    let buffer;
    try { if (!canSlice) buffer = new Uint8Array(await file.arrayBuffer()); }
    catch { return failed('read_failed'); }
    const totalSize = canSlice ? Math.max(0, Math.round(Number(file.size))) : buffer.byteLength;
    app.showToast(t('cast.fileSendingToast', {name:file.name, mb:(totalSize / 1024 / 1024).toFixed(2)}));
    let offset = 0, first = true;
    const readFailed = () => {
      // Release only a partially created transfer on its original connection.
      if (!first && current()) app.sendOpalFrame(TYPE_FILE_TRANSFER_CHUNK, 0, encodeFileTransferChunk(transferId, FILE_FLAG_ABORT));
      return failed('read_failed');
    };
    while (offset < totalSize || first) {
      const end = Math.min(totalSize, offset + FILE_CHUNK_SIZE);
      let data;
      try {
        data = canSlice ? (end > offset ? new Uint8Array(await file.slice(offset, end).arrayBuffer()) : new Uint8Array(0))
          : buffer.subarray(offset, end);
      } catch { return readFailed(); }
      if (data.byteLength !== end - offset) return readFailed();
      if (!current()) return failed('session_lost');
      const flags = FILE_FLAG_DATA | (first ? FILE_FLAG_START : 0) | (end >= totalSize ? FILE_FLAG_END : 0);
      if (!app.sendOpalFrame(TYPE_FILE_TRANSFER_CHUNK, 0,
          encodeFileTransferChunk(transferId, flags, {fileName:file.name, totalSize, data}))) return failed('session_lost');
      first = false; offset = end;
      while (current() && socket.bufferedAmount > 2 * 1024 * 1024) {
        await new Promise(resolve => setTimeout(resolve, 30));
      }
      if (!current()) return failed('session_lost');
    }
  }
  recordFileEvent(app, 'queued'); // Local transport accepted the frames; not a remote receipt.
  return true;
}
