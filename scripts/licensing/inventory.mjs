// SPDX-License-Identifier: Apache-2.0
// Read committed or staged build inputs. No image build, network, npm install or deployment config.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { verifyChanges } from './modifications.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const dir = root + 'distribution/licensing/';
const args = process.argv.slice(2);
const staged = args.includes('--staged');
const modes = args.filter(arg => arg !== '--staged');
const mode = modes[0] ?? '--check';
if (!['--check', '--write'].includes(mode) || modes.length > 1) {
  throw Error('Usage: node scripts/licensing/inventory.mjs [--check|--write] [--staged]');
}
const git = (...args) => execFileSync('git', args, {cwd: root, maxBuffer: 32 * 1024 * 1024});
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const text = (...args) => git(...args).toString('utf8');
const split = value => value.split('\0').filter(Boolean);
const read = (ref, path) => git('show', ref + ':' + path);
const head = staged ? text('write-tree').trim() : text('rev-parse', 'HEAD').trim();
const upstream = JSON.parse(read(head, 'distribution/licensing/upstream.json'));
const attribution = read(head, 'NOTICE').toString('utf8');
for (const line of [upstream.copyright, upstream.repository, 'https://github.com/mzoookle/ARVIO-Private-Cloud']) {
  if (!attribution.split(/\r?\n/).includes(line)) throw Error('Review fork NOTICE: missing ' + line);
}
for (const file of ['LICENSE', 'NOTICE']) {
  if (!read(head, file).equals(read(head, 'netlify-auth-site/licenses/' + file))) {
    throw Error('Refresh the cloud and portal license copy of ' + file);
  }
}
if (!read(head, 'web/NOTICE').equals(read(head, 'NOTICE'))) throw Error('Refresh web/NOTICE');
const base = upstream.commit;
if (!/^[a-f0-9]{40}$/.test(base)) throw Error('Expected a pinned upstream commit');
try {
  git('cat-file', '-e', base + '^{commit}');
} catch {
  throw Error('Upstream commit unavailable. Fetch ' + upstream.tag + ' from ' + upstream.repository);
}
for (const ref of [base, head]) {
  for (const path of ['LICENSE', 'web/LICENSE']) {
    const bytes = read(ref, path);
    if (sha(bytes) !== upstream.licenseSha256 || !bytes.toString().includes(upstream.copyright)) {
      throw Error('Review changed license or attribution at ' + ref + ':' + path);
    }
  }
}
const notices = split(text('ls-tree', '-rz', '--name-only', base))
  .filter(path => /(^|\/)notice(\.[^/]+)?$/i.test(path));
if (JSON.stringify(notices) !== JSON.stringify(upstream.projectNoticeFiles)) {
  throw Error('Review upstream NOTICE files: ' + JSON.stringify(notices));
}
const rows = new Map();
function report(name, header, entries) {
  const lines = [header, ...entries].map(fields => fields.map(v => {
    if (typeof v !== 'string' || /[\t\r\n]/.test(v)) throw Error('Invalid field in ' + name);
    return v;
  }).join('\t'));
  rows.set(name, lines.join('\n') + '\n');
}

const paths = ['netlify-auth-site', 'web'];
report('trees.tsv', ['directory', 'upstream_git_tree', 'fork_git_tree'], paths.map(path => [
  path, text('rev-parse', base + ':' + path).trim(), text('rev-parse', head + ':' + path).trim()
]));
// Direct tree comparison also works for squashed fork merges. Treat renames as delete/add.
const diff = split(text('diff', '--no-renames', '--name-status', '-z', base, head, '--', ...paths));
const changes = [];
for (let i = 0; i < diff.length; i += 2) changes.push([diff[i], diff[i+1]]);
const coverage = verifyChanges(changes, path => read(head, path).toString('utf8'));
console.log('Modification notices:', coverage);
report('changes.tsv', ['status', 'path'], changes);

