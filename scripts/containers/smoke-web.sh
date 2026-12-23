#!/bin/sh
# Verify the final runner without a reverse proxy, private database or credentials.
set -eu
id=$(docker run -d --network none -e ARVIO_PUBLIC_ORIGIN=https://arvio.example.org \
  -e TELEGRAM_API_ID=12345 -e TELEGRAM_API_HASH=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa \
  "${1:-localhost/arvio-web:distribution}")
trap 'docker rm -f "$id" >/dev/null' EXIT
trap 'exit 1' INT TERM
docker exec -i "$id" node --input-type=module <<'JS'
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { setTimeout as delay } from 'node:timers/promises';
const get = path => fetch('http://127.0.0.1:3000/' + path, { signal: AbortSignal.timeout(5000) });
assert.notEqual(process.getuid(), 0);
for (let attempt = 0; attempt < 30; attempt++) {
  if (await get('version.json').then(r => r.ok, () => false)) break;
  await delay(1000);
}
assert.equal((await get('version.json')).status, 200);
const page = await (await get('')).text();
assert.ok(page.includes('/distribution-sources/index.html'));
assert.equal((await get('app-shell-sw.js')).status, 200);
assert.equal((await get('tg-stream-sw.js')).status, 404);
const config = await (await get('api/selfhost-config')).text();
assert.ok(config.includes('https://arvio.example.org/portal'));
assert.ok(config.includes('https://arvio.example.org/api/cloud'));
assert.doesNotMatch(config, /telegram|aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/i);
for (const pkg of ['telegram', '@cryptography/aes']) assert.ok(!existsSync('node_modules/' + pkg));
const base = 'distribution-sources/';
for (const name of ['index.html', 'NOTICE.txt', 'ARVIO-LICENSE.txt', 'codecs/manifest.json',
  'runtime/runtime-downloads.json', 'notices/supplemental/evidence.json', 'notices/private-audit.json', 'arvio-source.json']) {
  const response = await get(base + name);
  assert.equal(response.status, 200, name);
  assert.deepEqual(Buffer.from(await response.arrayBuffer()), readFileSync('public/' + base + name));
}
const { files } = await (await get(base + 'files.json')).json();
for (const name of ["evidence.json", "callsite.txt", "buffers.txt", "whatwg-node.txt", "additional.txt", "libvips.md"]) {
  assert.ok(files.some(item => item.path === "notices/supplemental/" + name), name);
}
assert.ok(files.some(item => item.path === 'arvio-source.tar.gz'));
for (const file of files) {
  const bytes = readFileSync('public/' + base + file.path);
  assert.equal(createHash('sha256').update(bytes).digest('hex'), file.sha256, file.path);
}
console.log('Web runtime and', files.length, 'indexed distribution files passed');
JS
