/** YouTube browsing and stream resolution via a configured Invidious instance. */
export interface YoutubeVideo {
  id: string;
  title: string;
  author: string;
  durationSeconds: number | null;
  live: boolean;
  authorId?: string;
  published?: number;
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

export function parseYoutubeVideo(value: unknown): YoutubeVideo | null {
  if (!value || typeof value !== "object") return null;
  const item = value as Record<string, unknown>;
  if (typeof item.videoId !== "string" || !idPattern.test(item.videoId) || typeof item.title !== "string" || !item.title.trim()) return null;
  return {id:item.videoId, title:item.title.trim().slice(0,500), author:typeof item.author === "string" ? item.author.slice(0,200) : "",
    durationSeconds:typeof item.lengthSeconds === "number" && Number.isSafeInteger(item.lengthSeconds) && item.lengthSeconds >= 0 && item.lengthSeconds <= 2147483647 ? item.lengthSeconds : null,
    live:item.liveNow === true,
    ...(typeof item.authorId === "string" && /^UC[A-Za-z0-9_-]{22}$/.test(item.authorId) ? {authorId:item.authorId} : {}),
    ...(typeof item.published === "number" && Number.isSafeInteger(item.published) && item.published > 0 ? {published:item.published} : {})};
}
export function parseYoutubeSearch(value: unknown): YoutubeVideo[] {
  if (!Array.isArray(value)) throw new Error("Unexpected Invidious search response");
  return parseVideos(value.filter(item=>item?.type === "video"));
}
function parseVideos(items: unknown[]): YoutubeVideo[] {
  const seen = new Set<string>();
  const out: YoutubeVideo[] = [];
  for (const item of items) {
    const video = parseYoutubeVideo(item);
    if (!video || seen.has(video.id)) continue;
    seen.add(video.id); out.push(video);
    if (out.length >= 100) break;
  }
  return out;
}
/** Only initial HTTPS CDN URLs are accepted. The browser controls media redirects. */
export function directMediaUrl(value: unknown): string | null {
  if (typeof value !== "string" || /[\s\\]/.test(value)) return null;
  try {
    const url = new URL(value);
    return url.protocol === "https:" && !url.username && !url.password && !url.port && !url.hash && (url.hostname === "googlevideo.com" || url.hostname.endsWith(".googlevideo.com")) ? value : null;
  } catch { return null; }
}
export function combinedStreams(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap(item=>{
    if (!item || typeof item.type !== "string" || !/^video\/mp4(?:;|$)/i.test(item.type) || !/avc[13]/i.test(item.type) || !/mp4a/i.test(item.type)) return [];
    const url = directMediaUrl(item.url);
    const height = Number(String(item.qualityLabel ?? item.resolution ?? "0").match(/^\d+/)?.[0] ?? 0);
    return url && height <= 1080 ? [{url,height}] : [];
  }).sort((a,b)=>b.height-a.height).map(item=>item.url);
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
  constructor(
    origin: string,
    private readonly request: typeof fetch = fetch.bind(globalThis)
  ) {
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
    return parseYoutubeSearch(await this.json(url, signal));
  }
  async details(video: YoutubeVideo, signal?: AbortSignal) {
    const url = new URL(`${this.base}/api/v1/videos/${checkedId(video.id)}?local=false`);
    const root = await this.json(url,signal) as Record<string,unknown>;
    if (!root || root.videoId !== video.id || root.error) throw new Error("Video unavailable from Invidious");
    return { video:{...video,...(parseYoutubeVideo(root) ?? {})}, description:typeof root.description === "string" ? root.description.slice(0,12000) : "",
      streams:root.liveNow === true || root.isUpcoming === true ? [] : combinedStreams(root.formatStreams) };
  }
  async channelVideos(id: string, continuation?: string, signal?: AbortSignal) {
    if (!/^UC[A-Za-z0-9_-]{22}$/.test(id)) throw new Error("Invalid channel ID");
    const url = new URL(`${this.base}/api/v1/channels/${id}/videos`);
    if (continuation) url.searchParams.set("continuation",continuation.slice(0,8192));
    const root = await this.json(url,signal) as Record<string,unknown>;
    if (!root || root.error || !Array.isArray(root.videos)) throw new Error("Channel unavailable from Invidious");
    return {videos:parseVideos(root.videos),continuation:typeof root.continuation === "string" && root.continuation.length <= 8192 ? root.continuation : undefined};
  }
  private async json(url: URL, signal?: AbortSignal): Promise<unknown> {
    const controller = new AbortController();
    const cancel = () => controller.abort();
    if (signal?.aborted) cancel();
    else signal?.addEventListener("abort", cancel, { once: true });
    const timer = setTimeout(cancel, 20_000);
    try {
      const response = await this.request(url, { signal: controller.signal, credentials: "omit", redirect: "error", cache: "no-store", referrerPolicy: "no-referrer", headers: { Accept: "application/json" } });
      if (!response.ok) throw new Error(`Invidious returned HTTP ${response.status}`);
      return await readJson(response);
    } finally { clearTimeout(timer); signal?.removeEventListener("abort", cancel); }
  }
  thumbnail(video: YoutubeVideo) { return `${this.base}/vi/${checkedId(video.id)}/mqdefault.jpg`; }
  watchUrl(video: YoutubeVideo) { return `${this.base}/watch?v=${checkedId(video.id)}`; }
}
