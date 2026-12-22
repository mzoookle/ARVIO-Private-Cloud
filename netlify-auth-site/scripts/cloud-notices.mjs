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
console.log(inventory.length, 'installed packages,', gaps.length, 'need additional notice review');
