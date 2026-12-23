'use strict';
// Run inside the image against the private dependency set, without a database.
const assert = require('node:assert/strict');
assert.equal(process.env.ARVIO_PRIVATE_CLOUD, 'true');
const { ROUTES } = require('./server');
for (const route of ROUTES) {
  if (route === 'admin-release') continue;
  assert.equal(typeof require('../netlify/functions/' + route).handler, 'function', route);
}
const admin = require('./admin-release');
assert.equal(typeof admin.list, 'function');
assert.equal(typeof admin.upload, 'function');
console.log('Loaded', ROUTES.size, 'private routes and the release upload handler');
