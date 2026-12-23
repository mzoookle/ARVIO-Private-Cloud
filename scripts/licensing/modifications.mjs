// SPDX-License-Identifier: Apache-2.0
import { extname } from 'node:path';

export const notice = 'Modified by the ARVIO Private Cloud contributors from upstream ARVIO.';
export const packageField = 'arvioModificationNotice';

// Only these fixed-schema dictionaries, phrase lists and manifests use adjacent notices.
// Unknown formats require a human decision. Do not silently exempt binary or generated files.
export function policy(path) {
  if (path === 'web/package-lock.json' || /^web\/(lib|public)\/i18n\/[\w-]+\.json$/.test(path)) {
    return { type: 'companion', path: path + '.license', text: [
      notice,
      'File: ' + path,
      'Upstream: https://github.com/ProdigyV21/ARVIO',
      'Fork: https://github.com/mzoookle/ARVIO-Private-Cloud',
      ''
    ].join('\n') };
  }
  if (['netlify-auth-site/package.json', 'web/package.json'].includes(path)) return { type: 'package', path };
  const ext = extname(path);
  let header;
  if (['.js', '.cjs', '.mjs', '.ts', '.tsx', '.css'].includes(ext)) header = '/*! ' + notice + ' */';
  else if (ext === '.html') header = '<!-- ' + notice + ' -->';
  else if (ext === '.md') header = '> ' + notice;
  else if (path === 'web/distribution-sources/DISTRIBUTION-LICENSE.txt') header = notice;
  else if (['web/.dockerignore', 'web/.env.example', 'web/.env.selfhost.example', 'web/Dockerfile'].includes(path)) header = '# ' + notice;
  else throw Error('Review modification notice format for ' + path);
  return { type: 'header', path, header };
}

export function checkNotice(rule, raw) {
  const source = raw.replace(/^\uFEFF/, '').replaceAll('\r\n', '\n');
  if (rule.type === 'companion') return source === rule.text;
  if (rule.type === 'package') return JSON.parse(source)[packageField] === notice;
  const lines = source.split('\n', 3);
  const prologue = lines[0].startsWith('#!') || (rule.path === 'web/Dockerfile' && lines[0].startsWith('# syntax=')) ||
    (rule.path.endsWith('.html') && /^<!doctype html>$/i.test(lines[0])) ||
    (rule.path.endsWith('.css') && /^@charset /.test(lines[0]));
  return lines[prologue ? 1 : 0] === rule.header;
}

export function verifyChanges(changes, read) {
  const counts = { header: 0, package: 0, companion: 0 };
  const issues = [];
  for (const [status, path] of changes) {
    if (status === 'A' || status === 'D') continue;
    try {
      if (status !== 'M') throw Error('Review change type ' + status);
      const rule = policy(path);
      if (!checkNotice(rule, read(rule.path))) throw Error('Expected modification notice in ' + rule.path);
      counts[rule.type]++;
    } catch (error) {
      issues.push(path + ' — ' + error.message);
    }
  }
  if (issues.length) throw Error('Modification notice review required\n' + issues.join('\n'));
  return counts;
}
