/** YouTube metadata browsing and proxied DASH via a configured Invidious instance. */

/** Use only the configured instance and the expected video manifest route. */
export function proxiedDashUrl(origin: string, id: string, advertised?: unknown): string {
  const base = normalizeYoutubeOrigin(origin);
  if (!base) throw new Error("Invalid Invidious origin");
  const path = `/api/manifest/dash/id/${checkedId(id)}`;
  const fallback = new URL(path, base);
  let url = fallback;
  if (typeof advertised === "string" && advertised) {
    try {
      const candidate = new URL(advertised, base);
      if (candidate.origin === base && !candidate.username && !candidate.password && !candidate.hash &&
          (candidate.pathname === path || candidate.pathname === `/companion${path}`)) url = candidate;
    } catch { /* Ignore malformed/untrusted advertised URLs; use the instance route. */ }
  }
  // Preserve signed query values returned by the instance; request proxying explicitly.
  url.searchParams.set("local", "true");
  return url.toString();
}

/** Check each URL requested by dash.js before dispatch, not just the initial MPD. */
export function isProxiedDashRequest(origin: string, raw: string): boolean {
  try {
    const base = normalizeYoutubeOrigin(origin);
    const url = new URL(raw);
    return !!base && url.origin === base && !url.username && !url.password && !url.hash;
  } catch { return false; }
}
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

/** In-memory metadata only. TTL starts after a successful response. */
export class YoutubeMetadataCache<T> {
  private entries = new Map<string,{value:T;expires:number}>();
  private generation = 0;
  constructor(private readonly limit=64, private readonly clock=()=>Date.now()) {}
  clear() { this.entries.clear(); this.generation++; }
  async read(key:string, ttl:number, signal:AbortSignal|undefined, load:()=>Promise<T>):Promise<T> {
    if(signal?.aborted) throw new Error("Request aborted");
    const hit=this.entries.get(key);
    if(hit && hit.expires>this.clock()) {
      this.entries.delete(key);this.entries.set(key,hit);return hit.value;
    }
    this.entries.delete(key);
    const generation=this.generation;
    const value=await load();
    if(signal?.aborted) throw new Error("Request aborted");
    if(generation===this.generation) {
      this.entries.delete(key);this.entries.set(key,{value,expires:this.clock()+ttl});
      while(this.entries.size>this.limit) { const oldest=this.entries.keys().next();if(oldest.done)break;this.entries.delete(oldest.value); }
    }
    return value;
  }
}
type YoutubeDetailsMetadata = {video:YoutubeVideo;description:string};
type YoutubeChannelMetadata = {videos:YoutubeVideo[];continuation?:string};

export class InvidiousYoutubeProvider implements YoutubeProvider {
  private readonly base: string;
  private readonly searches=new YoutubeMetadataCache<YoutubeVideo[]>();
  private readonly detailCache=new YoutubeMetadataCache<YoutubeDetailsMetadata>();
  private readonly channels=new YoutubeMetadataCache<YoutubeChannelMetadata>(200);
  clearMetadataCache() { this.searches.clear();this.detailCache.clear();this.channels.clear(); }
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
    return this.searches.read(url.toString(),60_000,signal,async()=>parseYoutubeSearch(await this.json(url,signal)));
  }
  async details(video: YoutubeVideo, signal?: AbortSignal) {
    const url = new URL(`${this.base}/api/v1/videos/${checkedId(video.id)}?local=false`);
    return this.detailCache.read(url.toString(),120_000,signal,async()=>{
      const root = await this.json(url,signal) as Record<string,unknown>;
      if (!root || root.videoId !== video.id || root.error) throw new Error("Video unavailable from Invidious");
      const parsed=parseYoutubeVideo(root);
      return {video:parsed?{...video,...parsed}:video,description:typeof root.description === "string" ? root.description.slice(0,12000) : ""};
    });
  }
  /** Resolve fresh metadata: never put a signed manifest URL in the metadata cache. */
  async dashManifest(video: YoutubeVideo, signal?: AbortSignal): Promise<string> {
    if (video.live) throw new Error("Live DASH playback is not supported");
    const id = checkedId(video.id);
    const url = new URL(`${this.base}/api/v1/videos/${id}?local=true`);
    const root = await this.json(url, signal) as Record<string,unknown>;
    if (!root || root.videoId !== id || root.error || root.liveNow === true || root.isUpcoming === true) {
      throw new Error("Video unavailable for DASH playback");
    }
    return proxiedDashUrl(this.base, id, root.dashUrl);
  }
  /** Fresh live metadata; only an explicitly proxied, same-origin HLS manifest is accepted. */
  async liveManifest(video: YoutubeVideo, signal?: AbortSignal): Promise<string> {
    const id = checkedId(video.id);
    const root = await this.json(new URL(`${this.base}/api/v1/videos/${id}?local=true`), signal) as Record<string,unknown>;
    if (!root || root.videoId !== id || root.error || root.liveNow !== true || typeof root.hlsUrl !== "string") {
      throw new Error("No live HLS manifest available");
    }
    const url = new URL(root.hlsUrl, this.base);
    if (!isProxiedDashRequest(this.base, url.toString())) throw new Error("Unapproved HLS origin");
    return url.toString();
  }
  /** Read-only comments; uses the same bounded, cancellable JSON transport as metadata. */
  async comments(video: YoutubeVideo, newest = false, continuation?: string, signal?: AbortSignal): Promise<unknown> {
    const url = new URL(`${this.base}/api/v1/comments/${checkedId(video.id)}`);
    url.searchParams.set("source", "youtube");
    url.searchParams.set("format", "json");
    url.searchParams.set("sort_by", newest ? "new" : "top");
    if (continuation) {
      if (continuation.length > 8192) throw new Error("Invalid comments continuation");
      url.searchParams.set("continuation", continuation);
    }
    return this.json(url, signal);
  }
  async channelVideos(id: string, continuation?: string, signal?: AbortSignal) {
    if (!/^UC[A-Za-z0-9_-]{22}$/.test(id)) throw new Error("Invalid channel ID");
    const url = new URL(`${this.base}/api/v1/channels/${id}/videos`);
    if (continuation) url.searchParams.set("continuation",continuation.slice(0,8192));
    const load=async()=>{
      const root = await this.json(url,signal) as Record<string,unknown>;
      if (!root || root.error || !Array.isArray(root.videos)) throw new Error("Channel unavailable from Invidious");
      return {videos:parseVideos(root.videos),continuation:typeof root.continuation === "string" && root.continuation.length <= 8192 ? root.continuation : undefined};
    };
    return continuation?load():this.channels.read(url.toString(),90_000,signal,load);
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
