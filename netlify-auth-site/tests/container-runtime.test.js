const test = require('node:test');
const assert = require('node:assert/strict');
const { spawnSync } = require('node:child_process');
const path = require('node:path');
const vm = require('node:vm');

function render(env) {
  return spawnSync('sh', [path.join(__dirname, '../portal-entrypoint.sh'), '--print-config'],
    { encoding: 'utf8', env: { PATH: process.env.PATH, ...env } });
}

test('portal requires the public key and origin', () => {
  assert.match(render({}).stderr, /APP_ANON_KEY must be set/);
  assert.match(render({ APP_ANON_KEY: 'test' }).stderr, /ARVIO_WEB_ORIGIN must be set/);
});

test('portal exposes only public values and preserves UTF-8 and JavaScript delimiters', () => {
  const env = {
    APP_ANON_KEY: 'ö"\n\\"); window.unexpected = true; //',
    ARVIO_WEB_ORIGIN: 'https://web.example.org:8443',
    ARVIO_AUTH_PORTAL_ORIGIN: 'https://web.example.org:8443/portal',
    ARVIO_OIDC_ENABLED: 'true',
    ARVIO_OIDC_CLIENT_SECRET: 'never-export-this'
  };
  const { stdout, stderr, status } = render(env);
  assert.equal(status, 0, stderr);
  assert.ok(!stdout.includes(env.ARVIO_OIDC_CLIENT_SECRET));
  const window = {};
  vm.runInNewContext(stdout, { window, atob, TextDecoder });
  assert.deepEqual(window, {
    ARVIO_APP_ANON_KEY: env.APP_ANON_KEY,
    ARVIO_WEB_ORIGIN: env.ARVIO_WEB_ORIGIN,
    ARVIO_AUTH_PORTAL_ORIGIN: env.ARVIO_AUTH_PORTAL_ORIGIN,
    ARVIO_OIDC_ENABLED: true,
    ARVIO_PORTAL_BASE_PATH: '/portal',
    ARVIO_CLOUD_API_BASE_PATH: '/api/cloud'
  });
});

test('release storage is optional and uploads still require attestation when enabled', async t => {
  const common = require('../private-cloud/admin-common');
  t.mock.method(common, 'requireAdmin', async () => ({}));
  const releases = require('../private-cloud/admin-release');
  const old = { ...process.env };
  t.after(() => {
    for (const key of ['ARVIO_RELEASE_BASE_URL', 'ARVIO_RELEASE_ROOT']) {
      if (old[key] === undefined) delete process.env[key];
      else process.env[key] = old[key];
    }
  });
  delete process.env.ARVIO_RELEASE_BASE_URL;
  process.env.ARVIO_RELEASE_ROOT = __filename;
  const list = () => releases.list({ httpMethod: 'GET' });
  const upload = async () => {
    const response = { setHeader() {}, end(body) { this.body = JSON.parse(body); } };
    await releases.upload({ method: 'POST', headers: {} }, response);
    return response;
  };
  assert.deepEqual(JSON.parse((await list()).body), { configured: false, latest: null, releases: [] });
  assert.equal((await upload()).body.error, 'private_releases_disabled');
  process.env.ARVIO_RELEASE_BASE_URL = 'https://web.example.org/updates';
  process.env.ARVIO_RELEASE_ROOT = path.join(__dirname, 'nonexistent-release-fixture');
  assert.equal(JSON.parse((await list()).body).configured, true);
  assert.equal((await upload()).body.error, 'invalid_attestation');
});
