import test from 'node:test';
import assert from 'node:assert/strict';
import { bindNativeFileExit } from '../js/native_file_exit.js';

function fixture(reject = false) {
  const handlers={}, button={addEventListener:(_,fn)=>handlers.click=fn};
  let n=0, errors=0, dialog=false;
  const doc={addEventListener:(_,fn)=>handlers.key=fn,querySelector:()=>dialog};
  bindNativeFileExit({doc,button,closeWindow:async()=>{n++;if(reject)throw Error();},onError:()=>errors++});
  const esc=(target,rest={})=>{const e={key:'Escape',target,preventDefault(){this.defaultPrevented=true;},...rest};handlers.key(e);return !!e.defaultPrevented;};
  return {click:handlers.click,esc,counts:()=>[n,errors],setDialog:v=>{dialog=v;}};
}
test('native close button and Escape each close only own document once',async()=>{
  const a=fixture(); await a.click(); a.esc({}); assert.deepEqual(a.counts(),[1,0]);
  const b=fixture(); assert.equal(b.esc({}),true); await b.click(); assert.deepEqual(b.counts(),[1,0]);
});
test('file dialog, search, IME and an open action menu retain first Escape',()=>{
  const f=fixture(); f.setDialog(true); assert.equal(f.esc({}),false); f.setDialog(false);
  assert.equal(f.esc({matches:()=>true,value:'filter'}),false);
  assert.equal(f.esc({}, {isComposing:true}),false);
  let focus=0; const menu={open:true,querySelector:()=>({focus:()=>focus++})};
  assert.equal(f.esc({closest:()=>menu}),true); assert.equal(menu.open,false); assert.equal(focus,1);
  assert.deepEqual(f.counts(),[0,0]);
});
test('OS refusal is reported and can be retried without disconnecting',async()=>{
  const f=fixture(true);await f.click();await f.click();assert.deepEqual(f.counts(),[2,2]);
});
