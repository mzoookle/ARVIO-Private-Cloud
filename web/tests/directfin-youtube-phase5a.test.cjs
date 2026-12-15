const test = require('node:test');
const assert = require('node:assert/strict');
const { load } = require('./load.cjs');
const { DirectfinYoutubeTransport, directfinDiagnosticMessage, normalizeDirectfinOrigin, validDirectfinKey, directfinMediaGrant, countDirectfinMediaGrants, parseDirectfinSearch } = load('lib/youtube/directfinTransport.ts', {}, {fetch, Blob});
const origin = 'https://directfin.example.test';
const key = 'dfiv.'+'a'.repeat(32)+'.'+'b'.repeat(64);
const id = 'abcdefghijk';
const json = x => new Response(JSON.stringify(x), {headers:{'Content-Type':'application/json'}});
const plain = x => JSON.parse(JSON.stringify(x));
test('HTTPS origin and exact personal key validation',()=>{
  assert.equal(normalizeDirectfinOrigin(origin+'/'),origin);
  for(const v of ['http://example.test','https://example.test/path','https://user@example.test','https://example.test/?x=1','https://example.test/#x','https://example.test\\evil','https://example.test:99999']) assert.equal(normalizeDirectfinOrigin(v),null);
  assert.equal(validDirectfinKey(key),true);assert.equal(validDirectfinKey(key+'x'),false);
});
test('grant validation rejects foreign, unsigned, altered or credential-bearing URLs',()=>{
  const grant=origin+'/videoplayback?df=Abc_-123';assert.equal(directfinMediaGrant(grant,origin),grant);
  for(const url of [grant+'&x=1',grant+'#x',origin+'/videoplayback?df=a&df=b',origin+'/videoplayback?df=%61',origin+'/api/v1/videos/'+id+'?df=a','https://other.test/videoplayback?df=a','http://directfin.example.test/videoplayback?df=a','https://user@directfin.example.test/videoplayback?df=a',origin+':8443/videoplayback?df=a',origin+'/foo/../videoplayback?df=a']) assert.equal(directfinMediaGrant(url,origin),null);
  assert.deepEqual(plain(countDirectfinMediaGrants({formatStreams:[{url:grant},{url:'https://other.test'}],adaptiveFormats:[{url:grant}]},origin)),{progressive:1,adaptive:1});
});
test('stats/search/details/thumbnail use only fixed routes and header authentication',async()=>{
  const requests=[];const client=new DirectfinYoutubeTransport(origin,key,async(url,init)=>{
    requests.push(url.pathname);assert.equal(url.origin,origin);assert.ok(!url.href.includes(key));assert.equal(init.headers['X-Directfin-API-Key'],key);assert.equal(init.credentials,'omit');assert.equal(init.redirect,'error');assert.equal(init.cache,'no-store');assert.equal(init.referrerPolicy,'no-referrer');
    if(url.pathname.endsWith('/stats'))return json({software:{branch:'directfin'}});
    if(url.pathname.endsWith('/search')){assert.equal(url.searchParams.get('q'),'a & b');return json([{type:'video',videoId:id,title:'Title',author:'Channel'}]);}
    if(url.pathname.endsWith('/'+id)){assert.equal(url.searchParams.get('local'),'true');return json({videoId:id});}
    return new Response(new Uint8Array([1,2,3]),{headers:{'Content-Type':'image/jpeg'}});
  });
  await client.testConnection();assert.deepEqual(plain(await client.search('a & b')),[{id,title:'Title',author:'Channel'}]);await client.videoMetadata(id);assert.equal((await client.thumbnail(id)).size,3);
  assert.deepEqual(requests,['/api/v1/stats','/api/v1/search','/api/v1/videos/'+id,'/vi/'+id+'/mqdefault.jpg']);
  assert.ok(!JSON.stringify(client).includes(key));
});
test('reject bad stats, auth failures, HTML and oversized data',async()=>{
  for(const response of [json({software:{branch:'master'}}),new Response('denied',{status:401}),new Response('restricted',{status:403}),new Response('<html>',{headers:{'Content-Type':'text/html'}}),new Response('{}',{headers:{'Content-Type':'application/json','Content-Length':'65537'}}),new Response('x'.repeat(65537),{headers:{'Content-Type':'application/json'}})]){
    await assert.rejects(new DirectfinYoutubeTransport(origin,key,async()=>response).testConnection());
  }
});
test('search filters synthetic, invalid, duplicate and non-video records',()=>{
  const row={type:'video',videoId:id,title:'A'};
  assert.deepEqual(plain(parseDirectfinSearch([row,row,{...row,videoId:'dfabcdefghB'},{...row,videoId:'../bad'},{...row,type:'channel'}])),[{id,title:'A',author:''}]);
});
test('invalid/synthetic video IDs never cause requests',async()=>{
  let called=false;const client=new DirectfinYoutubeTransport(origin,key,async()=>{called=true;return json({});});
  assert.throws(()=>client.videoMetadata('../bad'));await assert.rejects(client.thumbnail('dfabcdefghB'));assert.equal(called,false);
});
test('propagates cancellation and rejects foreign redirect responses',async()=>{
  const c=new AbortController();c.abort();
  await assert.rejects(new DirectfinYoutubeTransport(origin,key,async(_,init)=>{assert.equal(init.signal.aborted,true);throw Error('aborted');}).testConnection(c.signal));
  const response=json({software:{branch:'directfin'}});Object.defineProperty(response,'redirected',{value:true});
  await assert.rejects(new DirectfinYoutubeTransport(origin,key,async()=>response).testConnection());
});

// Simulate a Web IDL fetch implementation requiring its global receiver.
test('default browser fetch retains its global receiver',async()=>{
  const marker = Symbol('browser receiver');
  let calls=0;
  const nativeFetch = function(url,init) {
    if(this?.browserReceiver !== marker) throw new TypeError('Illegal invocation');
    calls++;assert.equal(init.headers['X-Directfin-API-Key'],key);
    return Promise.resolve(json({software:{branch:'directfin'}}));
  };
  const browser = load('lib/youtube/directfinTransport.ts', {}, {fetch:nativeFetch, browserReceiver:marker});
  await new browser.DirectfinYoutubeTransport(origin,key).testConnection();
  assert.equal(calls,1);
});
test('diagnostics distinguish local validation, HTTP rejection and network errors without leaking input',async()=>{
  const fallback='Connection failed';
  let calls=0;
  const request=async()=>{calls++;return json({software:{branch:'directfin'}});};
  assert.throws(()=>new DirectfinYoutubeTransport('http://example.test',key,request),e=>directfinDiagnosticMessage(e,fallback).startsWith('Invalid listener URL'));
  assert.throws(()=>new DirectfinYoutubeTransport(origin,'secret-not-a-key',request),e=>directfinDiagnosticMessage(e,fallback).startsWith('Invalid personal API key'));
  assert.equal(calls,0);
  await new DirectfinYoutubeTransport(origin,' '+key+'\n',request).testConnection();
  assert.equal(calls,1);
  await assert.rejects(new DirectfinYoutubeTransport(origin,key,async()=>new Response(null,{status:401})).testConnection(),e=>directfinDiagnosticMessage(e,fallback)==='Directfin returned HTTP 401.');
  await assert.rejects(new DirectfinYoutubeTransport(origin,key,async()=>{throw new TypeError(key+origin);}).testConnection(),e=>{
    const message=directfinDiagnosticMessage(e,fallback);
    return message.includes('Browser could not complete')&&!message.includes(key)&&!message.includes(origin);
  });
  assert.equal(directfinDiagnosticMessage(new Error(key),fallback),fallback);
});