const packages = [];
const cloudDir = paths[0] + '/private-cloud/runtime';
const parentLock = JSON.parse(read(head, paths[0] + '/package-lock.json')).packages;
const evidenceDir = 'web/distribution-sources/notices/';
const evidence = JSON.parse(read(head, evidenceDir + 'evidence.json'));
const used = new Set();
for (const [image, path] of [['arvio-cloud', cloudDir], ['arvio-web', paths[1]]]) {
  const lock = JSON.parse(read(head, path + '/package-lock.json'));
  const manifest = JSON.parse(read(head, path + '/package.json'));
  if (lock.lockfileVersion !== 3 || !lock.packages?.['']) throw Error('Review lock format: ' + path);
  for (const key of Object.keys(lock.packages).sort()) {
    const pkg = lock.packages[key];
    if (!key || pkg.dev === true) continue;
    const name = key.slice(key.lastIndexOf('node_modules/') + 'node_modules/'.length);
    const direct = key === 'node_modules/' + name && [manifest.dependencies, manifest.optionalDependencies]
      .some(deps => Object.hasOwn(deps ?? {}, name));
    if (path === cloudDir) {
      const original = parentLock[key];
      if (!original || !pkg.integrity || original.dev ||
          ['version', 'resolved', 'integrity', 'license'].some(field => original[field] !== pkg[field])) {
        throw Error('Cloud runtime dependency drift from main lock: ' + key);
      }
    }
    const declared = typeof pkg.license === 'string' && pkg.license.trim();
    let license = declared;
    let source = 'lock';
    if (!declared) {
      const item = path === 'web' && evidence[key];
      if (!item || !item.license || !item.integrity || item.integrity !== pkg.integrity ||
          item.version !== pkg.version || !item.source) throw Error('Review license metadata for ' + key);
      source = item.source;
      license = item.license;
      used.add(key);
    }
    packages.push([image, key, pkg.name || name, pkg.version, direct ? 'direct' : 'transitive',
      pkg.optional ? 'yes' : 'no', license, source]);
  }
}
if (used.size !== Object.keys(evidence).length) throw Error('Remove stale web license evidence');
report('npm.tsv', ['image','lock_path','name','version','dependency','optional','license','evidence'], packages);

const assets = [];
for (const [image, path] of [['arvio-portal','netlify-auth-site/assets'], ['arvio-web','web/public']]) {
  for (const file of split(text('ls-tree', '-rz', '--name-only', head, '--', path))) {
    const bytes = read(head, file);
    assets.push([image, file, String(bytes.length), sha(bytes)]);
  }
}
report('assets.tsv', ['image','path','bytes','sha256'], assets);
const files = ['netlify-auth-site/private-cloud/Dockerfile','netlify-auth-site/Dockerfile','web/private-cloud.Dockerfile', 'web/Dockerfile', 'web/.dockerignore', 'scripts/containers/web-context.mjs'];
const noticeFiles = split(text('ls-tree', '-rz', '--name-only', head, '--', evidenceDir));
const inputs = [...files, ...noticeFiles, 'web/scripts/collect-licenses.mjs', 'netlify-auth-site/scripts/cloud-notices.mjs',
  'netlify-auth-site/private-cloud/check-routes.js', ...[...paths, cloudDir].flatMap(d => [d + '/package.json', d + '/package-lock.json']), 'compose.yaml', 'compose.android.yaml',
  'compose.ghcr.yaml', 'compose.loopback.yaml', '.env.example', 'netlify-auth-site/.dockerignore'];
report('inputs.tsv', ['path','sha256'], inputs.map(path => [path, sha(read(head, path))]));
for (const [name, contents] of rows) {
  if (mode === '--write') writeFileSync(dir + name, contents);
  else if ((staged ? read(head, 'distribution/licensing/' + name).toString('utf8')
    : readFileSync(dir + name, 'utf8')).replaceAll('\r\n', '\n') !== contents) {
    throw Error('Stale ' + name + '. Review the selected inputs, then run with --write.');
  }
  console.log(name, contents.split('\n').length - 2, 'records');
}
console.log('Version-pinned supplemental license records:', used.size);
console.log('Compared inputs at', head, 'to', base);
