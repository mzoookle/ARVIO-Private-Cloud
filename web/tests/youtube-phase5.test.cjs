const test=require('node:test');
const assert=require('node:assert/strict');
const {load}=require('./load.cjs');
const provider=load('lib/youtube/provider.ts',{}, {fetch});
const library=load('lib/youtube/library.ts',{'./provider':provider});
const feed=load('lib/youtube/feed.ts',{'./library':library});
const access=load('lib/youtube/access.ts');
const plain=x=>JSON.parse(JSON.stringify(x));
const origin='https://invidious.example.net';
const videoId='aBc123_-XyZ', channelId='UC'+'A'.repeat(22);
const wire={videoId,title:'Test',author:'Channel',lengthSeconds:125,liveNow:false,authorId:channelId,published:1796600000};
const video=provider.parseYoutubeVideo(wire);
const signed='https://r1.googlevideo.com/videoplayback?sig=a%2Bb&x=1';
const format=(url=signed,qualityLabel='720p',type='video/mp4; codecs="avc1.42001E, mp4a.40.2"')=>({url,qualityLabel,type});

test('Android metadata and library wire format round trip without media URLs',()=>{
  const data=library.emptyLibrary(); data.history=[{...video,streamUrl:signed}];data.subscriptions=[{id:channelId,name:'Channel'}];data.watchLater=[video];data.playlists=[{id:'uuid',name:'Favorites',videos:[video]}];
  const root={profileSettingsById:{p:{unrelated:'keep'},other:{untouched:true}},fieldUpdatedAt:{'g:accentColor':10}};
  for(const f of Object.keys(library.fields)) library.writeField(root,'p',f,data,100);
  const json=JSON.parse(root.profileSettingsById.p.youtubeHistoryJson);
  assert.deepEqual(json,{subscriptions:[],history:[wire],watchLater:[],playlists:[]});
  assert.ok(!JSON.stringify(root).includes('googlevideo.com'));
  assert.deepEqual(plain(library.readLibrary(root,'p')),{subscriptions:data.subscriptions,history:[plain(video)],watchLater:[plain(video)],playlists:plain(data.playlists)});
  assert.deepEqual(plain(library.readLibrary(root,'other')),plain(library.emptyLibrary()));
  assert.equal(root.profileSettingsById.p.unrelated,'keep');assert.equal(root.profileSettingsById.other.untouched,true);assert.equal(root.fieldUpdatedAt['g:accentColor'],10);
});
test('clear and update only the edited collection, monotonic timestamp',()=>{
  const root={};const data=library.emptyLibrary();data.history=[video];data.watchLater=[video];
  library.writeField(root,'p','history',data,100);library.writeField(root,'p','watchLater',data,200);
  const before=root.profileSettingsById.p.youtubeWatchLaterJson;
  library.writeField(root,'p','history',library.emptyLibrary(),50);
  assert.equal(root.fieldUpdatedAt['p:p:youtubeHistoryJson'],101);assert.equal(root.fieldUpdatedAt['p:p:youtubeWatchLaterJson'],200);
  assert.equal(root.profileSettingsById.p.youtubeWatchLaterJson,before);
  assert.equal(library.readLibrary(root,'p').history.length,0);
});
test('malformed cloud collection is not silently treated as a valid empty list',()=>{
  for(const bad of ['oops','{}','{"history":null}']) assert.throws(()=>library.readLibrary({profileSettingsById:{p:{youtubeHistoryJson:bad}}},'p'));
});
test('watch later toggle and history deduplication',()=>{
  assert.equal(library.toggleVideo([video],video).length,0);assert.equal(library.toggleVideo([],video).length,1);
  assert.deepEqual(plain(library.watched([video],video)),[plain(video)]);
});
test('feed ordering and deduplication keep newest metadata',()=>{
  const older={...video,title:'old',published:1},other={...video,id:'12345678901',published:2};
  assert.deepEqual(plain(library.feedVideos([older,other,video])),[plain(video),plain(other)]);
});
test('feed limits concurrency to four, handles partial failures and deduplicates',async()=>{
  let active=0,max=0,calls=0,last;
  const channels=Array.from({length:9},(_,i)=>({id:String(i),name:''}));
  await feed.loadSubscriptionFeed(channels,async id=>{calls++;active++;max=Math.max(max,active);await new Promise(r=>setTimeout(r,2));active--;if(id==='4')throw Error('offline');return {videos:[video]};},new AbortController().signal,(videos,failed)=>{last={videos,failed};});
  assert.equal(calls,9);assert.equal(max,4);assert.equal(last.failed,1);assert.equal(last.videos.length,1);
});
test('cancelled feed does not launch further work',async()=>{
  const controller=new AbortController();let calls=0;
  await feed.loadSubscriptionFeed(Array.from({length:12},(_,i)=>({id:String(i),name:''})),async()=>{calls++;controller.abort();return {videos:[video]};},controller.signal,()=>assert.fail('cancelled progress'));
  assert.equal(calls,1);
});
test('direct CDN validation and combined MP4 selection',()=>{
  assert.equal(provider.directMediaUrl(signed),signed);
  for(const url of ['http://googlevideo.com/v','https://googlevideo.com.evil.test/v','https://evilgooglevideo.com/v','https://user@googlevideo.com/v','https://googlevideo.com:444/v','https://invidious.example.net/v','https://googlevideo.com/v#x'])assert.equal(provider.directMediaUrl(url),null,url);
  assert.deepEqual(plain(provider.combinedStreams([format(signed,'720p'),format(signed+'&q=360','360p'),format(signed+'&q=2160','2160p'),format('https://evil.test/v'),format(signed,'1080p','video/mp4; codecs="avc1"')])),[signed,signed+'&q=360']);
});
test('details and channel requests use exact allowed API routes and no credentials',async()=>{
  const client=new provider.InvidiousYoutubeProvider(origin,async(url,init)=>{
    assert.equal(url.origin,origin);assert.equal(init.credentials,'omit');assert.equal(init.redirect,'error');
    if(url.pathname===`/api/v1/videos/${videoId}`){assert.equal(url.searchParams.get('local'),'false');return Response.json({...wire,description:'Details',formatStreams:[format()]});}
    assert.equal(url.pathname,`/api/v1/channels/${channelId}/videos`);assert.equal(url.searchParams.get('continuation'),'a&b');return Response.json({videos:[wire],continuation:'next'});
  });
  const details=await client.details(video);assert.equal(details.description,'Details');assert.equal(details.streams[0],signed);assert.equal(details.video.authorId,channelId);
  const page=await client.channelVideos(channelId,'a&b');assert.equal(page.continuation,'next');assert.equal(page.videos[0].id,videoId);
  await assert.rejects(client.channelVideos('../admin'),/Invalid channel/);
});
test('mismatched video response is rejected and live videos have no combined candidates',async()=>{
  const wrong=new provider.InvidiousYoutubeProvider(origin,async()=>Response.json({...wire,videoId:'12345678901'}));await assert.rejects(wrong.details(video),/unavailable/);
  const live=new provider.InvidiousYoutubeProvider(origin,async()=>Response.json({...wire,liveNow:true,formatStreams:[format()]}));assert.equal((await live.details(video)).streams.length,0);
});
test('kids YouTube permission independent of IPTV; default denied',()=>{
  for(const iptv of [true,false]){assert.equal(access.canProfileOpenYoutube({isKidsProfile:true,allowKidsLiveTv:iptv}),false);assert.equal(access.canProfileOpenYoutube({isKidsProfile:true,allowKidsLiveTv:iptv,allowKidsYoutube:true}),true);}
  assert.equal(access.canProfileOpenYoutube(null),false);assert.equal(access.canProfileOpenYoutube({isKidsProfile:false}),true);
  const visibility=load('lib/navigationVisibility.ts',{'./storage':{}});assert.equal(visibility.navigationSectionVisible('youtube',[],true,false,true),true);assert.equal(visibility.navigationSectionVisible('youtube',[],true,true,false),false);assert.equal(visibility.navigationSectionVisible('music',[],true,true,true),false);
});
test('account-wide origin sync updates only global key and handles explicit disable',async()=>{
  const auth={session:{userId:'a'}};let root={fieldUpdatedAt:{'g:accentColor':20},profileSettingsById:{p:{youtubeHistoryJson:'history'}}};let events=0;let local;
  const sync=load('lib/youtube/sync.ts',{'react':{},'../cloud':{mutateCloudPayload:async(a,fn)=>fn(root)},'../store/clients':{authClient:auth},'./config':{saveYoutubeOrigin:v=>local=v},'./provider':provider,'./library':library},{window:{dispatchEvent:()=>events++},Event});
  await sync.saveSyncedYoutubeOrigin('a',origin+'/');assert.equal(root.youtubeInstanceUrl,origin);assert.ok(root.fieldUpdatedAt['g:youtubeInstanceUrl']>0);
  const ts=root.fieldUpdatedAt['g:youtubeInstanceUrl'];await sync.saveSyncedYoutubeOrigin('a','');assert.equal(root.youtubeInstanceUrl,'');assert.ok(root.fieldUpdatedAt['g:youtubeInstanceUrl']>ts);assert.equal(root.profileSettingsById.p.youtubeHistoryJson,'history');assert.equal(root.fieldUpdatedAt['g:accentColor'],20);assert.equal(events,2);
  await assert.rejects(sync.saveSyncedYoutubeOrigin('b',origin),/Account changed/);await assert.rejects(sync.saveSyncedYoutubeOrigin('a','https://user:secret@host'),/Invalid/);
  await sync.saveSyncedYoutubeOrigin(undefined,origin);assert.equal(local,origin);assert.equal(root.youtubeInstanceUrl,'');
});
test('Private Cloud server merge preserves parallel Android history and Web playlist edits',()=>{
  const {mergeTimestampedSettings}=require('../../netlify-auth-site/netlify/functions/_sync-merge.js');
  const stored={}, incoming={}; const lib=library.emptyLibrary();lib.history=[video];lib.playlists=[{id:'uuid',name:'Test',videos:[video]}];
  library.writeField(stored,'p','history',lib,200);library.writeField(incoming,'p','playlists',lib,300);
  stored.youtubeInstanceUrl=origin;library.stamp(stored,'g:youtubeInstanceUrl',400);
  const result=mergeTimestampedSettings(stored,incoming);
  const merged=library.readLibrary(result,'p');assert.equal(merged.history[0].id,videoId);assert.equal(merged.playlists[0].id,'uuid');assert.equal(result.youtubeInstanceUrl,origin);
});
