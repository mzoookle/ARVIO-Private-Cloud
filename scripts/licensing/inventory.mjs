// SPDX-License-Identifier: Apache-2.0
// Read only committed build inputs. No image build, network, npm install or deployment config.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const dir = root + 'distribution/licensing/';
const upstream = JSON.parse(readFileSync(dir + 'upstream.json', 'utf8'));
const mode = process.argv[2] ?? '--check';
if (!['--check', '--write'].includes(mode) || process.argv.length > 3) {
  throw Error('Usage: node scripts/licensing/inventory.mjs [--check|--write]');
}
const git = (...args) => execFileSync('git', args, {cwd: root, maxBuffer: 32 * 1024 * 1024});
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const text = (...args) => git(...args).toString('utf8');
const split = value => value.split('\0').filter(Boolean);
const read = (ref, path) => git('show', ref + ':' + path);
const head = text('rev-parse', 'HEAD').trim();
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
report('changes.tsv', ['status', 'path'], changes);

const packages = [];
for (const [image, path] of [['arvio-cloud', paths[0]], ['arvio-web', paths[1]]]) {
  const lock = JSON.parse(read(head, path + '/package-lock.json'));
  const manifest = JSON.parse(read(head, path + '/package.json'));
  if (lock.lockfileVersion !== 3 || !lock.packages?.['']) throw Error('Review lock format: ' + path);
  for (const key of Object.keys(lock.packages).sort()) {
    const pkg = lock.packages[key];
    if (!key || pkg.dev === true) continue;
    const name = key.slice(key.lastIndexOf('node_modules/') + 'node_modules/'.length);
    const direct = key === 'node_modules/' + name && [manifest.dependencies, manifest.optionalDependencies]
      .some(deps => Object.hasOwn(deps ?? {}, name));
    const license = typeof pkg.license === 'string' && pkg.license.trim() || 'NOASSERTION';
    packages.push([image, key, pkg.name || name, pkg.version, direct ? 'direct' : 'transitive',
      pkg.optional ? 'yes' : 'no', license]);
  }
}
report('npm.tsv', ['image','lock_path','name','version','dependency','optional','declared_license'], packages);

const assets = [];
for (const [image, path] of [['arvio-portal','netlify-auth-site/assets'], ['arvio-web','web/public']]) {
  for (const file of split(text('ls-tree', '-rz', '--name-only', head, '--', path))) {
    const bytes = read(head, file);
    assets.push([image, file, String(bytes.length), sha(bytes)]);
  }
}
report('assets.tsv', ['image','path','bytes','sha256'], assets);
const files = ['netlify-auth-site/private-cloud/Dockerfile','netlify-auth-site/Dockerfile','web/private-cloud.Dockerfile'];
const inputs = [...files, ...paths.flatMap(d => [d + '/package.json', d + '/package-lock.json']), 'compose.yaml'];
report('inputs.tsv', ['path','sha256'], inputs.map(path => [path, sha(read(head, path))]));
for (const [name, contents] of rows) {
  if (mode === '--write') writeFileSync(dir + name, contents);
  else if (readFileSync(dir + name, 'utf8').replaceAll('\r\n', '\n') !== contents) {
    throw Error('Stale ' + name + '. Review the committed inputs, then run with --write.');
  }
  console.log(name, contents.split('\n').length - 2, 'records');
}
console.log('Missing license metadata:', packages.filter(p => p.at(-1) === 'NOASSERTION').length);
console.log('Compared committed inputs at', head, 'to', base);
