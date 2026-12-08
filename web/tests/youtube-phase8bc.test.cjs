const test = require('node:test');
const assert = require('node:assert/strict');
const { load } = require('./load.cjs');
const { youtubeResumeStart, youtubeCheckpoint, applyYoutubeCheckpoint, YoutubeCheckpointQueue, requireYoutubeProfileNotDeleted } = load('lib/youtube/playbackHistory.ts');
const { youtubeQualities } = load('lib/youtube/quality.ts');
const video = {id:'aBc123_-XyZ',title:'Video',author:'Channel',durationSeconds:120,live:false};
const empty = () => ({subscriptions:[],history:[],watchLater:[],playlists:[]});
const plain = value => JSON.parse(JSON.stringify(value));
const tick = () => new Promise(resolve => setImmediate(resolve));

test('resume uses Android millisecond fields, not live, invalid, short or completed positions', () => {
  assert.equal(youtubeResumeStart({...video,resumePositionMs:33000,resumeDurationMs:120000}),33000);
  for (const v of [undefined, {...video,live:true,resumePositionMs:33000}, {...video,resumePositionMs:4999}, {...video,resumePositionMs:120000}, {...video,resumePositionMs:Infinity}, {...video,resumePositionMs:-1}]) assert.equal(youtubeResumeStart(v),0);
});
test('checkpoint validates duration, clamps position and only resets on genuine completion', () => {
  assert.deepEqual(plain(youtubeCheckpoint(23.456,120)),{positionMs:23456,durationMs:120000});
  assert.deepEqual(plain(youtubeCheckpoint(119.8,120,true)),{positionMs:0,durationMs:120000});
  assert.deepEqual(plain(youtubeCheckpoint(30,120,true)),{positionMs:30000,durationMs:120000});
  assert.deepEqual(plain(youtubeCheckpoint(125,120)),{positionMs:120000,durationMs:120000});
  assert.deepEqual(plain(youtubeCheckpoint(30,NaN)),{positionMs:30000});
  assert.equal(youtubeCheckpoint(NaN,120),null);
});
test('first checkpoint moves history to front; subsequent checkpoints preserve other entries and collections', () => {
  const another = {...video,id:'bbbbbbbbbbb',resumePositionMs:12345};
  const lib = {...empty(), history:[another], watchLater:[video]};
  const first = applyYoutubeCheckpoint(lib,video,{positionMs:15000,durationMs:120000},true);
  assert.equal(first.history[0].id,video.id);
  assert.equal(first.history[1],another);
  assert.equal(first.watchLater,lib.watchLater);
  const next = applyYoutubeCheckpoint(first,video,{positionMs:30000,durationMs:120000},false);
  assert.equal(next.history[0].resumePositionMs,30000);
  assert.equal(next.history[1],another);
  assert.equal(applyYoutubeCheckpoint(next,video,{positionMs:30000,durationMs:120000},false),next);
});
test('deleted history is not resurrected by subsequent samples; live videos do not write', () => {
  const lib = empty();
  assert.equal(applyYoutubeCheckpoint(lib,video,{positionMs:30000},false),lib);
  assert.equal(applyYoutubeCheckpoint(lib,{...video,live:true},{positionMs:30000},true),lib);
});
test('serialized checkpoint queue coalesces concurrent samples and retains first flag until success', async () => {
  const calls=[]; let resolve;
  const queue=new YoutubeCheckpointQueue((sample,first)=>{calls.push([sample.positionMs,first]);return new Promise(r=>{resolve=r;});});
  queue.submit({positionMs:1000}); queue.submit({positionMs:2000}); queue.submit({positionMs:3000});
  assert.deepEqual(calls,[[1000,true]]); resolve(true); await tick();
  assert.deepEqual(calls,[[1000,true],[3000,false]]); resolve(true); await tick();
  queue.submit({positionMs:3000}); await tick(); assert.equal(calls.length,2);
});
test('failed save retries latest checkpoint on next sample without a tight loop', async () => {
  const calls=[];
  const queue=new YoutubeCheckpointQueue(async (sample,first)=>{calls.push([sample.positionMs,first]);return calls.length>1;});
  queue.submit({positionMs:1000}); await tick(); assert.deepEqual(calls,[[1000,true]]);
  queue.submit({positionMs:2000}); await tick(); queue.submit({positionMs:3000}); await tick();
  assert.deepEqual(calls,[[1000,true],[2000,true],[3000,false]]);
});
test('quality labels sort by height but preserve DASH representation indices', () => {
  const qualities = youtubeQualities([{id:'low',height:480,codecs:'avc1.123',bandwidth:500000},{id:'high',height:2160,codecs:'av01.123',bandwidth:12000000},{id:'bad',height:0},{id:'high',height:2160},{id:'mid',height:1080,codec:'vp09.123'}]);
  assert.deepEqual(plain(qualities.map(q=>[q.id,q.label,q.index])),[['high','2160p · AV1',1],['mid','1080p · VP9',4],['low','480p · H.264',0]]);
});

test('a session opened without history remains read-only after Cloud recovers', async () => {
  const writes = [];
  let cloudAvailable = false;
  const queue = new YoutubeCheckpointQueue(async (sample, first) => { writes.push([sample, first]); return cloudAvailable; }, false);
  queue.submit({positionMs:1000}); await tick();
  cloudAvailable = true;
  queue.submit({positionMs:2000}); await tick();
  queue.submit({positionMs:0}); await tick();
  assert.deepEqual(writes, []);
  const reopened = new YoutubeCheckpointQueue(async (sample, first) => { writes.push([sample, first]); return true; }, true);
  reopened.submit({positionMs:30000}); await tick();
  assert.deepEqual(writes, [[{positionMs:30000}, true]]);
});
test('deleted-profile tombstones prevent writes, including nested legacy JSON', () => {
  for (const ids of [['removed'], JSON.stringify(['removed']), JSON.stringify(JSON.stringify(['removed']))]) {
    assert.throws(() => requireYoutubeProfileNotDeleted({deletedProfileIds:ids}, 'removed'));
    assert.doesNotThrow(() => requireYoutubeProfileNotDeleted({deletedProfileIds:ids}, 'active'));
  }
  assert.doesNotThrow(() => requireYoutubeProfileNotDeleted({}, 'active'));
  for (const ids of ['not JSON', {}, 42]) assert.throws(() => requireYoutubeProfileNotDeleted({deletedProfileIds:ids}, 'active'));
});
