const test = require('node:test');
const assert = require('node:assert/strict');
const { load } = require('./load.cjs');
const { InvidiousYoutubeProvider, proxiedDashUrl, isProxiedDashRequest } = load('lib/youtube/provider.ts', {}, { fetch });
const origin = 'https://invidious.example.net';
const id = 'aBc123_-XyZ';
const video = {id,title:'Test',author:'Channel',durationSeconds:120,live:false};
const path = `/api/manifest/dash/id/${id}`;

test('DASH default is explicitly proxied and scoped to the video', () => {
  assert.equal(proxiedDashUrl(origin,id),`${origin}${path}?local=true`);
  assert.throws(()=>proxiedDashUrl(origin,'../admin'),/Invalid/);
});
test('same-origin advertised Companion URLs retain signed query values', () => {
  const url = new URL(proxiedDashUrl(origin,id,`/companion${path}?check=a%2Bb&local=false`));
  assert.equal(url.origin,origin);
  assert.equal(url.pathname,`/companion${path}`);
  assert.equal(url.searchParams.get('check'),'a+b');
  assert.equal(url.searchParams.get('local'),'true');
});
test('untrusted advertised URLs are not fetched', () => {
  for (const url of [`https://googlevideo.com${path}`,`https://user:pass@invidious.example.net${path}`,'/admin',`${path}#fragment`,`${path}x`]) {
    assert.equal(proxiedDashUrl(origin,id,url),`${origin}${path}?local=true`);
  }
});
test('DASH request guard rejects foreign origins, downgrade and credentials', () => {
  assert.equal(isProxiedDashRequest(origin,`${origin}/companion/videoplayback?x=1`),true);
  for (const url of ['https://googlevideo.com/videoplayback','http://invidious.example.net/videoplayback','https://u:p@invidious.example.net/videoplayback','https://invidious.example.net.evil.test/x','blob:abc','/relative']) assert.equal(isProxiedDashRequest(origin,url),false);
});
test('manifest resolution is fresh, proxied and does not send credentials', async () => {
  let calls=0;
  const client = new InvidiousYoutubeProvider(origin,async(url,init)=>{
    calls++;
    assert.equal(url.pathname,`/api/v1/videos/${id}`);
    assert.equal(url.searchParams.get('local'),'true');
    assert.equal(init.credentials,'omit');
    assert.equal(init.redirect,'error');
    return Response.json({videoId:id,dashUrl:`${path}?check=${calls}`});
  });
  assert.equal(new URL(await client.dashManifest(video)).searchParams.get('check'),'1');
  assert.equal(new URL(await client.dashManifest(video)).searchParams.get('check'),'2');
  assert.equal(calls,2);
});
test('live, mismatched, upcoming, failed and cancelled metadata cannot start DASH', async () => {
  const client = new InvidiousYoutubeProvider(origin,async()=>{throw Error('unexpected call');});
  await assert.rejects(client.dashManifest({...video,live:true}),/Live/);
  for (const result of [{videoId:'bbbbbbbbbbb'},{videoId:id,liveNow:true},{videoId:id,isUpcoming:true},{videoId:id,error:'Unavailable'}]) {
    await assert.rejects(new InvidiousYoutubeProvider(origin,async()=>Response.json(result)).dashManifest(video),/unavailable/);
  }
  await assert.rejects(new InvidiousYoutubeProvider(origin,async()=>new Response('',{status:403})).dashManifest(video),/403/);
  const controller=new AbortController(); controller.abort();
  await assert.rejects(new InvidiousYoutubeProvider(origin,async(_,init)=>{assert.equal(init.signal.aborted,true);throw Error('aborted');}).dashManifest(video,controller.signal),/aborted/);
});
