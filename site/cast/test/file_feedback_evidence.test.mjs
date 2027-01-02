import test from 'node:test';
import assert from 'node:assert/strict';
import { recordFileEvent } from '../js/file_feedback_evidence.js';
import { sendDroppedFiles } from '../js/stage_file_transfer.js';
import { FILE_CHUNK_SIZE } from '../js/cast_storage.js';
import { FILE_FLAG_ABORT, FILE_FLAG_DATA, FILE_FLAG_START } from '../js/protocol.js';

test('file feedback is rate-limited and rejects paths, tokens and free text',()=>{
  const rows=[],app={diagnostics:{log:(...args)=>rows.push(args)}};
  for(let i=0;i<100;i++) {recordFileEvent(app,'overlay_open',i);recordFileEvent(app,'private-name.txt',i);}
  assert.deepEqual(rows,[['I','FileWorkspace','phase=overlay_open']]);
  recordFileEvent(app,'overlay_closed',200); assert.equal(rows.length,2);
});
test('failed file reads give feedback, never send a frame or dump the private name',async()=>{
  const before=globalThis.WebSocket;
  try {
    if(!before)globalThis.WebSocket={OPEN:1};
    const rows=[],toast=[],app={authenticated:true,ws:{readyState:1,bufferedAmount:0},transferSeq:1,
      diagnostics:{log:(...args)=>rows.push(args)},showToast:x=>toast.push(x),
      sendOpalFrame:()=>assert.fail('cannot send failed read')};
    const file={name:'private-name.txt',size:2,slice:()=>({arrayBuffer:()=>Promise.reject(Error('private path'))})};
    assert.equal(await sendDroppedFiles(app,[file]),false);assert.equal(rows.at(-1)[2],'phase=read_failed');
    assert.ok(toast.at(-1));assert.doesNotMatch(JSON.stringify(rows),/private/);
  } finally { if(!before)delete globalThis.WebSocket; }
});
for (const mode of ['error', 'short', 'replace']) {
  test('partial dropped-file read ' + mode + ' never finishes a corrupt transfer or touches a replacement', async () => {
    const socket={readyState:1,bufferedAmount:0}, flags=[], rows=[];
    const app={authenticated:true,ws:socket,transferSeq:2,showToast(){},diagnostics:{log:(...r)=>rows.push(r)},
      sendOpalFrame(_t,_f,chunk){assert.equal(this.ws,socket);flags.push(chunk[4]);return true;}};
    const file={name:'sensitive.txt',size:FILE_CHUNK_SIZE+1,slice:(start,end)=>({async arrayBuffer(){
      if(!start)return new ArrayBuffer(end-start);
      if(mode==='short')return new ArrayBuffer(0);
      if(mode==='replace')app.ws={readyState:1,bufferedAmount:0};
      throw Error('private filename');}})};
    assert.equal(await sendDroppedFiles(app,[file]),false);
    assert.deepEqual(flags,mode==='replace'?[FILE_FLAG_START|FILE_FLAG_DATA]:[FILE_FLAG_START|FILE_FLAG_DATA,FILE_FLAG_ABORT]);
    assert.doesNotMatch(JSON.stringify(rows),/sensitive|filename|phase=queued/);
  });
}
