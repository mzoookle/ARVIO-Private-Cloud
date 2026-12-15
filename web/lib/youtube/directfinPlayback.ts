import { directfinMediaGrant } from './directfinTransport';

export interface DirectfinProgressiveFormat { url: string; type: string; label: string; height: number; }

/** Only multiplexed MP4 rows from fresh metadata are eligible. Adaptive rows
 * may contain video without audio; never treat them as progressive playback. */
export function directfinProgressiveFormats(value: unknown, id: string, origin: string): DirectfinProgressiveFormat[] {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return [];
  const root = value as Record<string, unknown>;
  if (root.videoId !== id || root.liveNow === true || root.isUpcoming === true || !Array.isArray(root.formatStreams)) return [];
  const rows: DirectfinProgressiveFormat[] = [], seen = new Set<string>();
  for (const item of root.formatStreams.slice(0, 100)) {
    if (!item || typeof item !== 'object' || Array.isArray(item)) continue;
    const row = item as Record<string, unknown>;
    const url = directfinMediaGrant(row.url, origin);
    const type = typeof row.type === 'string' ? row.type.trim() : '';
    if (!url || seen.has(url) || !/^video\/mp4(?:\s*;\s*codecs\s*=\s*"[A-Za-z0-9., _-]+")?$/i.test(type)) continue;
    const height = typeof row.height === 'number' && Number.isInteger(row.height) && row.height > 0 && row.height <= 4320 ? row.height : 0;
    const label = typeof row.qualityLabel === 'string' && /^\d{2,4}p(?:\d{2,3})?$/.test(row.qualityLabel) ? row.qualityLabel : height ? `${height}p` : 'MP4';
    seen.add(url); rows.push({url, type, label, height: height || Number.parseInt(label, 10) || 0});
  }
  return rows.sort((a,b) => b.height-a.height);
}
