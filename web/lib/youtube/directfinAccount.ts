import type {DirectfinSearchVideo,DirectfinProgressWrite} from './directfinTransport';
export const accountPageSize=25;
export function accountRecord(v:unknown):Record<string,unknown>{return v&&typeof v==='object'&&!Array.isArray(v)?v as Record<string,unknown>:{};}
export function remoteVideoId(v:unknown):v is string{return typeof v==='string'&&/^[A-Za-z0-9_-]{11}$/.test(v)&&!/^df[A-Za-z0-9_-]{8}B$/.test(v);}
export function remoteChannelId(v:unknown):v is string{return typeof v==='string'&&/^UC[A-Za-z0-9_-]{22}$/.test(v);}
export function privatePlaylistId(v:unknown):v is string{return typeof v==='string'&&/^IVPLdf[0-9a-f]{32}$/.test(v);}
export interface AccountVideo extends DirectfinSearchVideo{entryId?:string;authorId?:string}
export function accountVideo(raw:unknown):AccountVideo|null{const row=accountRecord(raw);if(!remoteVideoId(row.videoId))return null;return {id:row.videoId,title:typeof row.title==='string'&&row.title.trim()?row.title.trim().slice(0,500):row.videoId,author:typeof row.author==='string'?row.author.slice(0,500):'',entryId:typeof row.indexId==='string'&&/^[0-9a-f]{32}$/.test(row.indexId)?row.indexId:undefined,authorId:remoteChannelId(row.authorId)?row.authorId:undefined};}
export function accountVideos(raw:unknown):AccountVideo[]{const rows=accountRecord(raw).videos;if(!Array.isArray(rows))throw Error('Invalid account videos');return rows.slice(0,5000).map(accountVideo).filter((v):v is AccountVideo=>v!==null);}
export function accountHistoryIds(raw:unknown):string[]{if(!Array.isArray(raw))throw Error('Invalid history');return raw.slice(0,accountPageSize).filter(remoteVideoId);}
export interface AccountPlaylist {id:string;title:string;count:number}
export function accountPlaylists(raw:unknown):AccountPlaylist[]{if(!Array.isArray(raw))throw Error('Invalid playlists');return raw.slice(0,1000).flatMap(v=>{const r=accountRecord(v);return privatePlaylistId(r.playlistId)&&typeof r.title==='string'?[{id:r.playlistId,title:r.title.slice(0,500),count:typeof r.videoCount==='number'?r.videoCount:0}]:[];});}
export interface AccountSubscription {id:string;title:string}
export function accountSubscriptions(raw:unknown):AccountSubscription[]{if(!Array.isArray(raw))throw Error('Invalid subscriptions');return raw.slice(0,5000).flatMap(v=>{const r=accountRecord(v);return remoteChannelId(r.authorId)&&typeof r.author==='string'?[{id:r.authorId,title:r.author.slice(0,500)}]:[];});}
export function accountPosition(raw:unknown):number{const r=accountRecord(raw);return typeof r.positionMs==='number'&&Number.isSafeInteger(r.positionMs)&&r.positionMs>=0&&r.positionMs<=604800000?r.positionMs/1000:0;}
export function accountLease(raw:unknown):string|null{const r=accountRecord(raw);return typeof r.lease==='string'&&/^[0-9a-f]{32}$/.test(r.lease)?r.lease:null;}
export function progressSample(time:number,duration:number,lease:string,sequence:number):DirectfinProgressWrite|null{if(!Number.isFinite(time)||!Number.isFinite(duration)||time<0||duration<=0||duration>604800||!/^[0-9a-f]{32}$/.test(lease)||!Number.isSafeInteger(sequence)||sequence<1)return null;return {positionMs:Math.round(Math.min(time,duration)*1000),durationMs:Math.round(duration*1000),lease,sequence};}
