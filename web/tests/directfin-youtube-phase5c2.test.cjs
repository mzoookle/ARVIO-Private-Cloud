const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const {load}=require('./load.cjs');
const transport=load('lib/youtube/directfinTransport.ts');
const origin='https://directfin.example.test',id='abcdefghijk',key='dfiv.'+'a'.repeat(32)+'.'+'b'.repeat(64);
const {directfinDashAvailable:available,directfinDashRequestAllowed:allowed}=load('lib/youtube/directfinDash.ts',{'./directfinTransport':transport});
const grant=origin+'/videoplayback?df=abc',audio={url:grant,type:'audio/mp4; codecs="mp4a.40.2"'},video={url:grant,type:'video/mp4; codecs="avc1.640028"'};
test('static DASH requires both valid remote audio and video grants',()=>{
  const root={videoId:id,adaptiveFormats:[audio,video]};assert.equal(available(root,id,origin),true);
  for(const value of [{...root,liveNow:true},{...root,isUpcoming:true},{...root,videoId:'other'},{...root,adaptiveFormats:[video]},{...root,adaptiveFormats:[audio,{...video,url:'https://foreign.test/videoplayback?df=abc'}]}])assert.equal(available(value,id,origin),false);
});
test('manifest transport uses fixed authenticated route, never advertised URLs',async()=>{
  const client=new transport.DirectfinYoutubeTransport(origin,key,async(url,init)=>{
    assert.equal(url.href,origin+'/api/manifest/dash/id/'+id+'?local=true');assert.equal(init.headers['X-Directfin-API-Key'],key);assert.equal(init.credentials,'omit');assert.equal(init.redirect,'error');
    return new Response('<MPD/>',{headers:{'Content-Type':'application/dash+xml'}});
  });assert.equal(await client.dashManifest(id),'<MPD/>');await assert.rejects(client.dashManifest('dfabcdefghB'));
  await assert.rejects(new transport.DirectfinYoutubeTransport(origin,key,async()=>new Response('<html/>',{headers:{'Content-Type':'text/html'}})).dashManifest(id));
});
test('engine request guard admits exact in-memory MPD and only listed grants',()=>{
  const manifest='blob:https://arvio.example.test/123',grants=new Set([grant]);assert.equal(allowed(manifest,manifest,grants),true);assert.equal(allowed(grant,manifest,grants),true);
  for(const u of [grant+'x',grant+'&key=secret','https://foreign.test/videoplayback?df=abc',origin+'/api/v1/auth/history',manifest+'x'])assert.equal(allowed(u,manifest,grants),false);
});
test('DASH uses bounded manifest transport, guarded engine and cleanup; progressive remains fallback',()=>{
  const source=fs.readFileSync(path.join(__dirname,'../components/youtube/DirectfinPlayer.tsx'),'utf8');
  assert.match(source,/client\.dashManifest\(video\.id,controller\.signal\)/);assert.match(source,/directfinDashGrants\(xml,client\.origin\)/);assert.match(source,/directfinDashRequestAllowed\(request\.url,source,grants\)/);assert.match(source,/engine\.destroy\(\)/);assert.match(source,/URL\.revokeObjectURL\(manifestUrl\)/);assert.match(source,/if\(adaptive&&formats\.length\)/);assert.doesNotMatch(source,/X-Directfin-API-Key|console\./);
});
