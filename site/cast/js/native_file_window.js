import { fileWorkspaceChannel } from './native_file_workspace.js';
import { bindNativeFileExit } from './native_file_exit.js';
import { OpalDesktopBridge } from './desktop_bridge.js';
import { DEFAULT_REMOTE_ROOT, getParentRemotePath, buildPathBreadcrumbs, formatBytes } from './file_browser_client.js';
import { t, applyDocumentI18n, onLocaleChange, watchLanguageResources } from './i18n.js';
import { inferApkFormat } from './protocol.js';
import { askFileAction } from './file_action_dialog.js';

const $ = id => document.getElementById(id);
const params = new URLSearchParams(location.search);
const fingerprint = params.get('device') || '';
const token = params.get('channel') || '';
let path = DEFAULT_REMOTE_ROOT, entries = [], online = false, busy = false;
let nextId = 1, retryId = null, generation = 0;
let browsing = false, deviceName = '', routeEpoch = null;
let uploadSelection = null, apkSelection = null;
const operations = new Set(['mkdir','upload','apk','open','download','install','rename','delete','retry']);
const pending = new Map();
const channel = /^[a-f0-9]{64}$/.test(fingerprint) && /^[a-f0-9]{32}$/.test(token) &&
  typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel(fileWorkspaceChannel(token)) : null;
applyDocumentI18n();
$('search').placeholder = t('fm.searchPlaceholder');
function status(message, tone = '') {
  $('status').textContent = String(message || '');
  $('status').dataset.tone = tone;
}
function controls() {
  $('up').disabled = !online || path === DEFAULT_REMOTE_ROOT;
  $('refresh').disabled = !online;
  for (const id of ['mkdir','upload','apk']) $(id).disabled = !online || busy || browsing;
  for (const node of document.querySelectorAll('[data-file-write]')) node.disabled = !online || busy || browsing;
  $('deviceState').textContent = online ? t('companion.deviceOnline') : t('fm.notConnectedBanner');
  $('entries').inert = !online;
  $('path').inert = !online;
}
function request(op, args = {}, timeout = 30000) {
  if (!channel) return Promise.reject(new Error('Original device window is unavailable'));
  const id = nextId++;
  return new Promise((resolve,reject) => {
    const timer = setTimeout(() => { pending.delete(id); reject(new Error('File window connection timed out')); },timeout);
    pending.set(id,{resolve,reject,timer});
    try { channel.postMessage({id,op,args,routeEpoch}); }
    catch (error) { clearTimeout(timer); pending.delete(id); reject(error); }
  });
}
if (channel) channel.onmessage = ({data}) => {
  if (data?.status) { status(data.status.message,data.status.tone); return; }
  const waiter = pending.get(data?.id);
  if (!waiter) return;
  pending.delete(data.id); clearTimeout(waiter.timer);
  if (data.error) waiter.reject(new Error(data.error)); else waiter.resolve(data.result);
};
function button(label, fn) {
  const el = document.createElement('button');
  el.type = 'button'; el.className = 'mini-btn'; el.textContent = label; el.onclick = fn;
  return el;
}
function mutation(label, fn) {
  const el = button(label, fn);
  el.dataset.fileWrite = '';
  el.disabled = busy || browsing || !online;
  return el;
}

function renderPath() {
  const crumbs = buildPathBreadcrumbs(path);
  const parent = $('path');
  parent.replaceChildren();
  const label = c => c.path === DEFAULT_REMOTE_ROOT ? t('fm.phoneStorage') : c.label;
  const jump = c => button(label(c), () => void navigate(c.path));
  const append = el => {
    if (parent.childElementCount) {
      const chevron = document.createElement('span');
      chevron.textContent = '›'; chevron.setAttribute('aria-hidden','true'); parent.append(chevron);
    }
    parent.append(el);
  };
  const visible = crumbs.length > 3 ? [crumbs[0], null, ...crumbs.slice(-2)] : crumbs;
  for (const c of visible) {
    if (!c) {
      const choose = document.createElement('select');
      choose.setAttribute('aria-label',t('fm.ancestors'));
      choose.add(new Option('…','',true,true)); choose.options[0].disabled = true;
      for (const hidden of crumbs.slice(1,-2)) choose.add(new Option(label(hidden),hidden.path));
      choose.onchange = () => { const dir=choose.value; choose.selectedIndex=0; void navigate(dir); };
      append(choose);
    } else if (c === crumbs.at(-1)) {
      const current = document.createElement('strong'); current.textContent=label(c);
      current.title=path; current.setAttribute('aria-current','location'); append(current);
    } else { const el=jump(c); el.title=c.path; append(el); }
  }
}

