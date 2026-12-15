const test=require('node:test');const assert=require('node:assert/strict');const {load}=require('./load.cjs');
const provider=load('lib/youtube/provider.ts'),library=load('lib/youtube/library.ts',{'./provider':provider}),playback=load('lib/youtube/playbackHistory.ts'),accountApi=load('lib/youtube/directfinAccount.ts');
const id='abcdefghijk',channel='UC'+'a'.repeat(22),wire={videoId:id,title:'Video',author:'Channel',lengthSeconds:100,liveNow:false,resumePositionMs:25000,resumeDurationMs:100000};
const video=provider.parseYoutubeVideo(wire),plain=v=>JSON.parse(JSON.stringify(v)),flush=()=>new Promise(resolve=>setImmediate(resolve));
function fixture(){
 const auth={session:{userId:'a'}},local=new Map(),root={profileSettingsById:{child:{youtubeHistoryJson:JSON.stringify({history:[wire]}),youtubeSubscriptionsJson:JSON.stringify({subscriptions:[{id:channel,name:'Channel'}]})},adult:{youtubeHistoryJson:JSON.stringify({history:[{...wire,resumePositionMs:80000}]}),youtubeSubscriptionsJson:JSON.stringify({subscriptions:[]})},other:{}}};let reads=0,writes=0,events=0;
 const effects=[];const react={useState:init=>[typeof init==='function'?init():init,()=>{}],useRef:v=>({current:v}),useEffect:f=>effects.push(f())};
 const window={localStorage:{getItem:k=>local.get(k)??null,setItem:(k,v)=>local.set(k,v)},dispatchEvent:()=>events++,setInterval:()=>1,clearInterval:()=>{},addEventListener:()=>{},removeEventListener:()=>{}};
 const sync=load('lib/youtube/sync.ts',{react,'../cloud':{pullRawPayload:async()=>{reads++;return structuredClone(root)},mutateCloudPayload:async(a,fn)=>{writes++;fn(root)}},'../store/clients':{authClient:auth},'./config':{},'./provider':provider,'./library':library,'./playbackHistory':playback},{window,Event});
 return {sync,auth,root,local,window,effects,counts:()=>({reads,writes,events})};
}
test('Android-shaped history and subscriptions are read from the signed-in child only; checkpoint uses existing Cloud fields',async()=>{
 const f=fixture(),before=JSON.stringify(f.root.profileSettingsById.adult);
 const lib=await f.sync.readYoutubePlaybackLibrary('a','child');assert.equal(lib.history[0].resumePositionMs,25000);assert.equal(lib.subscriptions[0].name,'Channel');
 assert.equal(await f.sync.saveYoutubeCheckpoint('a','child',video,{positionMs:39000,durationMs:100000},true),true);
 const saved=JSON.parse(f.root.profileSettingsById.child.youtubeHistoryJson).history[0];assert.equal(saved.videoId,id);assert.equal(saved.resumePositionMs,39000);assert.equal(saved.resumeDurationMs,100000);assert.equal(JSON.stringify(f.root.profileSettingsById.adult),before);assert.equal(library.readLibrary(f.root,'other').history.length,0);assert.equal(f.local.size,0);
 assert.ok(f.root.fieldUpdatedAt['p:child:youtubeHistoryJson']>0);assert.doesNotMatch(JSON.stringify(f.root),/directfin|https:\/\/|apiKey/);
});
test('kids library edits use the same field stamps and preserve other profile fields',async()=>{
 const f=fixture(),adult=JSON.stringify(f.root.profileSettingsById.adult);
 const hook=f.sync.useYoutubeLibrary('a','child');await flush();
 await hook.edit('subscriptions',lib=>({...lib,subscriptions:[]}));assert.deepEqual(plain(library.readLibrary(f.root,'child').subscriptions),[]);assert.equal(library.readLibrary(f.root,'child').history[0].resumePositionMs,25000);
 await hook.edit('subscriptions',lib=>({...lib,subscriptions:[...lib.subscriptions,{id:channel,name:'Channel'}]}));assert.equal(library.readLibrary(f.root,'child').subscriptions[0].name,'Channel');
 await hook.edit('history',lib=>({...lib,history:[]}));assert.equal(library.readLibrary(f.root,'child').history.length,0);assert.equal(JSON.stringify(f.root.profileSettingsById.adult),adult);
 assert.ok(f.root.fieldUpdatedAt['p:child:youtubeSubscriptionsJson']>0);assert.equal(f.local.size,0);
 // Subsequent checkpoints do not recreate history removed on another client.
 await f.sync.saveYoutubeCheckpoint('a','child',video,{positionMs:60000},false);assert.equal(library.readLibrary(f.root,'child').history.length,0);
 f.effects.forEach(cleanup=>cleanup?.());
});
test('guest library remains local; account changes and deleted profiles cannot write',async()=>{
 const f=fixture();assert.equal(await f.sync.saveYoutubeCheckpoint(undefined,'guest',video,{positionMs:12000},true),true);assert.equal((await f.sync.readYoutubePlaybackLibrary(undefined,'guest')).history[0].resumePositionMs,12000);assert.equal((await f.sync.readYoutubePlaybackLibrary(undefined,'other')).history.length,0);assert.equal(f.counts().writes,0);
 f.root.deletedProfileIds=['child'];assert.equal(await f.sync.saveYoutubeCheckpoint('a','child',video,{positionMs:39000},true),false);await assert.rejects(f.sync.readYoutubePlaybackLibrary('a','child'),/deleted/);
 f.auth.session={userId:'other'};assert.equal(await f.sync.saveYoutubeCheckpoint('a','adult',video,{positionMs:39000},true),false);await assert.rejects(f.sync.readYoutubePlaybackLibrary('a','adult'),/Account changed/);
});
test('kids player waits for Cloud resume, starts only on playing, flushes and cleans up',async()=>{
 const f=fixture();let cleanup;const listeners=new Map(),winListeners=new Map(),resume={current:{time:0,play:true}};
 const node={currentTime:25,duration:100,readyState:4,paused:false,addEventListener:(n,fn)=>listeners.set(n,fn),removeEventListener:n=>listeners.delete(n)};
 const window={setTimeout,clearTimeout,setInterval:()=>1,clearInterval:()=>{},addEventListener:(n,fn)=>winListeners.set(n,fn),removeEventListener:n=>winListeners.delete(n)};
 const hook=load('components/youtube/useDirectfinKidsProgress.ts',{react:{useEffect:fn=>{cleanup=fn();},useRef:v=>({current:v}),useState:v=>[v,()=>{}]},'@/lib/youtube/sync':f.sync,'@/lib/youtube/playbackHistory':playback,'@/lib/youtube/directfinAccount':accountApi},{window});
 const result=hook.useDirectfinKidsProgress('a','child',video,true,{current:node},resume);await result.initial.current;assert.equal(resume.current.time,25);assert.equal(f.counts().writes,0);
 listeners.get('playing')();await flush();node.currentTime=39;listeners.get('timeupdate')();listeners.get('pause')();await flush();assert.equal(library.readLibrary(f.root,'child').history[0].resumePositionMs,39000);
 node.currentTime=43;listeners.get('timeupdate')();cleanup();await flush();assert.equal(library.readLibrary(f.root,'child').history[0].resumePositionMs,43000);assert.equal(listeners.size,0);assert.equal(winListeners.size,0);
});
test('failed Cloud reads do not block kids playback or silently write a local library',async()=>{
 const f=fixture();const messages=[],listeners=new Map(),resume={current:{time:0,play:true}};let cleanup,writeCalls=0;
 const node={currentTime:0,duration:100,readyState:4,paused:false,ended:false,addEventListener:(n,fn)=>listeners.set(n,fn),removeEventListener:n=>listeners.delete(n)};
 const window={setTimeout,clearTimeout,setInterval:()=>1,clearInterval:()=>{},addEventListener:()=>{},removeEventListener:()=>{}};
 const sync={readYoutubePlaybackLibrary:async()=>{throw Error('offline')},saveYoutubeCheckpoint:async()=>{writeCalls++;return false;}};
 const hook=load('components/youtube/useDirectfinKidsProgress.ts',{react:{useEffect:fn=>{cleanup=fn();},useRef:v=>({current:v}),useState:v=>[v,x=>messages.push(x)]},'@/lib/youtube/sync':sync,'@/lib/youtube/playbackHistory':playback,'@/lib/youtube/directfinAccount':accountApi},{window});
 const result=hook.useDirectfinKidsProgress('a','child',video,true,{current:node},resume);await result.initial.current;assert.equal(resume.current.time,0);assert.equal(writeCalls,0);assert.ok(messages.some(m=>m.includes('playback continues')));
 listeners.get('playing')();await flush();assert.equal(writeCalls,1);assert.ok(messages.some(m=>m.includes('Could not save')));assert.equal(f.local.size,0);cleanup();await flush();
});
