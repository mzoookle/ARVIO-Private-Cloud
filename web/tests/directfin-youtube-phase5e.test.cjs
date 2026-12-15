const test=require('node:test');const assert=require('node:assert/strict');const fs=require('node:fs');const path=require('node:path');const {load}=require('./load.cjs');
const kid=load('lib/youtube/directfinKids.ts');const plain=v=>JSON.parse(JSON.stringify(v));
const id='abcdefghijk',channel='UC'+'a'.repeat(22),video={id,title:'Video',author:'Channel'};
function storage(){const entries=new Map();return {getItem:k=>entries.get(k)??null,setItem:(k,v)=>entries.set(k,v),entries};}
test('kid libraries are device-, account- and profile-scoped; metadata only',()=>{
 const a=storage(),b=storage();const k=kid.kidsLibraryKey('account','child');
 kid.updateKidsLibrary(a,k,lib=>kid.startKidsHistory(lib,{...video,key:'secret',url:'https://example.test'},'one'));
 kid.updateKidsLibrary(a,k,lib=>kid.setKidsSubscription(lib,channel,'Channel',true));
 const raw=a.getItem(k);assert.ok(!raw.includes('secret')&&!raw.includes('https://'));
 for(const key of [kid.kidsLibraryKey('account','other'),kid.kidsLibraryKey('other','child'),kid.kidsLibraryKey(undefined,'child')])assert.deepEqual(plain(kid.decodeKidsLibrary(a.getItem(key))),{history:[],subscriptions:[]});
 assert.deepEqual(plain(kid.decodeKidsLibrary(b.getItem(k))),{history:[],subscriptions:[]});
 assert.equal(kid.decodeKidsLibrary(raw).subscriptions[0].id,channel);
 assert.equal(kid.decodeKidsLibrary(raw).history[0].id,id);
});
test('local resume rejects old playback sessions and never resurrects deleted history',()=>{
 let lib=kid.startKidsHistory(kid.decodeKidsLibrary(null),video,'old');lib=kid.checkpointKidsHistory(lib,id,'old',42,100);assert.equal(lib.history[0].position,42);
 lib=kid.startKidsHistory(lib,video,'new');assert.equal(lib.history[0].position,42);
 assert.equal(kid.checkpointKidsHistory(lib,id,'old',99,100),lib);
 lib=kid.checkpointKidsHistory(lib,id,'new',150,100);assert.equal(lib.history[0].position,100);
 lib=kid.checkpointKidsHistory(lib,id,'new',100,100,true);assert.equal(lib.history[0].position,0);
 lib={...lib,history:[]};assert.equal(kid.checkpointKidsHistory(lib,id,'new',45,100),lib);
});
test('child subscriptions and history reject malformed IDs and deduplicate',()=>{
 let lib=kid.decodeKidsLibrary('{');lib=kid.setKidsSubscription(lib,'../bad','Bad',true);assert.equal(lib.subscriptions.length,0);
 lib=kid.setKidsSubscription(lib,channel,'Channel',true);lib=kid.setKidsSubscription(lib,channel,'Other',true);assert.equal(lib.subscriptions.length,1);
 lib=kid.setKidsSubscription(lib,channel,'Channel',false);assert.equal(lib.subscriptions.length,0);
 assert.equal(kid.startKidsHistory(lib,{...video,id:'dfabcdefghB'},'s'),lib);
});
test('kids quality, codec and captions persist without modifying adult defaults or auto-skip',()=>{
 const localStorage=storage();const f=load('lib/youtube/directfinFeatures.ts',{}, {localStorage});
 const adult={height:1080,codec:'VP9',caption:'en',autoSkip:false};f.saveDirectfinPlayerDefaults('a','adult',false,adult);
 assert.deepEqual(plain(f.readKidsDirectfinPlayerDefaults('a','child','adult')),adult);
 f.saveKidsDirectfinPlayerDefaults('a','child',{height:720,codec:'H.264',caption:'fr',autoSkip:true});
 assert.deepEqual(plain(f.readKidsDirectfinPlayerDefaults('a','child','adult')),{height:720,codec:'H.264',caption:'fr',autoSkip:false});
 assert.deepEqual(plain(f.readDirectfinPlayerDefaults('a','adult')),adult);
 assert.deepEqual(plain(f.readKidsDirectfinPlayerDefaults('a','other','adult')),adult);
 assert.equal(f.readKidsDirectfinPlayerDefaults('other','child','adult').height,null);
});
test('standalone kids playback preferences cannot overwrite shared defaults or enable comments',()=>{
 const localStorage=storage();const f=load('lib/youtube/playbackDefaults.ts',{}, {window:{},localStorage});
 const adult={startFullscreen:false,quality:1080,showComments:true};f.saveYoutubePlaybackDefaults(adult);
 const scope={account:'a',profile:'child'};f.saveScopedYoutubePlaybackDefaults({startFullscreen:true,quality:720,showComments:true},false,scope);
 assert.deepEqual(plain(f.readScopedYoutubePlaybackDefaults(scope)),{startFullscreen:true,quality:720,showComments:false});
 assert.deepEqual(plain(f.readYoutubePlaybackDefaults()),adult);
 assert.equal(f.readScopedYoutubePlaybackDefaults({account:'b',profile:'child'}).quality,1080);
});
test('local playback hook starts on playing, resumes, flushes and removes listeners',()=>{
 const local=storage(),k=kid.kidsLibraryKey('a','child');kid.updateKidsLibrary(local,k,l=>kid.checkpointKidsHistory(kid.startKidsHistory(l,video,'previous'),id,'previous',25,100));
 let cleanup;const listeners=new Map(),winListeners=new Map();const resume={current:{time:0,play:true}};
 const node={currentTime:25,duration:100,readyState:4,paused:false,addEventListener:(n,f)=>listeners.set(n,f),removeEventListener:n=>listeners.delete(n)};
 const win={setInterval:()=>1,clearInterval:()=>{},addEventListener:(n,f)=>winListeners.set(n,f),removeEventListener:n=>winListeners.delete(n)};
 const localApi={readKidsLibrary:key=>kid.decodeKidsLibrary(local.getItem(key)),editKidsLibrary:(key,edit)=>kid.updateKidsLibrary(local,key,edit)};
 const hook=load('components/youtube/useDirectfinKidsProgress.ts',{react:{useEffect:f=>{cleanup=f();}},'@/lib/youtube/directfinKids':kid,'@/lib/youtube/useDirectfinKids':localApi},{window:win});
 hook.useDirectfinKidsProgress('a','child',video,true,{current:node},resume);assert.equal(resume.current.time,25);assert.equal(localApi.readKidsLibrary(k).history[0].session,'previous');
 listeners.get('playing')();node.currentTime=39;listeners.get('timeupdate')();listeners.get('pause')();assert.equal(localApi.readKidsLibrary(k).history[0].position,39);
 node.currentTime=43;listeners.get('timeupdate')();cleanup();assert.equal(localApi.readKidsLibrary(k).history[0].position,43);assert.equal(listeners.size,0);assert.equal(winListeners.size,0);
});
test('child UI uses only metadata and local operations; settings use shared Settings controls',()=>{
 const read=p=>fs.readFileSync(path.join(__dirname,'..',p),'utf8');
 const search=read('components/youtube/DirectfinSearch.tsx'),actions=read('components/youtube/DirectfinAccountActions.tsx'),player=read('components/youtube/DirectfinPlayer.tsx');
 const child=search.slice(search.indexOf('function KidsLibrary'))+actions.slice(actions.indexOf('function KidsActions'))+read('components/youtube/useDirectfinKidsProgress.ts');
 assert.doesNotMatch(child,/client\.account\w+\(|mutateCloudPayload|pullRawPayload/);assert.match(player,/useDirectfinProgress\(client,video.id,!!activeProfile&&!kids/);assert.match(player,/useDirectfinKidsProgress\(accountId,profileId,video,kids/);
 const settings=read('components/settings/sections/YoutubeInstances.tsx');for(const token of ['<Segmented','<ScopeBadge','st-form','st-input','st-status'])assert.ok(settings.includes(token));assert.doesNotMatch(settings,/className="yt-|subsequent updates/);
 const standalone=read('components/youtube/YoutubeScreen.tsx');assert.match(standalone,/useYoutubeLibrary\(accountId,profileId,kids\)/);assert.match(standalone,/saveYoutubeCheckpoint\(accountId,profileId,playing,sample,first,kids\)/);
});
