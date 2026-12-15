/** Local browser preference only. Never include this record in Cloud payloads. */
import { normalizeDirectfinOrigin, validDirectfinKey } from './directfinTransport';

export type YoutubeBackend = 'invidious' | 'directfin';
export type DirectfinPreference = { backend: 'invidious' } | { backend: 'directfin'; connection: {origin:string; key:string; revision:string} | null };
export interface YoutubeProfileScope { id:string; isKidsProfile?:boolean; allowKidsYoutube?:boolean|null; createdAt?:number }
export function directfinOwner(profile:YoutubeProfileScope|null|undefined, profiles:readonly YoutubeProfileScope[]):string|undefined {
  if (!profile?.id) return undefined;
  if (!profile.isKidsProfile) return profile.id;
  if (profile.allowKidsYoutube !== true) return undefined;
  // Same deterministic oldest-adult policy as sponsorOwner; never choose another configured account opportunistically.
  return profiles.filter(p=>p.id && !p.isKidsProfile).sort((a,b)=>(a.createdAt??0)-(b.createdAt??0)||(a.id<b.id?-1:a.id>b.id?1:0))[0]?.id;
}
export function directfinStorageKey(accountId:string|undefined, ownerId:string):string {
  return 'arvio.web.youtube.backend.v1:'+JSON.stringify([accountId??null,ownerId]);
}
export function decodeDirectfinPreference(raw:string|null):DirectfinPreference {
  if (raw === null) return {backend:'invidious'};
  try {
    const value=JSON.parse(raw);
    if (value?.backend==='invidious') return {backend:'invidious'};
    const origin=typeof value?.connection?.origin==='string'?normalizeDirectfinOrigin(value.connection.origin):null;
    const key=value?.connection?.key, revision=value?.connection?.revision;
    if(value?.backend==='directfin'&&origin&&typeof key==='string'&&validDirectfinKey(key)&&typeof revision==='string'&&/^[a-f0-9-]{36}$/.test(revision)) return {backend:'directfin',connection:{origin,key,revision}};
  } catch { /* Corrupted storage must not cause standalone fallback. */ }
  return {backend:'directfin',connection:null};
}
export function saveDirectfinPreference(storage:Pick<Storage,'setItem'>, accountId:string|undefined, profile:YoutubeProfileScope, value:DirectfinPreference):void {
  if (!profile.id || profile.isKidsProfile) throw Error('Adult profile required');
  const normalized=decodeDirectfinPreference(JSON.stringify(value));
  if(value.backend==='directfin'&&value.connection&&!('connection' in normalized && normalized.connection)) throw Error('Invalid Directfin connection');
  storage.setItem(directfinStorageKey(accountId,profile.id),JSON.stringify(normalized));
}
