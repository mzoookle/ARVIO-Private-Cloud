/** Read-only YouTube browsing via a configured Invidious instance. */
export interface YoutubeVideo {
  id: string;
  title: string;
  author: string;
  durationSeconds: number | null;
  live: boolean;
}
export interface YoutubeProvider {
  search(query: string, page?: number, signal?: AbortSignal): Promise<YoutubeVideo[]>;
  thumbnail(video: YoutubeVideo): string;
  watchUrl(video: YoutubeVideo): string;
}
const idPattern = /^[A-Za-z0-9_-]{11}$/;

export function normalizeYoutubeOrigin(input: unknown): string | null {
  if (typeof input !== "string") return null;
  const raw = input.trim();
  if (!/^https?:\/\//i.test(raw) || /[\\\s?#]/.test(raw)) return null;
  const authority = raw.slice(raw.indexOf("://") + 3).replace(/\/$/, "");
  if (!authority || authority.includes("/") || authority.includes("@")) return null;
  try {
    const url = new URL(raw);
    if (url.username || url.password || url.pathname !== "/") return null;
    return url.origin;
  } catch { return null; }
}

export function parseYoutubeSearch(value: unknown): YoutubeVideo[] {
  if (!Array.isArray(value)) throw new Error("Unexpected Invidious search response");
  const seen = new Set<string>();
  const videos: YoutubeVideo[] = [];
  for (const item of value) {
    if (!item || typeof item !== "object" || item.type !== "video" || typeof item.videoId !== "string" || !idPattern.test(item.videoId) || typeof item.title !== "string" || !item.title.trim() || seen.has(item.videoId)) continue;
    seen.add(item.videoId);
    videos.push({ id: item.videoId, title: item.title.trim(), author: typeof item.author === "string" ? item.author : "",
      durationSeconds: typeof item.lengthSeconds === "number" && Number.isSafeInteger(item.lengthSeconds) && item.lengthSeconds >= 0 ? item.lengthSeconds : null,
      live: item.liveNow === true });
    if (videos.length >= 100) break;
  }
  return videos;
}
function checkedId(id: string): string {
  if (!idPattern.test(id)) throw new Error("Invalid YouTube video ID");
  return id;
}
async function readJson(response: Response): Promise<unknown> {
  const limit = 2 * 1024 * 1024;
  if (Number(response.headers.get("Content-Length")) > limit) throw new Error("Invidious response too large");
  const reader = response.body?.getReader();
  if (!reader) throw new Error("Empty Invidious response");
  const decoder = new TextDecoder();
  let total = 0, text = "";
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > limit) { await reader.cancel(); throw new Error("Invidious response too large"); }
      text += decoder.decode(value, { stream: true });
    }
    return JSON.parse(text + decoder.decode());
  } finally { reader.releaseLock(); }
}

export class InvidiousYoutubeProvider implements YoutubeProvider {
  private readonly base: string;
  constructor(origin: string, private readonly request: typeof fetch = fetch) {
    const base = normalizeYoutubeOrigin(origin);
    if (!base) throw new Error("Invalid Invidious origin");
    this.base = base;
  }
  async search(query: string, page = 1, signal?: AbortSignal): Promise<YoutubeVideo[]> {
    const term = query.trim().slice(0, 200);
    if (!term) return [];
    const url = new URL(`${this.base}/api/v1/search`);
    url.searchParams.set("q", term);
    url.searchParams.set("type", "video");
    url.searchParams.set("page", String(Math.max(1, Math.min(100, Math.trunc(page) || 1))));
    const controller = new AbortController();
    const cancel = () => controller.abort();
    if (signal?.aborted) cancel();
    else signal?.addEventListener("abort", cancel, { once: true });
    const timer = setTimeout(cancel, 20_000);
    try {
      const response = await this.request(url, { signal: controller.signal, credentials: "omit", redirect: "error", cache: "no-store", referrerPolicy: "no-referrer", headers: { Accept: "application/json" } });
      if (!response.ok) throw new Error(`Invidious returned HTTP ${response.status}`);
      return parseYoutubeSearch(await readJson(response));
    } finally { clearTimeout(timer); signal?.removeEventListener("abort", cancel); }
  }
  thumbnail(video: YoutubeVideo) { return `${this.base}/vi/${checkedId(video.id)}/mqdefault.jpg`; }
  watchUrl(video: YoutubeVideo) { return `${this.base}/watch?v=${checkedId(video.id)}`; }
}
