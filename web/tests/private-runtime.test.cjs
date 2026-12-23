// SPDX-License-Identifier: Apache-2.0
const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const {load, storage} = require('./load.cjs');
const flags = {NEXT_PUBLIC_SELF_HOSTED:'true', NEXT_PUBLIC_ARVIO_PRIVATE_DISTRIBUTION:'true'};

function browser(origin, env = flags) {
  const window = Object.assign(new EventTarget(), {location: {origin}, localStorage: new Map()});
  window.localStorage.getItem = key => window.localStorage.get(key) ?? null;
  window.localStorage.setItem = (key, value) => window.localStorage.set(key, value);
  const globals = {window, Event, process: {env}};
  const config = load('lib/config.ts', {}, globals);
  const provider = load('lib/youtube/provider.ts');
  const youtube = load('lib/youtube/config.ts', {
    './provider':provider, react:{useSyncExternalStore:(_subscribe, read) => read()}
  }, globals);
  const sponsor = load('lib/youtube/sponsor.ts', {'./provider':provider});
  const sync = load('lib/youtube/sponsorSync.ts', {
    react:{}, '../cloud':{}, '../store/clients':{}, '../store':{}, './library':{}, './sponsor':sponsor
  }, globals);
  return {window, config, youtube, sync};
}

function runtime(env) {
  return load('app/api/selfhost-config/route.ts', {
    '@/lib/selfhostRuntimeConfig': load('lib/selfhostRuntimeConfig.ts')
  }, {process: {env}});
}

test('one private client restores sessions before bootstrap and follows two deployments', async () => {
  const client = browser('https://a.example:8443');
  const {window, config, youtube, sync} = client;
  const store = storage();
  const {AuthClient, SESSION_KEY} = load('lib/auth.ts', {'./config':config, './storage':store, './http':{}});
  store.saveStored(SESSION_KEY, {accessToken:'session', provider:'netlify'});
  assert.equal(new AuthClient().session.accessToken, 'session');
  assert.equal(config.hasPrivateCloudConfig(), true);
  assert.equal(config.getAuthPortalUrl(), 'https://a.example:8443/portal/');
  assert.equal(youtube.defaultYoutubeOrigin(), '');
  const env = {...flags, ARVIO_PRIVATE_CLOUD_URL:'http://arvio-cloud:3000', APP_ANON_KEY:'test-secret'};
  const handler = runtime(env);
  for (const host of ['a.example:8443', 'b.example']) {
    window.location.origin = 'https://' + host;
    env.YOUTUBE_DEFAULT_INVIDIOUS_URL = 'https://video.' + host + '/';
    env.YOUTUBE_DEFAULT_SPONSORBLOCK_URL = 'https://skip.' + host;
    const response = handler.GET();
    assert.match(response.headers.get('cache-control'), /no-store/);
    const script = await response.text();
    assert.doesNotMatch(script, /arvio-cloud|test-secret/);
    vm.runInNewContext(script, {window});
    assert.equal(config.config.netlifyBackendUrl, 'https://' + host + '/api/cloud');
    assert.equal(config.getAuthPortalUrl(), 'https://' + host + '/portal/');
    assert.equal(youtube.useYoutubeOrigin(), 'https://video.' + host);
    assert.equal(sync.defaultSponsorOrigin(), 'https://skip.' + host);
  }
  youtube.saveYoutubeOrigin('https://personal.example');
  assert.equal(youtube.useYoutubeOrigin(), 'https://personal.example');
  youtube.saveYoutubeOrigin('');
  assert.equal(youtube.useYoutubeOrigin(), '');
});

test('runtime endpoint overrides and legacy public aliases stay separate from internal routing', async () => {
  const {window, config, youtube, sync} = browser('https://browser.example');
  const env = {...flags, ARVIO_PUBLIC_ORIGIN:'https://public.example/',
    YOUTUBE_DEFAULT_INVIDIOUS_URL:'', YOUTUBE_DEFAULT_SPONSORBLOCK_URL:'',
    NEXT_PUBLIC_ARVIO_AUTH_PORTAL_URL:'https://legacy.example/login/',
    NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL:'https://video.example',
    NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL:'https://skip.example'};
  const handler = runtime(env);
  vm.runInNewContext(await handler.GET().text(), {window});
  assert.equal(config.getAuthPortalUrl(), 'https://legacy.example/login/');
  assert.equal(config.config.netlifyBackendUrl, 'https://public.example/api/cloud');
  assert.equal(youtube.defaultYoutubeOrigin(), 'https://video.example');
  assert.equal(sync.defaultSponsorOrigin(), 'https://skip.example');
  env.ARVIO_AUTH_PORTAL_URL = 'https://login.example/portal/';
  env.ARVIO_PUBLIC_CLOUD_URL = 'https://api.example/custom/';
  env.YOUTUBE_DEFAULT_INVIDIOUS_URL = 'https://new.example';
  vm.runInNewContext(await handler.GET().text(), {window});
  assert.equal(config.getAuthPortalUrl(), 'https://login.example/portal/');
  assert.equal(config.config.netlifyBackendUrl, 'https://api.example/custom');
  assert.equal(youtube.defaultYoutubeOrigin(), 'https://new.example');
});

test('reject unsafe public values before serialization and reject paths on origins', async () => {
  for (const bad of ['http://secret.example', 'https://user:secret@host.example',
    'https://host.example/?secret', 'https://host.example/#secret', 'https://host.example\\secret',
    '//secret.example', 'javascript:secret', 'https://host.example/ secret']) {
    const script = await runtime({...flags, ARVIO_PUBLIC_ORIGIN:bad, ARVIO_AUTH_PORTAL_URL:bad,
      ARVIO_PUBLIC_CLOUD_URL:bad, YOUTUBE_DEFAULT_INVIDIOUS_URL:bad, YOUTUBE_DEFAULT_SPONSORBLOCK_URL:bad}).GET().text();
    assert.doesNotMatch(script, /secret/);
  }
  const bad = 'https://example.org/path';
  const script = await runtime({...flags, ARVIO_PUBLIC_ORIGIN:bad, YOUTUBE_DEFAULT_INVIDIOUS_URL:bad,
    YOUTUBE_DEFAULT_SPONSORBLOCK_URL:bad}).GET().text();
  assert.doesNotMatch(script, /example.org/);
});

test('no automatic private cloud on HTTP, during static rendering, or for local-only builds', () => {
  assert.equal(browser('http://browser.example').config.hasPrivateCloudConfig(), false);
  assert.equal(browser('https://local.example', {NEXT_PUBLIC_SELF_HOSTED:'true'}).config.hasPrivateCloudConfig(), false);
  assert.equal(load('lib/config.ts', {}, {process:{env:flags}}).config.netlifyBackendUrl, '');
});

test('private recipe has no endpoint build arguments or deployment URL values', () => {
  const recipe = fs.readFileSync(path.join(__dirname, '../private-cloud.Dockerfile'), 'utf8');
  assert.doesNotMatch(recipe, /ARVIO_PUBLIC_ORIGIN|YOUTUBE_DEFAULT_|ARVIO_(AUTH_PORTAL|PRIVATE_CLOUD|PUBLIC_CLOUD)_URL/);
  assert.match(recipe, /NEXT_PUBLIC_ARVIO_PRIVATE_DISTRIBUTION=true/);
});
