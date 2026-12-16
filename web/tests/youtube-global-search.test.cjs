const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { load } = require('./load.cjs');
const { canUseGlobalYoutubeSearch, globalYoutubeQuery, globalYoutubeDuration } = load('lib/youtube/globalSearch.ts');

test('global YouTube search is adult-only even before the instance is configured', () => {
  assert.equal(canUseGlobalYoutubeSearch({}), true);
  assert.equal(canUseGlobalYoutubeSearch({ isKidsProfile: false }), true);
  assert.equal(canUseGlobalYoutubeSearch({ isKidsProfile: true, allowKidsYoutube: true }), false);
  assert.equal(canUseGlobalYoutubeSearch({ isKidsProfile: true, allowKidsYoutube: false }), false);
  assert.equal(canUseGlobalYoutubeSearch(null), false);
  assert.equal(canUseGlobalYoutubeSearch(undefined), false);
});
test('global query follows the existing Invidious length and whitespace limits', () => {
  assert.equal(globalYoutubeQuery('   '), '');
  assert.equal(globalYoutubeQuery('  Linux & Go #1  '), 'Linux & Go #1');
  assert.equal(globalYoutubeQuery('x'.repeat(500)).length, 200);
});
test('landscape result cards display live and duration labels correctly', () => {
  assert.equal(globalYoutubeDuration(null, true), 'LIVE');
  assert.equal(globalYoutubeDuration(null, false), '');
  assert.equal(globalYoutubeDuration(125, false), '2:05');
  assert.equal(globalYoutubeDuration(3725, false), '1:02:05');
  assert.equal(globalYoutubeDuration(-1, false), '');
});
test('global selector isolates the Invidious search from TMDB and uses profile-scoped selection', () => {
  const screen = fs.readFileSync(path.join(__dirname, '../components/search/SearchScreen.tsx'), 'utf8');
  assert.ok(screen.includes('youtubeAvailable && youtubeSelection === youtubeScope'));
  assert.ok(screen.includes('if (youtubeMode || showRows)'));
  assert.ok(screen.includes('!youtubeMode && !searching'));
  assert.ok(screen.includes('youtubeMode ? <GlobalYoutubeResults key={youtubeScope}'));
});
test('global results reuse synced configuration, cancel obsolete requests, and launch the shared player with external fallback', () => {
  const screen = fs.readFileSync(path.join(__dirname, '../components/search/GlobalYoutubeResults.tsx'), 'utf8');
  assert.ok(screen.includes('useSyncedYoutubeOrigin(accountId,activeProfile?.id)'));
  assert.ok(screen.includes('provider.search(query, page, controller.signal)'));
  assert.ok(screen.includes('clearTimeout(timer); controller.abort()'));
  assert.ok(screen.includes('href={provider.watchUrl(video)}'));
  assert.ok(screen.includes('target="_blank" rel="noopener noreferrer"'));
  assert.ok(!screen.includes('<video '));
  assert.ok(!screen.includes('openDetails('));
  assert.ok(screen.includes('useYoutubeLibrary(accountId,profileId)'));
  assert.ok(screen.includes('<YoutubeWebPlayer'));
  assert.ok(screen.includes('saveYoutubeCheckpoint'));
  assert.ok(screen.includes('canUseGlobalYoutubeSearch(activeProfile)'));
});
