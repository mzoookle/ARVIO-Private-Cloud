const test = require('node:test');
const assert = require('node:assert/strict');
const { load } = require('./load.cjs');

const text = load('lib/music/text.ts');
const types = load('lib/music/types.ts');
const deps = {
  './md5': load('lib/music/md5.ts'),
  './chartCatalog': load('lib/music/chartCatalog.ts'),
  './taste': load('lib/music/taste.ts', { './text': text }),
  './text': text, './types': types,
};
const config = { type: 'SUBSONIC', baseUrl: 'https://music.example.test', username: 'test', token: 'fake', salt: 'fake' };
const result = { artist: [{ id: 'a1', name: 'Band' }], album: [{ id: 'al1', name: 'Album', artistId: 'a1' }], song: [{ id: 's1', title: 'Song', albumId: 'al1', duration: 200 }] };
function fixture(body) {
  let chartCalls = 0, addonCalls = 0;
  const requests = [];
  const { CompositeMusicSource, SubsonicSource, SERVER_KEY, CHARTS_KEY } = load('lib/music/sources.ts', deps, {
    fetch: async (url) => {
      requests.push(new URL(url));
      return Response.json({ 'subsonic-response': body });
    },
  });
  const addon = { search: async () => { addonCalls++; return types.emptySearchResult(); } };
  const charts = { search: async () => { chartCalls++; return { ...types.emptySearchResult(), playlists: [{ id: 'p1', name: 'Chart' }] }; } };
  const source = new CompositeMusicSource([addon, new SubsonicSource(config), charts], ['addon', SERVER_KEY, CHARTS_KEY]);
  return { source, requests, calls: () => [addonCalls, chartCalls] };
}
test('server-only makes a real search3 request and retains routable IDs', async () => {
  const f = fixture({ status: 'ok', searchResult3: result });
  const r = await f.source.searchServer('Song');
  assert.equal(f.requests.length, 1);
  assert.equal(f.requests[0].pathname, '/rest/search3');
  assert.equal(f.requests[0].searchParams.get('query'), 'Song');
  assert.deepEqual(f.calls(), [0, 0]);
  assert.equal(r.artists[0].id, 'server~a1');
  assert.equal(r.albums[0].artistId, 'server~a1');
  assert.equal(r.tracks[0].id, 'server~s1');
  assert.equal(r.tracks[0].albumId, 'server~al1');
  assert.equal(f.source.route(r.tracks[0].id)[1], 's1');
  assert.equal(r.playlists.length, 0);
});
test('all-source mode still includes charts and server results', async () => {
  const f = fixture({ status: 'ok', searchResult3: result });
  const r = await f.source.search('Song');
  assert.deepEqual(f.calls(), [1, 1]);
  assert.equal(r.tracks[0].id, 'server~s1');
  assert.equal(r.playlists.length, 1);
});
test('server error propagates instead of falling back to playlists', async () => {
  const f = fixture({ status: 'failed', error: { code: 40, message: 'Wrong username or password' } });
  await assert.rejects(f.source.searchServer('Song'), /Wrong username or password/);
  assert.deepEqual(f.calls(), [0, 0]);
  assert.equal((await f.source.search('Song')).playlists.length, 1);
});
test('no server match is an empty result, without discovery requests', async () => {
  const f = fixture({ status: 'ok', searchResult3: {} });
  const r = await f.source.searchServer('missing');
  assert.equal(r.artists.length + r.albums.length + r.tracks.length + r.playlists.length, 0);
  assert.deepEqual(f.calls(), [0, 0]);
});
