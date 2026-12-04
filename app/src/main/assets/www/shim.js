/* Polyfill chrome.* API для WebView-версии расширения.
   storage.local поддержан через window.YMBridge (SharedPreferences в Kotlin).
   runtime.sendMessage ретранслируется в YMEngine.handle через Kotlin. */
(function(){
'use strict';
if(window.chrome&&window.chrome.__ymShim)return;
const RUNTIME_ID='ym-uns-android';
const EXT_URL='https://ym-uns.local/';
const mem={};
try{
  const raw=JSON.parse(window.YMBridge.prefsAll()||'{}');
  for(const k of Object.keys(raw)){try{mem[k]=JSON.parse(raw[k])}catch{mem[k]=raw[k]}}
}catch(e){}
const onChangedListeners=new Set();
const runtimeListeners=new Set();
let seq=0;
const pending=new Map();
function pick(keys){
  if(keys===undefined)return Object.assign({},mem);
  if(typeof keys==='string')return mem[keys]===undefined?{}:{[keys]:mem[keys]};
  if(Array.isArray(keys)){const o={};for(const k of keys)if(mem[k]!==undefined)o[k]=mem[k];return o}
  if(keys&&typeof keys==='object'){const o={};for(const k of Object.keys(keys))o[k]=mem[k]!==undefined?mem[k]:keys[k];return o}
  return {};
}
function notify(changes){
  if(!Object.keys(changes).length)return;
  queueMicrotask(()=>{for(const cb of onChangedListeners){try{cb(changes,'local')}catch(e){}}});
}
const storageLocal={
  get(keys){return Promise.resolve(pick(keys))},
  set(obj){
    const changes={};
    for(const k of Object.keys(obj||{})){mem[k]=obj[k];changes[k]={newValue:obj[k]};try{YMBridge.prefsSet(k,JSON.stringify(obj[k]))}catch(e){}}
    notify(changes);return Promise.resolve()
  },
  remove(keys){
    const list=Array.isArray(keys)?keys:[keys],changes={};
    for(const k of list){if(k in mem){delete mem[k];changes[k]={newValue:undefined};try{YMBridge.prefsRemove(k)}catch(e){}}}
    notify(changes);return Promise.resolve()
  }
};
function sendMessage(msg){
  return new Promise(resolve=>{
    const id=++seq;
    pending.set(id,resolve);
    const timer=setTimeout(()=>{if(pending.delete(id))resolve({ok:false,error:'timeout'})},120000);
    pending.set(id,r=>{clearTimeout(timer);resolve(r)});
    try{YMBridge.dispatch(String(id),JSON.stringify(msg||{}))}
    catch(e){pending.delete(id);clearTimeout(timer);resolve({ok:false,error:'bridge unavailable'})}
  });
}
window.__ymResolve=function(id,json){
  const r=pending.get(Number(id));if(r){pending.delete(Number(id));try{r(JSON.parse(json))}catch{r({ok:false})}}
};
window.__ymEngineReply=function(id,msgJson){
  let msg;try{msg=JSON.parse(msgJson)}catch{window.__ymResolve(id,'{"ok":false}');return}
  Promise.resolve().then(()=>YMEngine.handle(msg)).then(r=>window.__ymResolve(id,JSON.stringify(r))).catch(()=>window.__ymResolve(id,'{"ok":false,"error":"engine"}'));
};
/* Детект аудио: play/pause на любых <audio>/<video>, включая shadow DOM.
   Докладывает состояние в Kotlin -> foreground-сервис для фонового звука.
   Парсит название трека из плеера Яндекса. */
(function(){
  try{
    const media=new Set();let last='',timer=null;
    const op=HTMLMediaElement.prototype.play, os=HTMLMediaElement.prototype.pause;
    function sync(){
      if(timer)return;
      timer=setTimeout(()=>{timer=null;
        const p=[...media].some(m=>m.isConnected!==false&&!m.paused&&!m.ended&&!m.error);
        const s=p?'playing':'paused';
        if(s!==last){last=s;try{YMBridge.audioState(s)}catch(e){}}
        if(p)syncTrack();
      },400);
    }
    function syncTrack(){
      try{
        const titleEl=document.querySelector('[class*="PlayerBarTrackName"],[class*="player-bar-track"],[data-testid="player-bar-track"]');
        const text=titleEl?.textContent||'';
        const parts=text.split('—');
        const track=parts[0]?.trim()||'';
        const artist=parts[1]?.trim()||'';
        if(track||artist)try{YMBridge.trackInfo(track,artist)}catch(e){}
      }catch(e){}
    }
    HTMLMediaElement.prototype.play=function(...args){
      media.add(this);
      try{this.addEventListener('ended',sync);this.addEventListener('emptied',sync);this.addEventListener('error',sync)}catch(e){}
      const r=op.apply(this,args);
      if(r&&typeof r.finally==='function')r.finally(sync);else sync();
      return r;
    };
    HTMLMediaElement.prototype.pause=function(...args){
      const r=os.apply(this,args);sync();return r;
    };
    setInterval(()=>{for(const m of media)if(m.paused&&m.ended)media.delete(m)},30000);
  }catch(e){}
})();
window.__ymRuntimeMsg=function(msg,sender){
  const fake=sender||{id:RUNTIME_ID,url:EXT_URL+'popup.html'};
  for(const cb of runtimeListeners){try{cb(msg,fake,r=>{})}catch(e){}}
};
const chromeShim={
  __ymShim:true,
  runtime:{
    id:RUNTIME_ID,
    getURL:p=>EXT_URL+String(p||''),
    sendMessage,
    onMessage:{addListener(cb){if(typeof cb==='function')runtimeListeners.add(cb)}}
  },
  storage:{
    local:storageLocal,
    onChanged:{addListener(cb){if(typeof cb==='function')onChangedListeners.add(cb)}}
  }
};
try{Object.defineProperty(window,'chrome',{value:chromeShim,configurable:true,writable:false})}
catch(e){window.chrome=chromeShim}
})();
