import { parseYoutubeVideo, type YoutubeVideo } from "./provider";

export interface YoutubeChannel { id: string; name: string }
export interface YoutubePlaylist { id: string; name: string; videos: YoutubeVideo[] }
export interface YoutubeHistoryVideo extends YoutubeVideo { resumePositionMs?: number; resumeDurationMs?: number }
export interface YoutubeLibrary { subscriptions: YoutubeChannel[]; history: YoutubeHistoryVideo[]; watchLater: YoutubeVideo[]; playlists: YoutubePlaylist[] }
export const fields = { subscriptions: "youtubeSubscriptionsJson", history: "youtubeHistoryJson", watchLater: "youtubeWatchLaterJson", playlists: "youtubePlaylistsJson" } as const;
export type LibraryField = keyof typeof fields;
export const emptyLibrary = (): YoutubeLibrary => ({ subscriptions: [], history: [], watchLater: [], playlists: [] });
export const channelIdPattern = /^UC[A-Za-z0-9_-]{22}$/;
export const record = (v: unknown): Record<string, unknown> => v && typeof v === "object" && !Array.isArray(v) ? v as Record<string, unknown> : {};
const array = (v: unknown): unknown[] => Array.isArray(v) ? v : [];
function unique<T extends {id:string}>(values:T[], max:number):T[] {
  const seen=new Set<string>(), out:T[]=[];
  for(const value of values) { if(seen.has(value.id))continue;seen.add(value.id);out.push(value);if(out.length>=max)break; }
  return out;
}
function videos(v: unknown, max: number): YoutubeVideo[] { return unique(array(v).map(parseYoutubeVideo).filter((v): v is YoutubeVideo => v !== null), max); }
const maxResumeMs = 7 * 24 * 60 * 60 * 1000;
function resumeFields(value: unknown): Pick<YoutubeHistoryVideo, "resumePositionMs" | "resumeDurationMs"> {
  const item = record(value), position = item.resumePositionMs, duration = item.resumeDurationMs;
  if (typeof position !== "number" || !Number.isSafeInteger(position) || position < 0 || position > maxResumeMs) return {};
  if (typeof duration === "number" && Number.isSafeInteger(duration) && duration > 0 && duration <= maxResumeMs)
    return {resumePositionMs:Math.min(position,duration),resumeDurationMs:duration};
  return {resumePositionMs:position};
}
function historyVideos(value:unknown):YoutubeHistoryVideo[] {
  return unique(array(value).flatMap(raw=>{ const video=parseYoutubeVideo(raw); return video ? [{...video,...(video.live?{}:resumeFields(raw))}] : []; }),200);
}
export function decodeLibrary(raw: unknown): YoutubeLibrary {
  const obj = record(typeof raw === "string" ? JSON.parse(raw) : raw);
  return {
    subscriptions: unique(array(obj.subscriptions).flatMap(value => {
      const c = record(value); return typeof c.id === "string" && channelIdPattern.test(c.id) ? [{id:c.id, name:typeof c.name === "string" ? c.name.slice(0,200) : ""}] : [];
    }),200),
    history: historyVideos(obj.history), watchLater: videos(obj.watchLater,100),
    playlists: unique(array(obj.playlists).flatMap(value => {
      const p = record(value); return typeof p.id === "string" && p.id.length > 0 && p.id.length <= 80 && typeof p.name === "string" && p.name.trim() ? [{id:p.id,name:p.name.slice(0,80),videos:videos(p.videos,100)}] : [];
    }),20)
  };
}
const wireVideo = (v: YoutubeVideo) => ({videoId:v.id,title:v.title,author:v.author,lengthSeconds:v.durationSeconds,liveNow:v.live,authorId:v.authorId,published:v.published});
/** Android stores each collection as a JSON string containing a whole library-shaped object. */
export function encodeField(field: LibraryField, lib: YoutubeLibrary): string {
  const part = emptyLibrary();
  Object.assign(part, { [field]: lib[field] });
  return JSON.stringify({ subscriptions:part.subscriptions, history:part.history.map(v=>({...wireVideo(v),...(v.live?{}:resumeFields(v))})), watchLater:part.watchLater.map(wireVideo), playlists:part.playlists.map(p=>({...p,videos:p.videos.map(wireVideo)})) });
}
export function readLibrary(root: Record<string, unknown>, profileId: string): YoutubeLibrary {
  const profile = record(record(root.profileSettingsById)[profileId]);
  const lib = emptyLibrary();
  for (const field of Object.keys(fields) as LibraryField[]) {
    const raw = profile[fields[field]];
    if (typeof raw !== "string") continue;
    const obj = record(JSON.parse(raw));
    if (!Array.isArray(obj[field])) throw new Error("Invalid cloud YouTube library");
    Object.assign(lib, { [field]:decodeLibrary(obj)[field] });
  }
  return lib;
}
export function stamp(root: Record<string, unknown>, key: string, now = Date.now()) {
  const timestamps = record(root.fieldUpdatedAt);
  const previous = Number(timestamps[key]);
  root.fieldUpdatedAt = {...timestamps,[key]:Math.max(2,now,Number.isSafeInteger(previous) ? previous+1 : 0)};
}
export function writeField(root: Record<string, unknown>, profileId: string, field: LibraryField, lib: YoutubeLibrary, now = Date.now()) {
  const byProfile = record(root.profileSettingsById);
  root.profileSettingsById = {...byProfile,[profileId]:{...record(byProfile[profileId]),[fields[field]]:encodeField(field,lib)}};
  stamp(root,`p:${profileId}:${fields[field]}`,now);
}
export const toggleVideo = (list: YoutubeVideo[], video: YoutubeVideo) => list.some(v=>v.id===video.id) ? list.filter(v=>v.id!==video.id) : list.length<100 ? [...list,video] : list;
// Web cannot measure playback on the external Invidious page. Keep Android checkpoints intact.
export const watched = (list: YoutubeHistoryVideo[], video: YoutubeVideo):YoutubeHistoryVideo[] =>
  [{...video,...resumeFields(list.find(v=>v.id===video.id))},...list.filter(v=>v.id!==video.id)].slice(0,200);
export const feedVideos = (list: YoutubeVideo[]) => unique([...list].sort((a,b)=>(b.published??0)-(a.published??0)||a.id.localeCompare(b.id)),200);
