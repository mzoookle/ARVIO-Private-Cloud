import { normalizeYoutubeOrigin } from './provider';

export const sponsorCategories = ['sponsor','selfpromo','interaction','intro','outro','preview','filler','music_offtopic'] as const;
export type SponsorCategory = typeof sponsorCategories[number];
export const sponsorLabels: Record<SponsorCategory,string> = {sponsor:'Sponsor',selfpromo:'Self-promotion',interaction:'Interaction reminders',intro:'Intro / intermission',outro:'Outro / end credits',preview:'Preview / recap',filler:'Filler / tangents',music_offtopic:'Non-music sections'};
export const sponsorColors: Record<SponsorCategory,string> = {sponsor:'#00d400',selfpromo:'#ffff00',interaction:'#cc00ff',intro:'#00ffff',outro:'#245bff',preview:'#ffb3d4',filler:'#ff9800',music_offtopic:'#ff1684'};
export type SponsorProfile = {id:string;isKidsProfile?:boolean;createdAt?:number};
export type SponsorPolicy = {origin:string;categories:SponsorCategory[]};
export const defaultSponsorPolicy = ():SponsorPolicy => ({origin:'',categories:['sponsor']});
export function sponsorOwner(profiles: SponsorProfile[]): string | undefined {
  return profiles.filter(p=>p.id && !p.isKidsProfile).sort((a,b)=>(a.createdAt??0)-(b.createdAt??0)||(a.id<b.id?-1:a.id>b.id?1:0))[0]?.id;
}
export function canonicalSponsorCategories(value:unknown):SponsorCategory[] {
  return Array.isArray(value) ? sponsorCategories.filter(c=>value.includes(c)) : ['sponsor'];
}
export function sponsorOrigin(value:unknown):string|null {
  if(value === '') return '';
  const normalized=normalizeYoutubeOrigin(value);
  return normalized?.startsWith('https://') ? normalized : null;
}
export function readSponsorCategories(raw:unknown):SponsorCategory[] {
  if(raw==null) return ['sponsor'];
  if(typeof raw!=='string') throw Error('Invalid SponsorBlock categories');
  const value=JSON.parse(raw);
  if(!Array.isArray(value?.sponsorCategories)) throw Error('Invalid SponsorBlock categories');
  return canonicalSponsorCategories(value.sponsorCategories);
}
export type SponsorSegment={startMs:number;endMs:number;category:SponsorCategory;durationMs?:number};
export type SponsorWindow={startMs:number;endMs:number};
const ms=(value:unknown):number|undefined=>typeof value==='number'&&Number.isFinite(value)&&value>=0&&value<=2147483647?Math.round(value*1000):undefined;
export function parseSponsorSegments(raw:unknown,id:string,selected:SponsorCategory[]):SponsorSegment[] {
  if(!Array.isArray(raw)) throw Error('Invalid SponsorBlock response');
  const matches=raw.filter(v=>v?.videoID===id);
  if(matches.length!==1||!Array.isArray(matches[0].segments)) return [];
  const result:SponsorSegment[]=[];
  for(const item of matches[0].segments) {
    if(!item||item.actionType!=='skip'||!selected.includes(item.category)||!sponsorCategories.includes(item.category)||!Array.isArray(item.segment)||item.segment.length!==2) continue;
    const startMs=ms(item.segment[0]),endMs=ms(item.segment[1]),durationMs=ms(item.videoDuration);
    if(startMs===undefined||endMs===undefined||endMs<=startMs||('videoDuration' in item&&durationMs===undefined)) continue;
    result.push({startMs,endMs,category:item.category,durationMs:durationMs||undefined});
    if(result.length>=200)break;
  }
  return result;
}
export function sponsorMarkers(segments:SponsorSegment[],durationMs:number):SponsorSegment[] {
  if(!Number.isFinite(durationMs)||durationMs<=0)return [];
  return segments.filter(s=>s.startMs<durationMs&&s.endMs-durationMs<=1000&&(s.durationMs===undefined||Math.abs(s.durationMs-durationMs)<=2000))
    .map(s=>({...s,endMs:Math.min(s.endMs,durationMs)})).sort((a,b)=>a.startMs-b.startMs);
}
export function sponsorWindows(markers:SponsorSegment[]):SponsorWindow[] {
  const result:SponsorWindow[]=[];
  for(const s of [...markers].sort((a,b)=>a.startMs-b.startMs)) {
    const last=result.at(-1);
    if(last&&s.startMs<=last.endMs)last.endMs=Math.max(last.endMs,s.endMs);
    else result.push({startMs:s.startMs,endMs:s.endMs});
  }
  return result;
}
export class SponsorTracker {
  private skipped=new Set<number>();
  last:number|null=null;
  active(position:number,windows:SponsorWindow[]){return windows.find(w=>position>=w.startMs&&position<w.endMs);}
  skip(position:number,windows:SponsorWindow[],automatic:boolean):number|undefined {
    const window=this.active(position,windows);
    if(!window||(automatic&&this.skipped.has(window.startMs)))return undefined;
    this.skipped.add(window.startMs);this.last=position;return window.endMs;
  }
  undo():number|null {const from=this.last;this.last=null;return from;}
}
export async function loadSponsorSegments(policy:SponsorPolicy,id:string,signal:AbortSignal,request:typeof fetch=fetch):Promise<SponsorSegment[]> {
  if(!policy.origin||!policy.categories.length)return [];
  if(!/^[A-Za-z0-9_-]{11}$/.test(id)||!sponsorOrigin(policy.origin))throw Error('Invalid SponsorBlock request');
  const digest=new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(id)));
  const prefix=Array.from(digest.slice(0,2),b=>b.toString(16).padStart(2,'0')).join('');
  const url=new URL(`/api/skipSegments/${prefix}`,policy.origin);
  url.searchParams.set('categories',JSON.stringify(policy.categories));url.searchParams.set('actionTypes','["skip"]');
  const controller=new AbortController(),cancel=()=>controller.abort();
  if(signal.aborted)cancel();else signal.addEventListener('abort',cancel,{once:true});
  const timer=setTimeout(cancel,8000);
  try {
    const response=await request(url,{signal:controller.signal,credentials:'omit',redirect:'error',referrerPolicy:'no-referrer',cache:'no-store',headers:{Accept:'application/json'}});
    if(response.status===404)return [];
    if(!response.ok||!response.body)throw Error('SponsorBlock unavailable');
    const reader=response.body.getReader();let size=0,body='';const decoder=new TextDecoder();
    try {while(true){const {done,value}=await reader.read();if(done)break;size+=value.byteLength;if(size>2097152){await reader.cancel();throw Error('SponsorBlock response too large');}body+=decoder.decode(value,{stream:true});}body+=decoder.decode();}finally{reader.releaseLock();}
    return parseSponsorSegments(JSON.parse(body),id,policy.categories);
  }finally{clearTimeout(timer);signal.removeEventListener('abort',cancel);}
}
