/*! Modified by the ARVIO Private Cloud contributors from upstream ARVIO. */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const ts = require('typescript');
const { load, storage } = require('./load.cjs');
const { sourceOf, storeSource } = require('./sources.cjs');

// App modules share the browser's Error constructor. Give separately compiled
// test VM modules the same realm for existing instanceof Error handling.
const disabledGlobals = { Error, process: { env: { NEXT_PUBLIC_TELEGRAM_ENABLED: 'false' } } };
const source = relative => sourceOf(relative);

test('saved Telegram source recognition handles missing or malformed shape and absolute or original URLs', () => {
  const enabled = load('lib/config.ts');
  const disabled = load('lib/config.ts', {}, disabledGlobals);
  for (const value of [null, undefined, false, 4, '', '/tg-stream/id', [], {},
    { url: null }, { url: 7 }, { url: {} }, { addonId: [] },
    { url: 'https://media.example/video.mp4' }, { url: 'http://[' },
    { url: 'https://media.example/not-tg-stream/id' }]) {
    assert.equal(disabled.isTelegramSource(value), false);
    assert.doesNotThrow(() => disabled.assertTelegramSourceAvailable(value));
  }
  for (const value of [{ addonId: 'telegram_native' }, { url: '/tg-stream/id' },
    { url: ' https://old-install.example/tg-stream/id?download=1 ' },
    { url: '//old-install.example/tg-stream/id' },
    { url: 'https://relay.example/media?url=%2Ftg-stream%2Fdownload-id&dl=1' },
    { url: 'blob:https://new-install.example/id', originalUrl: '/tg-stream/old-id' }]) {
    assert.equal(disabled.isTelegramSource(value), true);
    assert.equal(disabled.isDisabledTelegramSource(value), true);
    assert.throws(() => disabled.assertTelegramSourceAvailable(value), /Telegram is not available in ARVIO Private Cloud/);
    assert.throws(() => enabled.assertTelegramSourceAvailable(value), /Telegram is not available/);
  }
});

test('disabled Telegram preparation rejects before ordinary playback or provider work', async () => {
  let calls = 0;
  const forbidden = () => { calls++; assert.fail('Telegram preparation reached provider work'); };
  const api = load('lib/prepareBrowserStream.ts', {
    './debrid': {}, './streamCompatibility': { playbackPlan: forbidden },
    './homeServerPlayback': { prepareHomeServerPlayback: forbidden },
    './resolver': { declaredHeaderRelayUrl: forbidden }
  }, disabledGlobals);
  for (const stream of [{ addonId: 'telegram_native', url: 'https://example.test/fixture.mp4' },
    { url: '/tg-stream/saved-id' }, { url: 'https://relay.example/file', originalUrl: '/tg-stream/old-id', homeServer: {} }]) {
    await assert.rejects(api.prepareBrowserStream(stream, {}), /Telegram is not available/);
  }
  assert.equal(calls, 0);
});

test('ordinary playback preparation is unchanged when the Telegram flag is absent', async () => {
  const api = load('lib/prepareBrowserStream.ts', {
    './debrid': { parseDebridStream: () => null, cachedDebridDirectUrl: () => null },
    './streamCompatibility': { playbackPlan: () => ({ route: 'here', method: 'direct' }), streamTransport: () => 'mp4', streamContainer: () => 'mp4' },
    './homeServerPlayback': {}, './resolver': { declaredHeaderRelayUrl: () => null }
  });
  const stream = { addonId: 'addon', url: 'https://example.org/movie.mp4' };
  const result = await api.prepareBrowserStream(stream, {});
  assert.equal(result.url, stream.url);
  assert.equal(result.addonId, stream.addonId);
});

test('new and saved managed Telegram downloads fail clearly before file or network access', async () => {
  const disk = storage();
  const entry = { id: 'saved-tg', scope: 'local:profile', title: 'Fixture', url: '/tg-stream/old-id', status: 'paused', received: 17, total: 100, updatedAt: 1 };
  disk.saveStored('arvio.web.downloads.v1', [entry]);
  const forbidden = () => assert.fail('Disabled download must not reach network or file permission');
  const api = load('lib/downloads.ts', { './storage': disk }, {
    ...disabledGlobals, indexedDB: { open: forbidden }, fetch: forbidden, window: {}
  });
  await assert.rejects(api.startManagedDownload('Fixture', '/tg-stream/new-id', 'local:profile', {}), /Telegram is not available/);
  await api.resumeDownload('saved-tg');
  const saved = api.downloadEntries()[0];
  assert.equal(saved.status, 'failed');
  assert.match(saved.error, /Telegram is not available/);
  assert.equal(saved.received, 17, 'do not truncate existing downloaded bytes');
  assert.equal(saved.url, entry.url, 'retain the saved source for a different build');
  disk.saveStored('arvio.web.downloads.v1', [{ ...entry, url: 'https://relay.example/media?url=%2Ftg-stream%2Fold-id&dl=1' }]);
  await api.resumeDownload('saved-tg');
  assert.match(api.downloadEntries()[0].error, /Telegram is not available/);
});

test('Telegram imports are absent and saved-source actions are guarded', () => {
  const store = source('lib/store.tsx');
  assert.doesNotMatch(store, /import\(["']\.\/telegram["']\)/);
  assert.doesNotMatch(store, /appendTelegramSources|lib\/telegram/);
  assert.match(store, /const playStream = [^\n]+\n\s*if \(isDisabledTelegramSource\(stream\)\)/);
  const details = source('components/details/SourcePicker.tsx');
  // Disabled Telegram rows are locked: no primary action and no row actions.
  assert.match(details, /locked: !stream\.url \|\| telegramDisabled/);
  assert.match(source('components/details/SourceRow.tsx'), /\{!locked && \(sideOptions\.length > 0/);
  for (const handler of ['openExternal', 'copyUrl', 'downloadSource']) {
    assert.match(details, new RegExp('const ' + handler + ' = [^\\n]+\\n\\s*if \\(rejectDisabledTelegram\\(stream\\)\\) return;'));
  }
});
