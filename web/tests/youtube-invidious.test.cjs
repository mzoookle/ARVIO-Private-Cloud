const test = require('node:test');
const assert = require('node:assert/strict');
const { load } = require('./load.cjs');
const provider = load('lib/youtube/provider.ts', {}, { fetch });
const { InvidiousYoutubeProvider, normalizeYoutubeOrigin, parseYoutubeSearch } = provider;
const plain = x => JSON.parse(JSON.stringify(x));
const origin = 'https://invidious.example.net';
const video = {type:'video', videoId:'aBc123_-XyZ', title:'  Local homelab  ', author:'Test channel', lengthSeconds:125, liveNow:false, videoThumbnails:[{url:'https://other.example/track'}]};

test('only explicit HTTP(S) origins can be configured', () => {
  assert.equal(normalizeYoutubeOrigin(' HTTPS://Invidious.Example.net/ '), origin);
  assert.equal(normalizeYoutubeOrigin('http://192.168.1.5:3000'), 'http://192.168.1.5:3000');
  assert.equal(normalizeYoutubeOrigin('http://[::1]:3000/'), 'http://[::1]:3000');
  for (const value of [null, '', 'example.net', 'file:///etc/passwd', 'https://user:pass@host', 'https://@host', 'https://host/api', 'https://host/a/..', 'https://host?', 'https://host#', 'https:///host', 'https://host\\foo', 'https://host:bad']) assert.equal(normalizeYoutubeOrigin(value), null, String(value));
});
test('filters non-video, invalid, duplicate and malformed search results', () => {
  const actual = parseYoutubeSearch([video, video, null, { ...video, type:'playlist' }, { ...video, videoId:'../admin' }, { ...video, title:'' }, { ...video, videoId:'12345678901', liveNow:true, lengthSeconds:-1 }]);
  assert.deepEqual(plain(actual), [{id:video.videoId,title:'Local homelab',author:'Test channel',durationSeconds:125,live:false},{id:'12345678901',title:'Local homelab',author:'Test channel',durationSeconds:null,live:true}]);
  assert.throws(() => parseYoutubeSearch({error:'unavailable'}), /Unexpected/);
});
test('search encodes query and page, and never includes credentials or follows redirects', async () => {
  let called = 0;
  const client = new InvidiousYoutubeProvider(origin, async (url, init) => {
    called++;
    assert.equal(url.origin, origin);
    assert.equal(url.pathname, '/api/v1/search');
    assert.equal(url.searchParams.get('q'), 'Linux & Go #1');
    assert.equal(url.searchParams.get('page'), '2');
    assert.equal(url.searchParams.get('type'), 'video');
    assert.equal(init.credentials,'omit');
    assert.equal(init.redirect,'error');
    assert.equal(init.headers.Accept,'application/json');
    return Response.json([video]);
  });
  assert.equal((await client.search('  Linux & Go #1  ', 2))[0].id, video.videoId);
  assert.equal((await client.search('   ')).length, 0);
  assert.equal(called,1);
});
test('thumbnail and watch URLs are built only from configured origin and validated IDs', () => {
  const client = new InvidiousYoutubeProvider(origin, async () => { throw Error('unexpected request'); });
  assert.equal(client.thumbnail({id:video.videoId}), `${origin}/vi/${video.videoId}/mqdefault.jpg`);
  assert.equal(client.watchUrl({id:video.videoId}), `${origin}/watch?v=${video.videoId}`);
  assert.throws(() => client.watchUrl({id:'a&redirect=x'}), /Invalid/);
  assert.throws(() => new InvidiousYoutubeProvider('javascript:foo'), /Invalid/);
});
test('HTTP, non-JSON and over-limit responses remain visible errors', async () => {
  for (const [response, expected] of [[new Response('', {status:503}),/HTTP 503/],[new Response('<html>Sign in</html>'), /JSON|Unexpected token/],[new Response('x'.repeat(2*1024*1024+1)), /too large/]]) {
    await assert.rejects(new InvidiousYoutubeProvider(origin, async () => response).search('query'), expected);
  }
});
test('cancelled searches abort the request and do not leave a timer', async () => {
  const cancel = new AbortController();
  const client = new InvidiousYoutubeProvider(origin, async (_, init) => new Promise((resolve,reject) => {
    if(init.signal.aborted) reject(new Error('aborted'));
    else init.signal.addEventListener('abort', () => reject(new Error('aborted')), {once:true});
  }));
  const promise = client.search('query', 1, cancel.signal);
  cancel.abort();
  await assert.rejects(promise, /aborted/);
  await assert.rejects(client.search('query',1,cancel.signal), /aborted/);
});
test('web route restores YouTube and kids cannot access the navigation section', () => {
  const routes = load('lib/webNavigation.ts');
  const visibility = load('lib/navigationVisibility.ts', {'./storage':{}});
  const route = routes.readWebRoute(new URL('https://arvio.example.net/?view=youtube'));
  assert.equal(route.section,'youtube');
  assert.equal(routes.writeWebRoute(new URL('https://arvio.example.net'),route).searchParams.get('view'),'youtube');
  assert.equal(visibility.navigationSectionVisible('youtube',[],true,true),false);
  assert.equal(visibility.navigationSectionVisible('youtube',[],false),true);
});
test('local opt-in defaults off and stores no credential or account info', () => {
  const values = new Map(); const window = new EventTarget();
  window.localStorage = {getItem:key=>values.get(key)??null, setItem:(key,value)=>values.set(key,value), removeItem:key=>values.delete(key)};
  let calls = 0;
  const config = load('lib/youtube/config.ts', { './provider':provider, react:{useSyncExternalStore:(subscribe,read)=>{const stop=subscribe(()=>calls++); stop(); return read();}} }, { window, Event });
  window.addEventListener('arvio:youtube-origin-changed',()=>calls++);
  assert.equal(config.useYoutubeOrigin(),'');
  config.saveYoutubeOrigin(origin+'/');
  assert.equal(config.useYoutubeOrigin(),origin);
  assert.deepEqual([...values.values()],[origin]);
  assert.throws(()=>config.saveYoutubeOrigin('https://user:secret@host'),/Invalid/);
  config.saveYoutubeOrigin('');
  assert.equal(config.useYoutubeOrigin(),'');
  assert.deepEqual([...values.values()],['']); // Explicit disable is distinct from missing.
  assert.equal(calls,2);
});
