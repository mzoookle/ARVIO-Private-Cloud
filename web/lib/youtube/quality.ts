export type YoutubeQuality = { id: string; label: string; height: number; bitrate: number; index: number };
/** dash.js returns representations filtered for the active browser/track. Keep the original index. */
export function youtubeQualities(values: readonly unknown[]): YoutubeQuality[] {
  const seen = new Set<string>();
  return values.flatMap((value, index) => {
    if (!value || typeof value !== "object") return [];
    const item = value as Record<string, unknown>;
    const id = String(item.id ?? "");
    const height = Number(item.height), bitrate = Number(item.bandwidth ?? item.bitrateInKbit ?? 0);
    if (!id || seen.has(id) || !Number.isFinite(height) || height <= 0) return [];
    seen.add(id);
    const codec = String(item.codecs ?? item.codec ?? "").split(/[.,]/)[0].toLowerCase();
    const name = codec.startsWith("avc") ? "H.264" : codec.startsWith("av01") ? "AV1" : codec.startsWith("vp") ? "VP9" : codec || "";
    const rate = Number(item.frameRate ?? 0);
    const label = `${height}p${Number.isFinite(rate) && rate >= 50 ? Math.round(rate) : ""}${name ? ` · ${name}` : ""}`;
    return [{id, height, bitrate: Number.isFinite(bitrate) ? bitrate : 0, label, index}];
  }).sort((a,b) => b.height - a.height || b.bitrate - a.bitrate);
}
