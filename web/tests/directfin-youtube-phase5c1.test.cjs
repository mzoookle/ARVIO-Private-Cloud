const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const {load}=require('./load.cjs');
const transport=load('lib/youtube/directfinTransport.ts');
const {directfinProgressiveFormats:formats}=load('lib/youtube/directfinPlayback.ts',{'./directfinTransport':transport});
const origin='https://directfin.example.test',id='abcdefghijk';
const row=(suffix,height,type='video/mp4; codecs="avc1.64001f, mp4a.40.2"')=>({url:`${origin}/videoplayback?df=${suffix}`,type,height,qualityLabel:`${height}p`});
test('progressive formats are sorted by resolution and deduplicated',()=>{
  const low=row('low',360),high=row('high',720);
  const result=formats({videoId:id,formatStreams:[low,high,high]},id,origin);
  assert.deepEqual(JSON.parse(JSON.stringify(result.map(x=>x.label))),['720p','360p']);
  assert.equal(result[0].url,high.url);
});
test('reject foreign or malformed grants, unsupported containers and adaptive rows',()=>{
  const good=row('good',360);
  const bad=[{...good,url:'https://foreign.example.test/videoplayback?df=abc'},{...good,url:good.url+'&key=secret'},row('bad',720,'video/webm'),row('audio',720,'audio/mp4'),row('invalid',720,'video/mp4; malicious=1')];
  assert.equal(formats({videoId:id,formatStreams:bad,adaptiveFormats:[good]},id,origin).length,0);
  assert.equal(formats({videoId:'other',formatStreams:[good]},id,origin).length,0);
  assert.equal(formats({videoId:id,liveNow:true,formatStreams:[good]},id,origin).length,0);
  assert.equal(formats({videoId:id,isUpcoming:true,formatStreams:[good]},id,origin).length,0);
});
test('native playback uses fresh metadata, aborts requests and tears down media',()=>{
  const player=fs.readFileSync(path.join(__dirname,'../components/youtube/DirectfinPlayer.tsx'),'utf8');
  assert.match(player,/client\.videoMetadata\(video\.id,controller\.signal\)/);
  assert.match(player,/controller\.abort\(\)/);
  assert.match(player,/node\.src=stream\.url/);
  assert.match(player,/node\.pause\(\);node\.removeAttribute\('src'\);node\.load\(\)/);
  assert.doesNotMatch(player,/localStorage|saveYoutubeCheckpoint|InvidiousYoutubeProvider|X-Directfin-API-Key|console\./);
});
