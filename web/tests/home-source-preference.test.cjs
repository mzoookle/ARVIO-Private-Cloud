const test = require('node:test');
const assert = require('node:assert/strict');
const { load } = require('./load.cjs');
const item = { id: 123, title: 'Fixture', mediaType: 'movie', year: '2020' };
const local = { addonId: 'home_server', source: 'Local', url: 'https://local.invalid/movie.mp4', homeServer: {directOnly: true} };
const addon = { addonId: 'aio', source: 'Addon', url: 'https://addon.invalid/movie.mp4' };
function harness(preference, { found = true, enabled = true, mode = 'sequential' } = {}) {
  let addonCalls = 0, homeCalls = 0;
  const { useDetailsSources } = load('lib/store/details.ts', {
    react: {useCallback: fn => fn, useRef: current => ({current})},
    '../addons': {getStreamsProgressive: async (_a, _i, _s, _e, update) => {addonCalls++; update?.([addon], [addon]); return [addon];}},
    '../addonNative': {isAddonNative: () => false}, '../youtubeCollection': {isYouTubeItem: () => false},
    '../config': {config: {telegramEnabled: false}}, '../tmdb': {}, '@/components/details/detailsLoaders': {},
    '../playerResume': {}, '../kidsGate': {}, '../kids': {}, './settings': {},
    '../homeserver': {resolveHomeServerMovieSources: async () => {homeCalls++; return found ? [local] : [];}}
  });
  const settingsRef = {current: {homeSourcePreference: preference, streamSearchMode: mode, homeServers: [{id: 'local', enabled, url: 'https://local.invalid'}]}};
  const sources = useDetailsSources({ settingsRef, addonsRef: {current: [{id: 'aio', enabled: true}]}, sourceGeneration: {current: 1}, continueWatching: [] });
  return { run: () => sources.findSources(item, undefined, undefined, 1, () => {}), counts: () => [addonCalls, homeCalls] };
}
const ids = rows => Array.from(rows, row => row.addonId);
test('prefer local combines sources even with sequential mode', async () => {const h = harness('prefer_local'); assert.deepEqual(ids(await h.run()), ['home_server', 'aio']); assert.deepEqual(h.counts(), [1,1]);});
test('equal searches both sources', async () => {const h = harness('equal'); assert.deepEqual(ids(await h.run()), ['aio', 'home_server']); assert.deepEqual(h.counts(), [1,1]);});
test('local-only stops when a local file is found', async () => {const h = harness('local_only'); assert.deepEqual(ids(await h.run()), ['home_server']); assert.deepEqual(h.counts(), [0,1]);});
test('local-only falls back to add-ons when the file is missing', async () => {const h = harness('local_only', {found:false}); assert.deepEqual(ids(await h.run()), ['aio']); assert.deepEqual(h.counts(), [1,1]);});
test('configured preserves existing sequential add-on first lookup', async () => {const h = harness('configured'); assert.deepEqual(ids(await h.run()), ['aio']); assert.deepEqual(h.counts(), [1,0]);});
test('disabled home server does not override sequential search', async () => {const h = harness('prefer_local', {enabled:false}); assert.deepEqual(ids(await h.run()), ['aio']); assert.deepEqual(h.counts(), [1,0]);});

test('direct-only server cannot advertise server conversion; unknown codec remains a trial', () => {
  const caps = {mse:true, h264:true, aac:true, hevc:false};
  const compat = load('lib/streamCompatibility.ts', {'./capabilities':{getMediaCapabilities:()=>caps}, './debrid':{parseDebridStream:()=>null}});
  const present = load('components/details/sourcePlaybackPresentation.ts');
  const mp4 = {...local, media:{container:'mp4'}};
  assert.equal(compat.canProviderTranscode(mp4), false);
  assert.equal(present.sourcePlaybackPresentation(mp4, compat.playbackPlan(mp4), false).label, 'Try in browser');
  assert.equal(present.sourceBadges(mp4,{debrid:false,uncached:false})[0].label, 'MP4');
  const mkv = {...local, url:'https://local.invalid/movie.mkv', media:{container:'mkv'}};
  assert.equal(compat.playbackPlan(mkv).method, 'remux');
  assert.equal(compat.playbackPlan({...mkv, media:{container:'mkv',videoCodec:'hevc'}}).route, 'vlc');
});
