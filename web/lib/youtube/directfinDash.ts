import { directfinMediaGrant } from './directfinTransport';

/** Match the server's static SegmentBase contract. Never use advertised dashUrl. */
export function directfinDashAvailable(value: unknown, id: string, origin: string): boolean {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
  const root = value as Record<string, unknown>;
  if (root.videoId !== id || root.liveNow === true || root.isUpcoming === true || !Array.isArray(root.adaptiveFormats)) return false;
  const types = new Set<string>();
  for (const item of root.adaptiveFormats.slice(0, 200)) {
    if (!item || typeof item !== 'object') continue;
    const row = item as Record<string, unknown>;
    if (directfinMediaGrant(row.url, origin) && typeof row.type === 'string') {
      const kind = /^(audio|video)\/(mp4|webm)(?:\s*;|$)/i.exec(row.type);
      if (kind) types.add(kind[1].toLowerCase());
    }
  }
  return types.has('video') && types.has('audio');
}

/** Defense in depth: Directfin already rewrites MPDs; reject external URL features
 * and accept only its absolute, signed remote-media URLs. Do not log XML or grants. */
export function directfinDashGrants(xml: string, origin: string): ReadonlySet<string> {
  if (xml.length > 4 * 1024 * 1024 || /<!\s*(?:DOCTYPE|ENTITY)|<\?(?!xml\s)/i.test(xml)) throw new Error('Unsupported DASH manifest');
  const doc = new DOMParser().parseFromString(xml, 'application/xml');
  if (doc.documentElement.localName !== 'MPD' || doc.getElementsByTagName('parsererror').length || doc.doctype || doc.documentElement.getAttribute('type') === 'dynamic') throw new Error('Invalid static DASH manifest');
  const blocked = new Set(['SegmentTemplate','SegmentList','Location','PatchLocation','UTCTiming','ContentProtection','EventStream']);
  const urlAttrs = new Set(['href','sourceurl','media','initialization','index','url','base']);
  const grants = new Set<string>();
  for (const element of Array.from(doc.getElementsByTagName('*'))) {
    if (blocked.has(element.localName)) throw new Error('Unsupported DASH feature');
    for (const attr of Array.from(element.attributes)) if (urlAttrs.has(attr.localName.toLowerCase())) throw new Error('Unsupported DASH URL attribute');
    if (element.localName === 'BaseURL') {
      const grant = directfinMediaGrant(element.textContent?.trim(), origin);
      if (!grant || element.children.length) throw new Error('Unapproved DASH media URL');
      grants.add(grant);
    }
  }
  if (!grants.size || grants.size > 200) throw new Error('Invalid DASH media list');
  return grants;
}

export function directfinDashRequestAllowed(url: string, manifest: string, grants: ReadonlySet<string>): boolean {
  return url === manifest || grants.has(url);
}
