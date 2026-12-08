const test = require('node:test');
const assert = require('node:assert/strict');
const { load } = require('./load.cjs');

test('restricted playback defaults preserve the shared comments preference', () => {
  const entries = new Map();
  const localStorage = { getItem: key => entries.get(key) ?? null, setItem: (key, value) => entries.set(key, String(value)) };
  const p = load('lib/youtube/playbackDefaults.ts', {}, { window: {}, localStorage });
  const key = 'arvio.web.youtube.show-comments.v1';
  p.saveYoutubePlaybackDefaults({ startFullscreen: true, quality: 720, showComments: false }, false);
  assert.equal(entries.has(key), false);
  assert.equal(p.readYoutubePlaybackDefaults().startFullscreen, true);
  assert.equal(p.readYoutubePlaybackDefaults().quality, 720);
  for (const showComments of [true, false]) {
    p.saveYoutubePlaybackDefaults({ startFullscreen: true, quality: 720, showComments });
    p.saveYoutubePlaybackDefaults({ startFullscreen: false, quality: 1080, showComments: !showComments }, false);
    assert.equal(p.readYoutubePlaybackDefaults().showComments, showComments);
    assert.equal(p.readYoutubePlaybackDefaults().startFullscreen, false);
    assert.equal(p.readYoutubePlaybackDefaults().quality, 1080);
  }
});
