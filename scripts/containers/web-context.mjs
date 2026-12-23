// Export only tracked web inputs to a fresh directory. Build from the same
// archive that recipients get, including for a pre-commit staging rehearsal.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gzipSync } from 'node:zlib';

const root = fileURLToPath(new URL('../../', import.meta.url));
const [destination, mode, ...extra] = process.argv.slice(2);
if (!destination || destination.startsWith('-') || extra.length || (mode && mode !== '--staged')) {
  throw Error('Usage: node scripts/containers/web-context.mjs NEW_DIRECTORY [--staged]');
}
const git = (...args) => execFileSync('git', args, { cwd: root, maxBuffer: 256 * 1024 * 1024 });
const commit = mode ? null : git('rev-parse', 'HEAD').toString().trim();
const tree = mode ? git('write-tree') : git('rev-parse', commit + '^{tree}');
const sourceTree = tree.toString().trim();
const paths = [
  'web/app', 'web/components', 'web/lib', 'web/public', 'web/partner-pilot', ...[
    'build.mjs', 'validate-prebuilt-translations.mjs', 'translation-sources.mjs',
    'codecs-build.sh', 'codecs-bundle.mjs', 'codecs-finalize.mjs', 'codecs-check.mjs',
    'codecs-runtime-test.mjs', 'runtime-collect.mjs', 'runtime-fetch-sources.mjs',
    'runtime-asset-inventory.mjs', 'collect-licenses.mjs', 'unraid-dependency-audit.mjs',
    'distribution-index.mjs'
  ].map(name => 'web/scripts/' + name),
  'web/distribution-sources/notices', 'web/distribution-sources/runtime', 'web/distribution-sources/codecs',
  'web/distribution-sources/DISTRIBUTION-LICENSE.txt', 'web/Dockerfile', 'web/.dockerignore',
  'web/LICENSE', 'web/NOTICE', 'web/next-env.d.ts', 'web/next.config.mjs', 'web/tsconfig.json',
  'web/package.json', 'web/package-lock.json', 'web/package-lock.json.license',
  'scripts/containers/web-context.mjs'
];
const records = git('ls-tree', '-rz', sourceTree, '--', ...paths).toString().split('\0').filter(Boolean);
const names = records.map(record => {
  const match = /^100(?:644|755) blob [0-9a-f]{40}\t([\w./@+()\[\] -]+)$/.exec(record);
  if (!match || /(^|\/)(?:\.\.|\.env[^/]*|node_modules|\.next|\.data|\.npmrc)(?:\/|$)|\.(?:apk|pem|key|jks|keystore|log|p12)$/i.test(match[1])) {
    throw Error('Unexpected distribution input ' + record);
  }
  return match[1];
});
const tar = git('archive', '--format=tar', '--mtime=2000-01-01T00:00:00Z', '--prefix=arvio-source/', sourceTree, '--', ...paths);
const output = resolve(destination);
mkdirSync(output);
execFileSync('tar', ['-xf', '-', '--strip-components=1', '-C', output], { input: tar });
for (const file of names) readFileSync(join(output, file));
const web = join(output, 'web');
const packages = JSON.parse(readFileSync(join(web, 'package-lock.json'))).packages;
if (Object.keys(packages).some(p => /node_modules\/(telegram|@cryptography\/aes)$/.test(p))) {
  throw Error('Unexpected Telegram dependency in web lock');
}
const archive = gzipSync(tar, { level: 9 });
const manifest = {
  schemaVersion: 1, repository: 'https://github.com/mzoookle/ARVIO-Private-Cloud',
  sourceCommit: commit, sourceTree, files: names, archive: 'arvio-source.tar.gz',
  archiveSha256: createHash('sha256').update(archive).digest('hex')
};
const artifacts = join(web, 'distribution-artifacts');
mkdirSync(artifacts);
writeFileSync(join(artifacts, manifest.archive), archive);
writeFileSync(join(artifacts, 'arvio-source.json'), JSON.stringify(manifest, null, 2) + '\n');
console.log('Prepared', names.length, 'files from', commit ?? 'staged tree ' + sourceTree, 'in', web);
