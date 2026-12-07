const { test } = require('node:test');
const assert = require('node:assert/strict');
const { mergeAccountFields } = require('../netlify/functions/_sync-merge');
const key = 'g:youtubeInstanceUrl';
const a = 'https://a.example.net';
const b = 'https://b.example.net';
const state = (value, version) => ({ ...(value === undefined ? {} : { youtubeInstanceUrl: value }), fieldUpdatedAt: { [key]: version } });
const check = (stored, incoming, expected, version) => {
  const result = mergeAccountFields(stored, incoming);
  assert.equal(result.youtubeInstanceUrl, expected);
  assert.equal(result.fieldUpdatedAt[key], version);
};
test('legacy uploader cannot erase instance', () => check(state(a, 100), {}, a, 100));
test('legacy uploader cannot attach orphan timestamp to stored URL', () => check(state(a, 100), state(undefined, 200), a, 100));
test('first configured URL persists', () => check({}, state(a, 100), a, 100));
test('older URL cannot replace newer URL', () => check(state(a, 100), state(b, 99), a, 100));
test('newer URL replaces older URL', () => check(state(a, 100), state(b, 101), b, 101));
test('disable survives legacy upload', () => check(state('', 101), {}, '', 101));
test('newer explicit disable wins', () => check(state(a, 100), state('', 101), '', 101));
test('equal timestamp tie converges', () => {
  check(state(a, 1), state(b, 1), b, 1);
  check(state(b, 1), state(a, 1), b, 1);
  check(state('', 2), state(a, 2), '', 2);
});
test('absent value does not retain orphan version', () => check(state(undefined, 100), state(undefined, 200), undefined, undefined));
test('profile history and account URL coexist', () => {
  const stored = { ...state(a, 100), profileSettingsById: { p: { youtubeHistoryJson: '[1]' } } };
  const incoming = { profileSettingsById: { p: { musicTasteJson: '{}' } } };
  const result = mergeAccountFields(stored, incoming);
  assert.equal(result.youtubeInstanceUrl, a);
  assert.equal(result.profileSettingsById.p.youtubeHistoryJson, '[1]');
  assert.equal(result.profileSettingsById.p.musicTasteJson, '{}');
});
