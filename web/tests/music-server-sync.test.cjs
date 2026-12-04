const test = require('node:test');
const assert = require('node:assert/strict');
const { load, storage } = require('./load.cjs');
const { mergeTimestampedSettings } = require('../../netlify-auth-site/netlify/functions/_sync-merge.js');
const field = 'musicServerConfigJson';
const server = { type: 'JELLYFIN', baseUrl: 'https://music.invalid', username: 'tester', token: 'fake-token', userId: 'u', deviceId: 'd' };
const tick = () => new Promise(resolve => setImmediate(resolve));
function fixture() {
  const local = storage();
  const auth = { session: { userId: 'a' } };
  const cloud = new Map();
  const calls = [];
  let fail = false;
  let pullHook = null;
  const lib = load('lib/music/library.ts', {
    react: { useSyncExternalStore() {} }, '../storage': local,
    '../cloud': {
      pullCloudMusic: async (client, id) => { const value = cloud.get(`${client.session.userId}:${id}`); if (pullHook) await pullHook(); return value === undefined ? {} : { [field]: value }; },
      saveCloudMusic: async (client, id, name, json, time) => { calls.push({ account: client.session.userId, id, name, json, time }); if (fail) throw Error('offline'); cloud.set(`${client.session.userId}:${id}`, json); }
    }, '../store/clients': { authClient: auth },
    './sources': { normalizeServerUrl: v => v, blockedOnThisPage: () => false, jellyfinSignIn: async () => ({ token: server.token, userId: server.userId }) },
    './chartCatalog': {}, './taste': { emptyTaste: () => ({}), parseTaste: () => ({}) },
    './types': { emptyCollections: () => ({}), MusicError: Error }
  });
  return { lib, local, auth, cloud, calls, setFail: v => { fail = v; }, setPullHook: v => { pullHook = v; } };
}
test('remote config and disconnect restore to the same profile; missing field keeps local', async () => {
  const f = fixture();
  f.cloud.set('a:p1', JSON.stringify(server));
  f.lib.syncMusicProfile('a', 'p1', 'en-US'); await tick();
  assert.equal(f.lib.musicLibrary.get().server.token, server.token);
  f.cloud.delete('a:p1'); await f.lib.refreshMusicServer();
  assert.equal(f.lib.musicLibrary.get().server.token, server.token);
  f.lib.syncMusicProfile('a', 'p2', 'en-US'); await tick();
  assert.equal(f.lib.musicLibrary.get().server, null);
  f.lib.syncMusicProfile('a', 'p1', 'en-US'); await tick();
  f.cloud.set('a:p1', 'null'); await f.lib.refreshMusicServer();
  assert.equal(f.lib.musicLibrary.get().server, null);
});
test('offline disconnection is queued and retries with its original timestamp', async () => {
  const f = fixture();
  f.cloud.set('a:p1', JSON.stringify(server)); f.lib.syncMusicProfile('a', 'p1', 'en-US'); await tick();
  f.setFail(true); f.lib.disconnectMusicServer(); await tick();
  assert.equal(f.lib.musicLibrary.get().server, null);
  assert.equal(f.calls[0].json, 'null');
  const original = f.calls[0].time;
  f.setFail(false); await f.lib.refreshMusicServer();
  assert.equal(f.calls[1].time, original);
  assert.equal(f.cloud.get('a:p1'), 'null');
  assert.equal(f.local.loadStored('arvio.web.music.server-pending:a:p1', null), null);
});
test('pending edit stays scoped to its account when the user changes accounts', async () => {
  const f = fixture(); f.lib.syncMusicProfile('a', 'p1', 'en-US'); await tick();
  f.setFail(true); f.lib.disconnectMusicServer(); await tick();
  f.auth.session = { userId: 'b' }; f.setFail(false);
  f.lib.syncMusicProfile('b', 'p1', 'en-US'); await tick(); await f.lib.refreshMusicServer();
  assert.equal(f.calls.length, 1);
  assert.equal(f.cloud.has('b:p1'), false);
  f.auth.session = { userId: 'a' }; f.lib.syncMusicProfile('a', 'p1', 'en-US'); await tick();
  assert.equal(f.cloud.get('a:p1'), 'null');
});
test('server merge keeps unknown fields and rejects stale reconnect after disconnect', () => {
  const key = `p:p1:${field}`;
  const make = (value, time) => ({ profiles: [{ id: 'p1' }], profileSettingsById: { p1: value === undefined ? {} : { [field]: value } }, fieldUpdatedAt: time ? { [key]: time } : {} });
  const saved = make(JSON.stringify(server), 100);
  assert.equal(mergeTimestampedSettings(saved, make(undefined, 0)).profileSettingsById.p1[field], JSON.stringify(server));
  const disconnected = make('null', 200);
  assert.equal(mergeTimestampedSettings(disconnected, saved).profileSettingsById.p1[field], 'null');
  assert.equal(mergeTimestampedSettings(saved, disconnected).profileSettingsById.p1[field], 'null');
});
test('explicit connection writes a token to the selected profile without the password', async () => {
  const f = fixture(); f.lib.syncMusicProfile('a', 'p1', 'en-US'); await tick();
  await f.lib.connectMusicServer('JELLYFIN', server.baseUrl, server.username, 'not-in-snapshot'); await tick();
  const saved = JSON.parse(f.cloud.get('a:p1'));
  assert.equal(saved.token, server.token);
  assert.equal(saved.userId, server.userId);
  assert.ok(saved.deviceId);
  assert.equal(Object.hasOwn(saved, 'password'), false);
  assert.equal(f.cloud.has('a:p2'), false);
});
