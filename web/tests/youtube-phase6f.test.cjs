const test=require('node:test');
const assert=require('node:assert/strict');
const {load}=require('./load.cjs');
const {YoutubeMetadataCache,InvidiousYoutubeProvider}=load('lib/youtube/provider.ts',{}, {fetch});
const origin='https://invidious.example.net';
const wire={type:'video',videoId:'aBc123_-XyZ',title:'Example',author:'Channel',lengthSeconds:125};
const channel='UC'+'a'.repeat(22);

test('cache expiration, LRU and explicit refresh',async()=>{
  let now=0,calls=0;
  const c=new YoutubeMetadataCache(2,()=>now);
  const read=k=>c.read(k,100,undefined,async()=>++calls);
  assert.equal(await read('a'),1);assert.equal(await read('b'),2);
  assert.equal(await read('a'),1);assert.equal(await read('c'),3);
  assert.equal(await read('b'),4);
  now=101;assert.equal(await read('b'),5);
  c.clear();assert.equal(await read('b'),6);
});
test('errors and aborted requests do not populate the cache',async()=>{
  const c=new YoutubeMetadataCache();let calls=0;
  await assert.rejects(c.read('a',100,undefined,async()=>{throw Error('offline')}),/offline/);
  const abort=new AbortController();
  await assert.rejects(c.read('a',100,abort.signal,async()=>{abort.abort();return 'bad'}),/aborted/);
  assert.equal(await c.read('a',100,undefined,async()=>++calls),1);
  await assert.rejects(c.read('a',100,abort.signal,async()=>++calls),/aborted/);
  assert.equal(calls,1);
});
test('in-flight reads cannot re-populate an explicitly cleared cache',async()=>{
  const c=new YoutubeMetadataCache();let resolve;
  const old=c.read('a',1000,undefined,()=>new Promise(r=>resolve=r));
  c.clear();assert.equal(await c.read('a',1000,undefined,async()=>2),2);
  resolve(1);assert.equal(await old,1);
  assert.equal(await c.read('a',1000,undefined,async()=>3),2);
});
test('provider caches only successful parsed metadata and bypasses cached continuation pages',async()=>{
  let calls=0;
  const client=new InvidiousYoutubeProvider(origin,async(url,init)=>{
    calls++;assert.equal(init.credentials,'omit');assert.equal(init.redirect,'error');
    if(url.pathname.endsWith('/search'))return Response.json([wire]);
    if(url.pathname.endsWith('/videos/'+wire.videoId))return Response.json({...wire,description:'Description',formatStreams:[{url:'https://a.googlevideo.com/video?sig=secret'}]});
    return Response.json({videos:[wire],continuation:'more'});
  });
  const v=(await client.search('query'))[0];
  await client.search('query');assert.equal(calls,1);
  const d=await client.details(v);await client.details(v);assert.equal(calls,2);
  assert.equal(d.streams,undefined);assert.ok(!JSON.stringify(d).includes('secret'));
  await client.channelVideos(channel);await client.channelVideos(channel);assert.equal(calls,3);
  await client.channelVideos(channel,'more');await client.channelVideos(channel,'more');assert.equal(calls,5);
  client.clearMetadataCache();await client.search('query');assert.equal(calls,6);
  assert.equal(client.watchUrl(v),origin+'/watch?v='+v.id);
});
test('Web screen offers native DASH with an external fallback and checkpoint wiring',()=>{
  const fs=require('node:fs'),path=require('node:path');
  const screen=fs.readFileSync(path.join(__dirname,'../components/youtube/YoutubeScreen.tsx'),'utf8');
  const player=fs.readFileSync(path.join(__dirname,'../components/youtube/YoutubeWebPlayer.tsx'),'utf8');
  assert.ok(screen.includes('<YoutubeWebPlayer'));
  assert.ok(screen.includes('href={provider.watchUrl(video)} target="_blank"'));
  assert.ok(screen.indexOf('Open in Invidious</a>')<screen.indexOf('Open on YouTube</a>'));
  assert.ok(player.includes('<video '));assert.ok(player.includes('Open in Invidious'));
  assert.ok(screen.includes('saveYoutubeCheckpoint'));assert.ok(player.includes('YoutubeCheckpointQueue'));
});
