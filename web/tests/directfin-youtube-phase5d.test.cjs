const test=require('node:test');const assert=require('node:assert/strict');const fs=require('node:fs');const path=require('node:path');const {load}=require('./load.cjs');
const transport=load('lib/youtube/directfinTransport.ts'),account=load('lib/youtube/directfinAccount.ts');
const origin='https://directfin.example.test',key='dfiv.'+'a'.repeat(32)+'.'+'b'.repeat(64),id='abcdefghijk',channel='UC'+'a'.repeat(22),playlist='IVPLdf'+'b'.repeat(32),entry='c'.repeat(32),lease='d'.repeat(32);
const plain=v=>JSON.parse(JSON.stringify(v));
test('browser account requests use fixed routes, method-specific bodies, header key and no cookies',async()=>{
 const requests=[];const c=new transport.DirectfinYoutubeTransport(origin,key,async(url,init)=>{assert.equal(url.origin,origin);assert.ok(url.pathname.startsWith('/api/v1/browser/account/'));assert.ok(!url.href.includes(key));assert.equal(init.headers['X-Directfin-API-Key'],key);assert.equal(init.headers['X-Directfin-Browser-Account'],'1');assert.equal(init.credentials,'omit');assert.equal(init.redirect,'error');assert.equal(init.cache,'no-store');assert.equal(init.referrerPolicy,'no-referrer');assert.equal(init.headers.Authorization,undefined);assert.equal(init.headers.Cookie,undefined);requests.push([url.pathname.slice('/api/v1/browser/account/'.length)+url.search,init.method,init.body===undefined?null:JSON.parse(init.body)]);return new Response(null,{status:204});});
 await c.accountHistory(2);await c.accountHistoryAdd(id);await c.accountHistoryRemove(id);await c.accountHistoryClear();await c.accountProgress(id,false);await c.accountProgress(id,true);await c.accountProgressWrite(id,{positionMs:123,durationMs:1000,lease,sequence:1});await c.accountSubscriptions();await c.accountSubscribe(channel,true);await c.accountSubscribe(channel,false);await c.accountFeed(3);await c.accountPlaylists();await c.accountPlaylist(playlist);await c.accountPlaylistCreate(' test ');await c.accountPlaylistRename(playlist,'new');await c.accountPlaylistDelete(playlist);await c.accountPlaylistAdd(playlist,id);await c.accountPlaylistRemove(playlist,entry);await c.accountWatchLater();await c.accountWatchLaterSet(id,true);await c.accountWatchLaterSet(id,false);
 assert.deepEqual(requests,[['history?page=2&max_results=25','GET',null],['history/'+id,'POST',null],['history/'+id,'DELETE',null],['history','DELETE',null],['history/'+id+'/progress','GET',null],['history/'+id+'/progress','POST',null],['history/'+id+'/progress','PUT',{positionMs:123,durationMs:1000,lease,sequence:1}],['subscriptions','GET',null],['subscriptions/'+channel,'POST',null],['subscriptions/'+channel,'DELETE',null],['feed?page=3&max_results=25','GET',null],['playlists','GET',null],['playlists/'+playlist,'GET',null],['playlists','POST',{title:'test',privacy:'private'}],['playlists/'+playlist,'PATCH',{title:'new'}],['playlists/'+playlist+'?remote_only=true','DELETE',null],['playlists/'+playlist+'/videos','POST',{videoId:id}],['playlists/'+playlist+'/videos/'+entry,'DELETE',null],['watch_later','GET',null],['watch_later/'+id,'PUT',null],['watch_later/'+id,'DELETE',null]]);
});
test('account route inputs reject path injection, local IDs and invalid progress before network',()=>{
 const c=new transport.DirectfinYoutubeTransport(origin,key,async()=>{assert.fail('unexpected fetch');});
 for(const fn of [()=>c.accountHistoryAdd('../login'),()=>c.accountWatchLaterSet('dfabcdefghB',true),()=>c.accountSubscribe('UC/../history',true),()=>c.accountPlaylist('../login'),()=>c.accountPlaylistRemove(playlist,'../history'),()=>c.accountPlaylistCreate('bad\nname'),()=>c.accountProgressWrite(id,{positionMs:100,durationMs:10,lease,sequence:1}),()=>c.accountProgressWrite(id,{positionMs:0,durationMs:100,lease:'bad',sequence:1})])assert.throws(fn);
});
test('account error responses expose status but never raw response secrets',async()=>{
 for(const status of [401,403,409,429,503]){const c=new transport.DirectfinYoutubeTransport(origin,key,async()=>new Response(key,{status}));await assert.rejects(c.accountHistory(),e=>!e.message.includes(key)&&(status===409?e.message.includes('session changed'):e.message.includes(String(status))));}
 const c=new transport.DirectfinYoutubeTransport(origin,key,async()=>new Response('<html/>',{headers:{'Content-Type':'text/html'}}));await assert.rejects(c.accountHistory(),/Unexpected account response type/);
});
test('history, playlists, feed and subscription parsers preserve IDs and reject synthetic video rows',()=>{
 assert.deepEqual(plain(account.accountHistoryIds([id,'dfabcdefghB','../login'])),[id]);
 assert.deepEqual(plain(account.accountVideos({videos:[{videoId:id,title:'Title',author:'Author',indexId:entry,authorId:channel},{videoId:'dfabcdefghB'}]})),[{id,title:'Title',author:'Author',entryId:entry,authorId:channel}]);
 assert.deepEqual(plain(account.accountPlaylists([{playlistId:playlist,title:'List',videoCount:2},{playlistId:'bad',title:'No'}])),[{id:playlist,title:'List',count:2}]);
 assert.deepEqual(plain(account.accountSubscriptions([{authorId:channel,author:'Channel'},{authorId:'bad',author:'No'}])),[{id:channel,title:'Channel'}]);
 assert.throws(()=>account.accountVideos([]));
});
test('resume parser and progress samples validate lease, timestamp and sequence',()=>{
 assert.equal(account.accountPosition({positionMs:42000}),42);assert.equal(account.accountPosition({positionMs:-1}),0);assert.equal(account.accountLease({lease}),lease);assert.equal(account.accountLease({lease:'bad'}),null);
 assert.deepEqual(plain(account.progressSample(42.5,100,lease,3)),{positionMs:42500,durationMs:100000,lease,sequence:3});assert.equal(account.progressSample(1,Infinity,lease,1),null);assert.equal(account.progressSample(1,10,lease,0),null);assert.equal(account.progressSample(11,10,lease,1).positionMs,10000);
});
test('account UI uses adult gating, scoped aborts, shared details and player, with lease-based progress',()=>{
 const read=p=>fs.readFileSync(path.join(__dirname,'..',p),'utf8');const search=read('components/youtube/DirectfinSearch.tsx'),actions=read('components/youtube/DirectfinAccountActions.tsx'),player=read('components/youtube/DirectfinPlayer.tsx'),progress=read('components/youtube/useDirectfinProgress.ts');
 assert.match(search,/!kids&&client&&<nav/);assert.match(search,/kids\|\|tab==='Search'/);assert.match(actions,/!activeProfile\|\|activeProfile.isKidsProfile/);assert.match(player,/useDirectfinProgress\(client,video.id,!!activeProfile&&!kids/);assert.match(progress,/node.addEventListener\('playing',playing\)/);assert.match(progress,/accountProgress\(id,true,c.signal\)/);assert.match(progress,/sequence:\+\+seq/);assert.match(progress,/send\(true\);c.abort\(\)/);assert.match(search,/accountPlaylistRemove\(listId,video.entryId!/);assert.doesNotMatch(actions+progress,/localStorage|console\.|X-Directfin-API-Key/);
});
test('playback hook resumes, starts history only on playing, writes increasing leases and flushes on cleanup',async()=>{
 const listeners=new Map(),winListeners=new Map(),writes=[],resume={current:{time:0,play:true}};let cleanup,history=0,start=0,lookup=0;
 const node={currentTime:0,duration:100,readyState:4,paused:false,seeking:false,addEventListener:(n,f)=>listeners.set(n,f),removeEventListener:n=>listeners.delete(n)};
 const win={setTimeout,clearTimeout,setInterval:()=>1,clearInterval:()=>{},addEventListener:(n,f)=>winListeners.set(n,f),removeEventListener:n=>winListeners.delete(n)};
 const hook=load('components/youtube/useDirectfinProgress.ts',{react:{useRef:v=>({current:v}),useEffect:f=>{cleanup=f();}},'@/lib/youtube/directfinAccount':account},{window:win});
 const client={accountProgress:async(id,begin)=>{if(begin){start++;return {lease};}lookup++;return {positionMs:12000};},accountHistoryAdd:async()=>{history++;},accountProgressWrite:async(id,p)=>{writes.push(plain(p));}};
 const initial=hook.useDirectfinProgress(client,id,true,{current:node},resume);await initial.current;assert.equal(lookup,1);assert.equal(resume.current.time,12);assert.equal(history,0);assert.equal(start,0);
 node.currentTime=12;listeners.get('playing')();await new Promise(setImmediate);assert.equal(history,1);assert.equal(start,1);assert.equal(writes[0].sequence,1);assert.equal(writes[0].positionMs,12000);
 node.currentTime=23;listeners.get('timeupdate')();listeners.get('pause')();await new Promise(setImmediate);assert.equal(writes.at(-1).positionMs,23000);
 node.currentTime=29;listeners.get('timeupdate')();cleanup();await new Promise(setImmediate);assert.equal(writes.at(-1).positionMs,29000);assert.equal(writes.at(-1).sequence,3);assert.equal(listeners.size,0);assert.equal(winListeners.size,0);
 hook.useDirectfinProgress(client,id,false,{current:node},resume);assert.equal(lookup,1);assert.equal(listeners.size,0);
});