async function installPrompt(name) {
  const ticket = generation;
  return await askFileAction({title:t('fm.tabApk'), actionLabel:t('fm.tabApk'),
    message:t('fm.nativeInstallTarget', {file:name, device:deviceName || fingerprint.slice(0, 12)})})
    && online && generation === ticket;
}

function renderEntries() {
  renderPath();
  const filter = $('search').value.toLowerCase();
  const sorted = entries.filter(entry=>String(entry.name).toLowerCase().includes(filter))
    .sort((a,b)=>Number(!!b.isDir)-Number(!!a.isDir)||String(a.name).localeCompare(String(b.name)));
  const list=$('entries');
  list.replaceChildren(...sorted.map(entry => {
    const row = document.createElement('div'); row.className='native-file-row';
    const name = entry.isDir ? button('▸ '+entry.name,()=>void navigate(entry.path))
      : mutation(entry.name,()=>void operate('open',{path:entry.path}));
    name.classList.add('native-file-name'); name.title = entry.name;
    const size=document.createElement('span'); size.className='native-file-size';
    size.textContent=entry.isDir?'':formatBytes(Number(entry.size)||0);
    const more=document.createElement('details'); more.className='file-menu';
    const summary=document.createElement('summary'); summary.textContent='•••';
    summary.setAttribute('aria-label',t('fm.actionsFor',{name:entry.name}));
    const menu=document.createElement('div'); menu.className='file-menu-items';
    const action=(label,fn)=>menu.append(mutation(label,()=>{more.open=false;summary.focus();fn();}));
    if(!entry.isDir){
      action(t('fm.nativeDownload'),()=>void operate('download',{path:entry.path}));
      if(inferApkFormat(entry.path))action(t('fm.tabApk'),async()=>{
        if(await installPrompt(entry.name)) void operate('install',{path:entry.path});
      });
    }
    action(t('fm.nativeRename'),async()=>{
      const ticket = generation;
      const value=await askFileAction({title:t('fm.renamePrompt'),initialName:entry.name,actionLabel:t('fm.nativeRename')});
      if(value&&value!==entry.name&&online&&generation===ticket)void operate('rename',{path:entry.path,name:value},true);
    });
    action(t('fm.nativeDelete'),async()=>{
      const ticket = generation;
      const confirmed=await askFileAction({title:t('fm.nativeDelete'),message:t('fm.deleteConfirmOne',{name:entry.name}),
        actionLabel:t('common.delete'),destructive:true});
      if(confirmed&&online&&generation===ticket)void operate('delete',{path:entry.path},true);
    });
    more.append(summary,menu);
    const reveal=()=>{ for(const other of list.querySelectorAll('.file-menu[open]')) if(other!==more) other.open=false; };
    more.ontoggle=()=>{if(more.open)reveal();};
    more.onkeydown=e=>{if(e.key==='Escape'){e.stopPropagation();more.open=false;summary.focus();}};
    row.oncontextmenu=e=>{e.preventDefault();more.open=true;reveal();summary.focus();};
    row.append(name,size,more);return row;
  }));
  if(!sorted.length && online) {
    const empty=document.createElement('p');empty.textContent=t(filter?'fm.filterEmpty':'fm.folderEmpty');list.append(empty);
  }
}

document.addEventListener('pointerdown',event=>{
  for(const menu of $('entries').querySelectorAll('.file-menu[open]')) {
    if(!menu.contains(event.target)) menu.open=false;
  }
});

