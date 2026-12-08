import type { YoutubeHistoryVideo, YoutubeLibrary } from "./library";
import type { YoutubeVideo } from "./provider";

export type YoutubeCheckpoint = { positionMs: number; durationMs?: number };
const MAX_MS = 7 * 24 * 60 * 60 * 1000;
const valid = (n: unknown): n is number => typeof n === "number" && Number.isSafeInteger(n) && n >= 0 && n <= MAX_MS;

export function youtubeResumeStart(video: YoutubeHistoryVideo | undefined): number {
  if (!video || video.live || !valid(video.resumePositionMs) || video.resumePositionMs < 5000) return 0;
  const duration = video.resumeDurationMs ?? (video.durationSeconds == null ? undefined : video.durationSeconds * 1000);
  return valid(duration) && duration > 0 && video.resumePositionMs >= duration ? 0 : video.resumePositionMs;
}

export function youtubeCheckpoint(position: number, duration: number, ended = false): YoutubeCheckpoint | null {
  const ms = Math.round(position * 1000), total = Math.round(duration * 1000);
  if (!valid(ms)) return null;
  if (!valid(total) || total === 0) return {positionMs: ms};
  const bounded = Math.min(ms, total);
  return {positionMs: ended && bounded >= Math.max(0, total - 1000) ? 0 : bounded, durationMs: total};
}

/** Match Android: only the first checkpoint creates/moves history; later writes never resurrect a removed entry. */
export function applyYoutubeCheckpoint(lib: YoutubeLibrary, video: YoutubeVideo, checkpoint: YoutubeCheckpoint, first: boolean): YoutubeLibrary {
  if (video.live || !valid(checkpoint.positionMs)) return lib;
  const existing = lib.history.find(v => v.id === video.id);
  if (!first && !existing) return lib;
  const duration = valid(checkpoint.durationMs) && checkpoint.durationMs > 0 ? checkpoint.durationMs : undefined;
  const next: YoutubeHistoryVideo = {...(existing ?? video), resumePositionMs: duration ? Math.min(checkpoint.positionMs, duration) : checkpoint.positionMs, resumeDurationMs: duration};
  if (!first && existing?.resumePositionMs === next.resumePositionMs && existing?.resumeDurationMs === next.resumeDurationMs) return lib;
  const history = first ? [next, ...lib.history.filter(v => v.id !== video.id)].slice(0, 200)
    : lib.history.map(v => v.id === video.id ? next : v);
  return {...lib, history};
}

/** Cloud tombstones are authoritative even if an old player is still mounted. */
export function requireYoutubeProfileNotDeleted(root: Record<string, unknown>, profileId: string): void {
  const raw = root.deletedProfileIds;
  // A malformed tombstone list must not be treated as permission to write.
  let ids = raw;
  for (let depth = 0; typeof ids === "string" && depth < 3; depth++) ids = JSON.parse(ids);
  if (ids == null) return;
  if (!Array.isArray(ids)) throw new Error("Invalid deleted-profile list");
  if (ids.includes(profileId)) throw new Error("YouTube profile was deleted");
}

/** One in-flight write per playback session. Coalesce samples while Cloud is busy; retain failed samples for retry. */
export class YoutubeCheckpointQueue {
  private started = false;
  private saved: YoutubeCheckpoint | null = null;
  private pending: YoutubeCheckpoint | null = null;
  private running = false;
  constructor(private readonly write: (sample: YoutubeCheckpoint, first: boolean) => Promise<boolean>,
    private readonly enabled = true) {}
  submit(sample: YoutubeCheckpoint) {
    if (!this.enabled) return;
    this.pending = sample;
    if (!this.running) void this.drain();
  }
  private async drain() {
    this.running = true;
    try {
      while (this.pending) {
        const sample = this.pending;
        this.pending = null;
        if (this.saved?.positionMs === sample.positionMs && this.saved?.durationMs === sample.durationMs) continue;
        let ok = false;
        try { ok = await this.write(sample, !this.started); } catch { /* retry on next sample */ }
        if (ok) { this.started = true; this.saved = sample; }
        else if (!this.pending) { this.pending = sample; break; }
      }
    } finally { this.running = false; }
  }
}
