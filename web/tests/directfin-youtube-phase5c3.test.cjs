const test=require('node:test');const assert=require('node:assert/strict');const fs=require('node:fs');const path=require('node:path');const {load}=require('./load.cjs');
const transport=load('lib/youtube/directfinTransport.ts',{}, {Blob});
const values=new Map();const features=load('lib/youtube/directfinFeatures.ts',{}, {localStorage:{getItem:k=>values.get(k)??null,setItem:(k,v)=>values.set(k,v)}});
const origin='https://directfin.example.test',id='abcdefghijk',key='dfiv.'+'a'.repeat(32)+'.'+'b'.repeat(64);
const plain=v=>JSON.parse(JSON.stringify(v));
test('caption descriptors use bounded labels, not advertised URLs',()=>{
  assert.deepEqual(plain(features.directfinCaptions({captions:[{label:'English',languageCode:'en',url:'https://untrusted.test/'},{label:'English (auto-generated)',languageCode:'en'},{label:'English'},{label:'bad\nlabel'},{label:'x'.repeat(257)},{label:'French',languageCode:'fr'}]})),[{label:'English',language:'en'},{label:'English (auto-generated)',language:'en'},{label:'French',language:'fr'}]);
  assert.throws(()=>features.directfinCaptions({}));
});
test('caption track listing and VTT use authenticated fixed routes and encoded label',async()=>{
  let calls=0;const client=new transport.DirectfinYoutubeTransport(origin,key,async(url,init)=>{
    calls++;assert.equal(url.origin,origin);assert.equal(url.pathname,`/api/v1/captions/${id}`);assert.equal(init.headers['X-Directfin-API-Key'],key);assert.equal(init.credentials,'omit');assert.equal(init.redirect,'error');assert.equal(init.referrerPolicy,'no-referrer');assert.ok(!url.href.includes(key));
    if(calls===1){assert.equal(url.search,'');return Response.json({captions:[{label:'English (auto-generated) & CC'}]});}
    assert.equal(url.searchParams.get('label'),'English (auto-generated) & CC');assert.deepEqual([...url.searchParams.keys()],['label']);return new Response('WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello\n',{headers:{'Content-Type':'text/vtt'}});
  });await client.captionTracks(id);const blob=await client.captionTrack(id,'English (auto-generated) & CC');assert.equal(blob.type,'text/vtt');assert.match(await blob.text(),/Hello/);await assert.rejects(client.captionTrack(id,'bad\nlabel'));await assert.rejects(client.captionTrack('dfabcdefghB','English'));assert.equal(calls,2);
});
test('caption rejects wrong content type, malformed VTT and unauthorized response',async()=>{
  for(const response of [()=>new Response('<html/>',{headers:{'Content-Type':'text/html'}}),()=>new Response('<html/>',{headers:{'Content-Type':'text/vtt'}}),()=>new Response('',{status:401})])await assert.rejects(new transport.DirectfinYoutubeTransport(origin,key,async()=>response()).captionTrack(id,'English'));
});
test('SponsorBlock uses fixed key-authenticated endpoint, 404 is nonfatal, 401 is not ignored',async()=>{
  const payload=[{videoID:id,segments:[{segment:[1,5],category:'sponsor',actionType:'skip'}]}];
  const client=new transport.DirectfinYoutubeTransport(origin,key,async(url,init)=>{assert.equal(url.href,origin+'/api/v1/sponsorblock/'+id);assert.equal(init.headers['X-Directfin-API-Key'],key);assert.equal(init.credentials,'omit');assert.equal(init.redirect,'error');return Response.json(payload);});
  assert.deepEqual(plain(await client.sponsorSegments(id)),payload);assert.deepEqual(plain(await new transport.DirectfinYoutubeTransport(origin,key,async()=>new Response('',{status:404})).sponsorSegments(id)),[]);await assert.rejects(new transport.DirectfinYoutubeTransport(origin,key,async()=>new Response('',{status:401})).sponsorSegments(id));
});
test('profile defaults isolated by account and owner; kids cannot persist',()=>{
  const defaults={height:1080,codec:'VP9',caption:'en-US',autoSkip:false};features.saveDirectfinPlayerDefaults('acct','adult',false,defaults);assert.deepEqual(plain(features.readDirectfinPlayerDefaults('acct','adult')),{...defaults,caption:'en-us'});
  for(const [account,owner] of [['acct','other'],['other','adult'],['acct',undefined]])assert.equal(features.readDirectfinPlayerDefaults(account,owner).height,null);
  assert.throws(()=>features.saveDirectfinPlayerDefaults('acct','adult',true,defaults));assert.throws(()=>features.saveDirectfinPlayerDefaults('acct',undefined,false,defaults));
  assert.equal(features.parseDirectfinPlayerDefaults('{"height":-5,"codec":"bad","caption":"https://bad"}').height,null);assert.equal(features.parseDirectfinPlayerDefaults('{').codec,'auto');
});
test('preferred codec and height only select available representations',()=>{
  const rows=[{id:'a',height:2160,label:'2160p · AV1',bitrate:20,index:0},{id:'b',height:1080,label:'1080p · H.264',bitrate:10,index:1},{id:'c',height:720,label:'720p · VP9',bitrate:8,index:2}];
  const defaults=features.parseDirectfinPlayerDefaults(null);assert.equal(features.preferredDirectfinQuality(defaults,rows),undefined);assert.equal(features.preferredDirectfinQuality({...defaults,height:1080,codec:'VP9'},rows).id,'c');assert.equal(features.preferredDirectfinQuality({...defaults,height:1080,codec:'AV1'},rows).id,'b');assert.equal(features.preferredDirectfinQuality({...defaults,height:144},rows),undefined);
});
test('player uses authenticated segment loader, cleans caption tracks and blocks kids settings',()=>{
  const player=fs.readFileSync(path.join(__dirname,'../components/youtube/DirectfinPlayer.tsx'),'utf8');assert.match(player,/client\.sponsorSegments\(id,signal\)/);assert.match(player,/loadSegments=\{loadSegments\}/);assert.match(player,/client\.captionTrack\(video\.id,selected\.label,controller\.signal\)/);assert.match(player,/track\.remove\(\)/);assert.match(player,/URL\.revokeObjectURL\(objectUrl\)/);assert.match(player,/!kids&&<>/);assert.match(player,/document\.fullscreenElement===stage/);assert.doesNotMatch(player,/X-Directfin-API-Key|InvidiousYoutubeProvider|console\./);
});