async function navigate(destination, {quiet=false}={}) {
  if(!online)return;
  const ticket=++generation;
  browsing=true;controls();
  try{
    const response=await request('list',{path:destination},60000);
    if(!online || ticket!==generation)return;
    if (!Number.isSafeInteger(response.routeEpoch)) throw new Error('File session unavailable');
    routeEpoch=response.routeEpoch;
    const changed=destination!==path;
    path=response.path || destination;
    entries=Array.isArray(response.entries)?response.entries:[];
    if(changed)$('search').value='';
    renderEntries();
    if(!busy && !quiet)status('');
  }catch(err){if(ticket===generation)status(err?.message||t('common.unknownError'),'error');}
  finally{if(ticket===generation){browsing=false;controls();}}
}
async function operate(op,args={},refresh=false) {
  if(!online || busy || browsing || routeEpoch===null || !operations.has(op))return;
  const sourcePath=path, ticket=generation;
  busy=true;controls();status(t('fm.nativeWorking'));
  if(['upload','download','retry'].includes(op))$('tasksPanel').open=true;
  try{
    await request(op,args,24*60*60*1000);
    if(refresh && online && path===sourcePath && ticket===generation) await navigate(sourcePath,{quiet:true});
    if($('status').textContent===t('fm.nativeWorking'))status(t('fm.nativeDone'));
  }catch(error){status(error?.message||t('common.unknownError'),'error');}
  finally{busy=false;controls();void refreshTasks();}
}
async function refreshTasks() {
  if(!$('tasksPanel').open || !channel) return;
  try {
    const tasks=await request('tasks',{},5000);
    $('tasks').replaceChildren(...tasks.map(task=>{
      const row=document.createElement('div');row.className='native-file-task';
      const title=document.createElement('strong');title.textContent=(task.direction==='upload'?'↑ ':'↓ ')+task.name;
      const detail=document.createElement('small');
      detail.textContent=t('fm.task.'+task.state)+' · '+formatBytes(task.bytes)+' / '+formatBytes(task.total);
      const progress=document.createElement('progress');progress.max=Math.max(1,task.total);progress.value=task.state==='completed'?progress.max:task.bytes;
      row.append(title,detail,progress);
      if(['interrupted','failed'].includes(task.state)) {
        const retry=button(t('fm.taskRetry'),()=>{
          if(!online || busy)return;
          if(task.direction==='upload'){retryId=task.id;$('retryFile').click();}
          else void operate('retry',{id:task.id});
        });
        retry.disabled=!online||busy;row.append(retry);
      }
      return row;
    }));
  } catch {}
}
let pingRunning=false;
async function ping() {
  if(pingRunning)return;pingRunning=true;
  try {
    const state=await request('ping',{},5000);
    const before=online; online=state.online;
    if(state.name){deviceName=state.name; $('deviceName').textContent=deviceName;}
    if (online && (!before || (routeEpoch===null && !browsing) || (routeEpoch!==null && routeEpoch!==state.routeEpoch))) {
      generation++; routeEpoch=null; browsing=false; entries=[]; renderEntries(); void navigate(path);
    }
    if(!online && before){generation++;routeEpoch=null;browsing=false;entries=[];renderEntries();}
    controls();void refreshTasks();
  } catch {
    if(online){generation++;routeEpoch=null;browsing=false;entries=[];online=false;renderEntries();}
    controls();status(t('fm.notConnectedBanner'),'error');
    // The original main window may have exited or reloaded. Do not
    // leave a child UI busy for a whole day waiting for a dead broker.
    for(const [id,waiter] of pending) {
      clearTimeout(waiter.timer);pending.delete(id);
      waiter.reject(new Error('File window connection lost; verify the original task before retrying'));
    }
  }
  finally {pingRunning=false;}
}
const desktop = new OpalDesktopBridge();
bindNativeFileExit({
  doc: document, button: $('closeFileWindow'),
  closeWindow: () => desktop.enabled ? desktop.closeCurrentWindow() : window.close(),
  onError: () => status(t('common.unknownError'), 'error'),
});
$('up').onclick=()=>void navigate(getParentRemotePath(path));
$('refresh').onclick=()=>void navigate(path);
$('mkdir').onclick=async()=>{
  const ticket=generation, directory=path;
  const name=await askFileAction({title:t('fm.mkdirPrompt'),initialName:'',actionLabel:t('fm.mkdirBtn')});
  if(name&&online&&generation===ticket)void operate('mkdir',{path:directory,name},true);
};
function capturePicker() { return {generation,routeEpoch,path}; }
function validPicker(target) { return target && online && generation===target.generation && routeEpoch===target.routeEpoch; }
$('upload').onclick=()=>{uploadSelection=capturePicker();$('uploadFile').click();};
$('apk').onclick=()=>{apkSelection=capturePicker();$('apkFile').click();};
$('uploadFile').onchange=event=>{const file=event.target.files?.[0], target=uploadSelection;uploadSelection=null;event.target.value='';if(file&&validPicker(target))void operate('upload',{path:target.path,file},true);};
$('apkFile').onchange=async event=>{const file=event.target.files?.[0],target=apkSelection;apkSelection=null;event.target.value='';if(file&&validPicker(target)&&await installPrompt(file.name))void operate('apk',{file});};
$('retryFile').onchange=event=>{const file=event.target.files?.[0],id=retryId;retryId=null;event.target.value='';if(file&&id)void operate('retry',{id,file},true);};
$('search').oninput=renderEntries;
$('tasksPanel').ontoggle=()=>void refreshTasks();
onLocaleChange(() => {
  applyDocumentI18n();
  if(deviceName) $('deviceName').textContent=deviceName;
  $('search').placeholder = t('fm.searchPlaceholder');
  renderEntries();
  controls();
});
watchLanguageResources();
controls();void ping();
const timer=setInterval(()=>void ping(),2500);
window.addEventListener('pagehide',()=>{
  clearInterval(timer);if(channel){channel.postMessage({op:'close'});channel.close();}
});
