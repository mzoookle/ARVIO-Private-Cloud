import type { YoutubeQuality } from "./quality";

export const youtubeDefaultHeights = [2160,1440,1080,720,480,360,240,144] as const;
export type YoutubePlaybackDefaults = { startFullscreen: boolean; quality: number | null; showComments: boolean };
const fullscreenKey = "arvio.web.youtube.start-fullscreen.v1";
const qualityKey = "arvio.web.youtube.default-quality.v1";
const commentsKey = "arvio.web.youtube.show-comments.v1";
export function parseDefaultQuality(raw: unknown): number | null {
  const height = typeof raw === "number" ? raw : typeof raw === "string" && /^\d+$/.test(raw) ? Number(raw) : NaN;
  return youtubeDefaultHeights.some(q => q === height) ? height : null;
}
export function readYoutubePlaybackDefaults(): YoutubePlaybackDefaults {
  const defaults: YoutubePlaybackDefaults = {startFullscreen:false,quality:null,showComments:true};
  if (typeof window === "undefined") return defaults;
  try {
    return {startFullscreen:localStorage.getItem(fullscreenKey)==="true",quality:parseDefaultQuality(localStorage.getItem(qualityKey)),showComments:localStorage.getItem(commentsKey)!=="false"};
  } catch { return defaults; }
}
export function saveYoutubePlaybackDefaults(value: YoutubePlaybackDefaults, allowComments = true) {
  localStorage.setItem(fullscreenKey,String(value.startFullscreen));
  localStorage.setItem(qualityKey,String(parseDefaultQuality(value.quality) ?? "auto"));
  if (allowComments) localStorage.setItem(commentsKey,String(value.showComments));
}
export type KidsPlaybackScope = {adult?:boolean;account?:string;profile:string};
function kidsDefaultsKey(scope:KidsPlaybackScope){return (scope.adult?'arvio.web.youtube.adult.defaults.v1:':'arvio.web.youtube.kids.defaults.v1:')+JSON.stringify([scope.account??null,scope.profile]);}
export function readScopedYoutubePlaybackDefaults(scope?:KidsPlaybackScope):YoutubePlaybackDefaults {
  const base=readYoutubePlaybackDefaults();if(!scope)return base;
  try{const raw=localStorage.getItem(kidsDefaultsKey(scope));if(raw){const v=JSON.parse(raw);return {startFullscreen:v.startFullscreen===true,quality:parseDefaultQuality(v.quality),showComments:!!scope.adult&&v.showComments!==false};}}catch{/* use inherited defaults */}
  return scope.adult?base:{...base,showComments:false};
}
export function saveScopedYoutubePlaybackDefaults(value:YoutubePlaybackDefaults,allowComments:boolean,scope?:KidsPlaybackScope){
  if(!scope){saveYoutubePlaybackDefaults(value,allowComments);return;}
  if(!scope.profile)throw Error('Child profile required');localStorage.setItem(kidsDefaultsKey(scope),JSON.stringify({showComments:!!scope.adult&&allowComments&&value.showComments,startFullscreen:value.startFullscreen,quality:parseDefaultQuality(value.quality)}));
}
/** Use the preferred height or the highest supported lower height. Otherwise leave ABR on. */
export function preferredYoutubeQuality(height: number | null, qualities: readonly YoutubeQuality[]): YoutubeQuality | undefined {
  if (height === null) return undefined;
  return [...qualities].filter(q => q.height > 0 && q.height <= height).sort((a,b)=>b.height-a.height || b.bitrate-a.bitrate)[0];
}
