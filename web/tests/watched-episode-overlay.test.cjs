// Guard the episode-only overlay and matching compact Web badge styles.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const read = (file) => fs.readFileSync(path.join(__dirname, '..', file), 'utf8');
const media = read('components/media/MediaCard.tsx');
const episode = read('components/details/EpisodeCard.tsx');
const globalCss = read('app/globals.css');
const detailsCss = read('components/details/details.css');

test('shared movie and series cards render only the compact watched check', () => {
  assert.doesNotMatch(media, /has-watched-overlay|className="watched-overlay"/);
  assert.match(media, /\{watched && <span className="watched-badge"[^>]*><Check size=\{13\}/);
  assert.doesNotMatch(globalCss, /has-watched-overlay/);
});

test('dedicated watched episode cards keep the full overlay and compact badge', () => {
  assert.match(episode, /\{watched && \(\s*<span className="episode-watched-overlay"/);
  assert.match(episode, /\{watched && <span className="episode-card-watched"/);
  assert.match(detailsCss, /\.episode-art-card\.is-watched:is\(:hover, :focus-visible\) \.episode-watched-overlay/);
  assert.match(detailsCss, /@media \(max-width: 680px\) \{\s*\.episode-art-card\.is-watched \.episode-watched-overlay \{ display: none; \}/);
});

for (const [name, css, selector] of [
  ['movie and series', globalCss, '.media-card .watched-badge'],
  ['episode', detailsCss, '.episode-card-watched']
]) {
  test(`${name} compact badge uses an accent outline, check and translucent fill`, () => {
    const start = css.indexOf(`${selector} {`);
    assert.ok(start >= 0);
    const block = css.slice(start, css.indexOf('}', start));
    assert.match(block, /color: var\(--accent, #fff\)/);
    assert.match(block, /border: 1px solid var\(--accent, #fff\)/);
    assert.match(block, /background: color-mix\(in srgb, var\(--accent, #fff\) 20%, transparent\)/);
  });
}
