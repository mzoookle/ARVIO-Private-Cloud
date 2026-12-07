const test = require('node:test');
const assert = require('node:assert/strict');
const {load} = require('./load.cjs');
const provider = load('lib/youtube/provider.ts', {}, {fetch});
const library = load('lib/youtube/library.ts', {'./provider': provider});
const wire = {videoId:'aBc123_-XyZ', title:'Example', author:'Channel', lengthSeconds:125, liveNow:false};
const video = provider.parseYoutubeVideo(wire);
const saved = {...wire,resumePositionMs:42000,resumeDurationMs:125000};
const rootFor = history => ({profileSettingsById:{p:{youtubeHistoryJson:JSON.stringify({history})}}});

test('Android resume data survives Web history serialization and writes', () => {
  const root = rootFor([saved]);
  const data = library.readLibrary(root,'p');
  assert.equal(data.history[0].resumePositionMs,42000);
  assert.equal(data.history[0].resumeDurationMs,125000);
  data.history = library.watched(data.history,video);
  library.writeField(root,'p','history',data,100);
  assert.equal(library.readLibrary(root,'p').history[0].resumePositionMs,42000);
  assert.equal(JSON.parse(root.profileSettingsById.p.youtubeHistoryJson).history[0].resumeDurationMs,125000);
});
test('legacy history and completed zero positions remain distinguishable', () => {
  assert.equal(library.readLibrary(rootFor([wire]),'p').history[0].resumePositionMs,undefined);
  const data = library.readLibrary(rootFor([{...saved,resumePositionMs:0}]),'p');
  assert.equal(data.history[0].resumePositionMs,0);
  assert.equal(JSON.parse(library.encodeField('history',data)).history[0].resumePositionMs,0);
});
test('invalid checkpoints are ignored, valid positions are clamped to duration', () => {
  for (const value of [-1,1.5,'42000',Infinity,Number.MAX_SAFE_INTEGER])
    assert.equal(library.readLibrary(rootFor([{...saved,resumePositionMs:value}]),'p').history[0].resumePositionMs,undefined);
  assert.equal(library.readLibrary(rootFor([{...saved,resumePositionMs:150000}]),'p').history[0].resumePositionMs,125000);
});
test('resume data remains in history only, isolated by profile, and is removed with history', () => {
  const root = rootFor([saved]);
  const data = library.readLibrary(root,'p');
  data.watchLater = data.history;
  library.writeField(root,'p','watchLater',data);
  assert.equal(JSON.parse(root.profileSettingsById.p.youtubeWatchLaterJson).watchLater[0].resumePositionMs,undefined);
  assert.equal(library.readLibrary(root,'other').history.length,0);
  data.history = [];
  library.writeField(root,'p','history',data);
  assert.equal(library.readLibrary(root,'p').history.length,0);
});
