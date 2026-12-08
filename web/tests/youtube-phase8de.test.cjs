const test=require('node:test');
const assert=require('node:assert/strict');
const {load}=require('./load.cjs');
const provider=load('lib/youtube/provider.ts',{}, {fetch});
const sb=load('lib/youtube/sponsor.ts',{'./provider':provider},{fetch});
const plain=value=>JSON.parse(JSON.stringify(value));
const id='aBc123_-XyZ', origin='https://invidious.example.net';
const video={id,title:'Test',author:'Channel',durationSeconds:120,live:true};
const entry=(start,end,category='sponsor',duration=120)=>({actionType:'skip',category,segment:[start,end],videoDuration:duration});
test('oldest adult is household owner and explicit empty categories survive',()=>{
  assert.equal(sb.sponsorOwner([{id:'kid',isKidsProfile:true,createdAt:1},{id:'b',createdAt:2},{id:'a',createdAt:2},{id:'later',createdAt:3}]),'a');
  assert.equal(sb.sponsorOwner([{id:'kid',isKidsProfile:true}]),undefined);
  assert.deepEqual(plain(sb.readSponsorCategories(null)),['sponsor']);
  assert.deepEqual(plain(sb.readSponsorCategories('{"sponsorCategories":[]}')),[]);
  assert.deepEqual(plain(sb.canonicalSponsorCategories(['intro','bad','intro','sponsor'])),['sponsor','intro']);
  assert.equal(sb.sponsorOrigin('http://example.net'),null);assert.equal(sb.sponsorOrigin(''), '');
});
test('exact video, action, category, numeric range and duration validation',()=>{
  const segments=sb.parseSponsorSegments([{videoID:'bbbbbbbbbbb',segments:[entry(0,5)]},{videoID:id,segments:[entry(10,20),entry(18,25,'intro'),entry(50,60,'filler'),entry(30,40,'sponsor',90),entry('1',5),entry(8,4),{...entry(1,4),actionType:'mute'}]}],id,['sponsor','intro']);
  assert.equal(segments.length,3);
  const markers=sb.sponsorMarkers(segments,120000);assert.equal(markers.length,2);
  assert.deepEqual(plain(sb.sponsorWindows(markers)),[{startMs:10000,endMs:25000}]);
  assert.deepEqual(plain(sb.parseSponsorSegments([{videoID:id,segments:[]},{videoID:id,segments:[entry(1,2)]}],id,['sponsor'])),[]);
});
test('auto skips overlapping segments once; undo permits manual re-skip',()=>{
  const tracker=new sb.SponsorTracker(), windows=[{startMs:10000,endMs:25000}];
  assert.equal(tracker.skip(11000,windows,true),25000);assert.equal(tracker.undo(),11000);
  assert.equal(tracker.skip(11000,windows,true),undefined);assert.equal(tracker.skip(11000,windows,false),25000);
  assert.equal(tracker.skip(25000,windows,false),undefined);
});
test('SponsorBlock uses a hash prefix and no credentials; 404 is normal',async()=>{
  const policy={origin:'https://sponsor.example.net',categories:['sponsor','intro']};
  const response=await sb.loadSponsorSegments(policy,id,new AbortController().signal,async(url,init)=>{
    assert.match(url.pathname,/^\/api\/skipSegments\/[a-f0-9]{4}$/);assert.equal(url.searchParams.get('categories'),'["sponsor","intro"]');
    assert.equal(init.credentials,'omit');assert.equal(init.redirect,'error');assert.ok(!String(url).includes(id));return new Response('',{status:404});
  });assert.deepEqual(plain(response),[]);
  assert.deepEqual(plain(await sb.loadSponsorSegments({...policy,categories:[]},id,new AbortController().signal,()=>{throw Error('unexpected fetch');})),[]);
});
test('HLS resolution is fresh and preserves a signed same-origin manifest URL',async()=>{
  let calls=0;
  const client=new provider.InvidiousYoutubeProvider(origin,async(url,init)=>{calls++;assert.equal(url.searchParams.get('local'),'true');assert.equal(init.credentials,'omit');return Response.json({videoId:id,liveNow:true,hlsUrl:'/hls/manifest.m3u8?token=abc'});});
  assert.equal(await client.liveManifest(video),origin+'/hls/manifest.m3u8?token=abc');await client.liveManifest(video);assert.equal(calls,2);
});
test('HLS rejects missing, non-live, mismatched and cross-origin manifests',async()=>{
  for(const data of [{videoId:id,liveNow:true},{videoId:id,liveNow:false,hlsUrl:'/hls.m3u8'},{videoId:'bbbbbbbbbbb',liveNow:true,hlsUrl:'/hls.m3u8'},{videoId:id,liveNow:true,hlsUrl:'https://other.example/hls.m3u8'}]){
    const client=new provider.InvidiousYoutubeProvider(origin,async()=>Response.json(data));await assert.rejects(client.liveManifest(video));
  }
});
