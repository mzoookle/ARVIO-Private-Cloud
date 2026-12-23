// Run after npm ci in the dependency stage. Preserve the installed tree as well.
import { mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const output = process.argv[2];
const json = file => JSON.parse(readFileSync(file, 'utf8'));
const installed = json('node_modules/.package-lock.json').packages;
const lock = json('package-lock.json').packages;
const inventory = [];
const notices = [];
for (const path of Object.keys(installed).sort()) {
  const { name, version, license } = json(join(path, 'package.json'));
  if (!lock[path] || lock[path].dev || lock[path].version !== version) {
    throw Error('Unexpected production dependency ' + path);
  }
  const files = readdirSync(path, { withFileTypes: true })
    .filter(file => file.isFile() && /^(licen[cs]e|notice|copying|copyright)/i.test(file.name))
    .map(file => file.name).sort();
  // These releases carry the full MIT grant at the end of their README.
  if (!files.length && ['pg-types@2.2.0', 'pgpass@1.0.5'].includes(name + '@' + version)) {
    const readme = readFileSync(join(path, 'README.md'), 'utf8');
    if (!/Copyright \(c\)[\s\S]+Permission is hereby granted[\s\S]+THE SOFTWARE IS PROVIDED[\s\S]+DEALINGS IN THE SOFTWARE/i.test(readme.replace(/\s+/g, " "))) {
      throw Error('Incomplete README notice for ' + path);
    }
    files.push('README.md');
  }
  inventory.push({ path, name, version, license: license || 'NOASSERTION', files });
  for (const file of files) {
    notices.push('=== ' + name + '@' + version + ' / ' + file + ' ===\n' +
      readFileSync(join(path, file), 'utf8'));
  }
}
if (!inventory.length) throw Error('No installed dependencies');
mkdirSync(output, { recursive: true });
writeFileSync(join(output, 'npm.json'), JSON.stringify(inventory, null, 2) + '\n');
writeFileSync(join(output, 'npm-notices.txt'), notices.join('\n\n'));
const gaps = inventory.filter(pkg => !pkg.files.length || pkg.license === 'NOASSERTION');
writeFileSync(join(output, 'npm-review.json'), JSON.stringify(gaps, null, 2) + '\n');
if (gaps.length) throw Error('Review missing cloud notices: ' + gaps.map(pkg => pkg.name).join(', '));
console.log(inventory.length, 'installed packages,', gaps.length, 'need additional notice review');
