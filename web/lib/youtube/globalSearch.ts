/** Web has no age-filtered YouTube Kids provider. Keep global search adult-only;
 * a parent-approved kids profile can still use the dedicated YouTube section. */
export function canUseGlobalYoutubeSearch(profile: { isKidsProfile?: boolean } | null | undefined): boolean {
  return !!profile && profile.isKidsProfile !== true;
}

export function globalYoutubeQuery(query: string): string {
  return query.trim().slice(0, 200);
}

export function globalYoutubeDuration(seconds: number | null, live: boolean): string {
  if (live) return 'LIVE';
  if (seconds === null || !Number.isSafeInteger(seconds) || seconds < 0) return '';
  const h = Math.floor(seconds / 3600);
  const m = Math.floor(seconds / 60) % 60;
  const s = String(seconds % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${s}` : `${m}:${s}`;
}
