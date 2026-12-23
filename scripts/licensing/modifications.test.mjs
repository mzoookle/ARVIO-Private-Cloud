// SPDX-License-Identifier: Apache-2.0
import test from 'node:test';
import assert from 'node:assert/strict';
import { notice, policy, checkNotice, verifyChanges } from './modifications.mjs';

test('requires a prominent header and allows interpreter and document prologues', () => {
  for (const [path, start] of [['web/a.tsx', ''], ['web/b.cjs', '#!/usr/bin/env node\r\n'],
      ['web/a.css', '@charset "UTF-8";\n'], ['netlify-auth-site/a.html', '<!doctype html>\n'],
      ['web/.env.example', ''], ['web/README.md', '']]) {
    const rule = policy(path);
    assert.ok(checkNotice(rule, start + rule.header + '\r\nbody'));
    assert.ok(!checkNotice(rule, 'body\n' + rule.header));
  }
});

test('package notice must be top-level metadata', () => {
  const rule = policy('netlify-auth-site/package.json');
  assert.ok(checkNotice(rule, JSON.stringify({ arvioModificationNotice: notice })));
  assert.ok(!checkNotice(rule, JSON.stringify({ description: notice })));
  assert.throws(() => checkNotice(rule, '{'));
});

test('companion notices bind to the exact JSON path', () => {
  const rule = policy('web/public/i18n/fr.json');
  assert.equal(rule.path, 'web/public/i18n/fr.json.license');
  assert.ok(checkNotice(rule, rule.text));
  assert.ok(!checkNotice(rule, policy('web/lib/i18n/fr.json').text));
  assert.throws(() => verifyChanges([['M', 'web/public/i18n/fr.json']], () => ''), /fr.json.license/);
});

test('unknown formats and type changes require review', () => {
  for (const entry of [['M','web/settings.json'], ['M','web/logo.png'], ['T','web/x.ts']]) {
    assert.throws(() => verifyChanges([entry], () => ''), /review required/);
  }
});

test('only modified paths count and all errors are reported together', () => {
  const changes = [['A','web/new.js'], ['D','web/old.js'], ['M','web/a.ts'], ['M','web/b.ts']];
  const result = verifyChanges(changes, path => policy(path).header);
  assert.deepEqual(result, { header: 2, package: 0, companion: 0 });
  assert.throws(() => verifyChanges(changes, () => ''), /web\/a.ts.*web\/b.ts/s);
});
