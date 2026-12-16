/** Browser-side Directfin transport. The reusable credential never enters a URL; persistence is handled by the local preference layer. */
const keyPattern = /^dfiv\.[a-f0-9]{32}\.[a-f0-9]{64}$/;
const videoPattern = /^[A-Za-z0-9_-]{11}$/;
const localPattern = /^df[A-Za-z0-9_-]{8}B$/;
const grantPattern = /^\?df=[A-Za-z0-9_-]{1,16000}$/;
const jsonLimit = 2 * 1024 * 1024;

export function normalizeDirectfinOrigin(input: string): string | null {
  const raw = input.trim();
  if (!/^https:\/\/[^/?#@\\\s]+\/?$/i.test(raw)) return null;
  try {
    const url = new URL(raw);
    return url.protocol === 'https:' && !url.username && !url.password && url.pathname === '/' && !url.search && !url.hash ? url.origin : null;
  } catch { return null; }
}
export function validDirectfinKey(value: string): boolean { return keyPattern.test(value); }
export function directfinMediaGrant(value: unknown, origin: string): string | null {
  if (typeof value !== 'string' || /[\s\\]/.test(value) || !/^https:\/\/[^/?#@]+\/videoplayback\?df=[A-Za-z0-9_-]{1,16000}$/i.test(value)) return null;
  try {
    const base = normalizeDirectfinOrigin(origin), url = new URL(value);
    return base && url.origin === base && url.pathname === '/videoplayback' && grantPattern.test(url.search) && !url.username && !url.password && !url.hash ? value : null;
  } catch { return null; }
}
function checkedVideoId(id: string): string {
  if (!videoPattern.test(id) || localPattern.test(id)) throw new Error('Invalid remote YouTube video ID');
  return id;
}
function record(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : {};
}
export interface DirectfinProgressWrite {positionMs:number;durationMs:number;lease:string;sequence:number}
function accountPage(page:number){return new URLSearchParams({page:String(Math.min(10000,Math.max(1,Math.trunc(page)||1))),max_results:'25'});}
function checkedPlaylist(id:string){if(!/^IVPLdf[0-9a-f]{32}$/.test(id))throw new Error('Invalid private playlist');return id;}
function checkedTitle(title:string){const value=title.trim();if(!value||value.length>200||/[\u0000-\u001f\u007f]/.test(value))throw new Error('Invalid playlist title');return value;}
export interface DirectfinSearchVideo { id: string; title: string; author: string; }
export function parseDirectfinSearch(value: unknown): DirectfinSearchVideo[] {
  if (!Array.isArray(value)) throw new Error('Invalid Directfin search response');
  const result: DirectfinSearchVideo[] = [], seen = new Set<string>();
  for (const raw of value) {
    const row = record(raw), id = row.videoId;
    if (row.type !== 'video' || typeof id !== 'string' || !videoPattern.test(id) || localPattern.test(id) || seen.has(id) || typeof row.title !== 'string' || !row.title.trim()) continue;
    seen.add(id); result.push({id, title: row.title.trim().slice(0, 500), author: typeof row.author === 'string' ? row.author.slice(0, 500) : ''});
    if (result.length >= 100) break;
  }
  return result;
}
export function countDirectfinMediaGrants(value: unknown, origin: string): { progressive: number; adaptive: number } {
  const root = record(value);
  const count = (rows: unknown) => Array.isArray(rows) ? rows.filter(row => directfinMediaGrant(record(row).url, origin) !== null).length : 0;
  return {progressive: count(root.formatStreams), adaptive: count(root.adaptiveFormats)};
}

async function boundedBody(response: Response, limit: number): Promise<Uint8Array> {
  if (Number(response.headers.get('Content-Length')) > limit) { await response.body?.cancel(); throw new Error('Directfin response too large'); }
  const reader = response.body?.getReader();
  if (!reader) throw new Error('Empty Directfin response');
  let size = 0; const chunks: Uint8Array[] = [];
  try {
    for (;;) {
      const {done, value} = await reader.read();
      if (done) break;
      size += value.byteLength;
      if (size > limit) { await reader.cancel(); throw new Error('Directfin response too large'); }
      chunks.push(value);
    }
  } finally { reader.releaseLock(); }
  const body = new Uint8Array(size); let offset = 0;
  for (const chunk of chunks) { body.set(chunk, offset); offset += chunk.byteLength; }
  return body;
}

// Only fixed, credential-free messages are surfaced to the diagnostic UI.
class DirectfinDiagnosticError extends Error {
  constructor(message:string,readonly status?:number){super(message);}
}
export function directfinDiagnosticMessage(error: unknown, fallback: string): string {
  return error instanceof DirectfinDiagnosticError ? error.message : fallback;
}

export class DirectfinYoutubeTransport {
  readonly origin: string;
  #key: string;
  #request: typeof fetch;
  constructor(origin: string, key: string, request: typeof fetch = (input, init) => globalThis.fetch(input, init)) {
    const base = normalizeDirectfinOrigin(origin);
    if (!base) throw new DirectfinDiagnosticError('Invalid listener URL. Enter the HTTPS origin only, without an API path or query.');
    const credential = key.trim();
    if (!validDirectfinKey(credential)) throw new DirectfinDiagnosticError('Invalid personal API key format. Use the Directfin Invidious key, not a music password or Subsonic key.');
    this.origin = base; this.#key = credential; this.#request = request;
  }
  /** Accept only URLs constructed by the methods below, never arbitrary upstream URLs. */
  async #get(path: string, query: URLSearchParams | undefined, types: readonly string[], limit: number, signal?: AbortSignal) {
    const url = new URL(path, this.origin);
    if (url.origin !== this.origin) throw new Error('Invalid Directfin request');
    if (query) url.search = query.toString();
    const controller = new AbortController(), abort = () => controller.abort();
    if (signal?.aborted) abort(); else signal?.addEventListener('abort', abort, {once:true});
    const timer = setTimeout(abort, 15_000);
    try {
      let response: Response;
      try {
        response = await this.#request(url, {method:'GET', signal:controller.signal, credentials:'omit', redirect:'error', cache:'no-store', referrerPolicy:'no-referrer', headers:{Accept:types.join(', '), 'X-Directfin-API-Key':this.#key}});
      } catch {
        throw new DirectfinDiagnosticError(controller.signal.aborted
          ? 'Directfin request timed out or was cancelled.'
          : 'Browser could not complete the Directfin request. Check Console for CSP, CORS, TLS, blocked requests or redirects.');
      }
      if (response.redirected || (response.url && new URL(response.url).origin !== this.origin)) { await response.body?.cancel(); throw new DirectfinDiagnosticError('Unexpected Directfin redirect.'); }
      if (!response.ok) { await response.body?.cancel(); throw new DirectfinDiagnosticError(`Directfin returned HTTP ${response.status}.`,response.status); }
      const type = (response.headers.get('Content-Type') ?? '').split(';')[0].trim().toLowerCase();
      if (!types.includes(type)) { await response.body?.cancel(); throw new DirectfinDiagnosticError('Unexpected Directfin response type. Check the API listener and proxy.'); }
      return {bytes:await boundedBody(response, limit), type};
    } finally { clearTimeout(timer); signal?.removeEventListener('abort', abort); }
  }
  async #json(path: string, query?: URLSearchParams, signal?: AbortSignal, limit = jsonLimit): Promise<unknown> {
    const {bytes} = await this.#get(path, query, ['application/json'], limit, signal);
    try { return JSON.parse(new TextDecoder('utf-8', {fatal:true}).decode(bytes)); }
    catch { throw new DirectfinDiagnosticError('Invalid Directfin JSON response.'); }
  }
  async testConnection(signal?: AbortSignal): Promise<void> {
    const stats = record(await this.#json('/api/v1/stats', undefined, signal, 64 * 1024));
    if (record(stats.software).branch !== 'directfin') throw new DirectfinDiagnosticError('The stats response does not identify a Directfin YouTube API.');
  }
  async search(query: string, page = 1, signal?: AbortSignal): Promise<DirectfinSearchVideo[]> {
    const q = query.trim().slice(0, 200); if (!q) return [];
    return parseDirectfinSearch(await this.#json('/api/v1/search', new URLSearchParams({q,type:'video',page:String(Math.max(1,Math.min(100,Math.trunc(page)||1)))}), signal));
  }
  videoMetadata(id: string, signal?: AbortSignal): Promise<unknown> {
    return this.#json(`/api/v1/videos/${checkedVideoId(id)}`, new URLSearchParams({local:'true'}), signal);
  }
  async dashManifest(id: string, signal?: AbortSignal): Promise<string> {
    const {bytes} = await this.#get(`/api/manifest/dash/id/${checkedVideoId(id)}`, new URLSearchParams({local:'true'}), ['application/dash+xml'], 4 * 1024 * 1024, signal);
    return new TextDecoder('utf-8', {fatal:true}).decode(bytes);
  }
  captionTracks(id:string,signal?:AbortSignal):Promise<unknown> {
    return this.#json(`/api/v1/captions/${checkedVideoId(id)}`,undefined,signal);
  }
  async captionTrack(id:string,label:string,signal?:AbortSignal):Promise<Blob> {
    if(!label.trim()||label.length>256||/[\u0000-\u001f\u007f]/.test(label))throw new DirectfinDiagnosticError('Invalid caption label.');
    const {bytes}=await this.#get(`/api/v1/captions/${checkedVideoId(id)}`,new URLSearchParams({label}),['text/vtt'],jsonLimit,signal);
    const body=new TextDecoder('utf-8',{fatal:true}).decode(bytes);
    if(!/^WEBVTT(?:[ \t][^\r\n]*)?\r?\n/.test(body))throw new DirectfinDiagnosticError('Invalid Directfin WebVTT response.');
    return new Blob([body],{type:'text/vtt'});
  }
  async sponsorSegments(id:string,signal?:AbortSignal):Promise<unknown> {
    try{return await this.#json(`/api/v1/sponsorblock/${checkedVideoId(id)}`,undefined,signal);}
    catch(error){if(error instanceof DirectfinDiagnosticError&&error.status===404)return [];throw error;}
  }
  // Browser account transport is a separate opt-in API, never the native SID path.
  async #account(path:string,method:string,signal?:AbortSignal,body?:unknown):Promise<unknown> {
    const url=new URL('/api/v1/browser/account/'+path,this.origin);
    const controller=new AbortController(),abort=()=>controller.abort();
    if(signal?.aborted)abort();else signal?.addEventListener('abort',abort,{once:true});
    const timer=setTimeout(abort,15_000);
    try {
      const headers:Record<string,string>={Accept:'application/json','X-Directfin-API-Key':this.#key,'X-Directfin-Browser-Account':'1'};
      if(path==='history'||path.startsWith('history?')||path.startsWith('history/'))headers['X-Directfin-Catalog']='video';
      if(body!==undefined)headers['Content-Type']='application/json';
      let response:Response;
      try{response=await this.#request(url,{method,headers,body:body===undefined?undefined:JSON.stringify(body),signal:controller.signal,keepalive:method==='PUT'&&path.endsWith('/progress'),credentials:'omit',redirect:'error',cache:'no-store',referrerPolicy:'no-referrer'});}
      catch{throw new DirectfinDiagnosticError('Directfin account request unavailable or cancelled.');}
      if(response.redirected||(response.url&&new URL(response.url).origin!==this.origin)){await response.body?.cancel();throw new DirectfinDiagnosticError('Unexpected Directfin account redirect.');}
      if(!response.ok){await response.body?.cancel();throw new DirectfinDiagnosticError(response.status===409?'Account or playback session changed. Refresh before retrying.':`Directfin account returned HTTP ${response.status}.`,response.status);}
      if(response.status===204)return null;
      if((response.headers.get('Content-Type')??'').split(';')[0].trim().toLowerCase()!=='application/json'){await response.body?.cancel();throw new DirectfinDiagnosticError('Unexpected account response type.');}
      return JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(await boundedBody(response,4*1024*1024)));
    }finally{clearTimeout(timer);signal?.removeEventListener('abort',abort);}
  }
  accountHistory(page=1,signal?:AbortSignal){return this.#account('history?'+accountPage(page),'GET',signal);}
  accountHistoryAdd(id:string,signal?:AbortSignal){return this.#account('history/'+checkedVideoId(id),'POST',signal);}
  accountHistoryRemove(id:string,signal?:AbortSignal){return this.#account('history/'+checkedVideoId(id),'DELETE',signal);}
  accountHistoryClear(signal?:AbortSignal){return this.#account('history','DELETE',signal);}
  accountProgress(id:string,start:boolean,signal?:AbortSignal){return this.#account('history/'+checkedVideoId(id)+'/progress',start?'POST':'GET',signal);}
  accountProgressWrite(id:string,progress:DirectfinProgressWrite,signal?:AbortSignal){
    if(!/^[0-9a-f]{32}$/.test(progress.lease)||!Number.isSafeInteger(progress.sequence)||progress.sequence<1||!Number.isSafeInteger(progress.positionMs)||!Number.isSafeInteger(progress.durationMs)||progress.positionMs<0||progress.durationMs<0||progress.durationMs>604800000||progress.positionMs>604800000||(progress.durationMs>0&&progress.positionMs>progress.durationMs))throw new Error('Invalid playback progress');
    return this.#account('history/'+checkedVideoId(id)+'/progress','PUT',signal,progress);
  }
  accountSubscriptions(signal?:AbortSignal){return this.#account('subscriptions','GET',signal);}
  accountSubscribe(id:string,add:boolean,signal?:AbortSignal){if(!/^UC[A-Za-z0-9_-]{22}$/.test(id))throw new Error('Invalid channel');return this.#account('subscriptions/'+id,add?'POST':'DELETE',signal);}
  accountFeed(page=1,signal?:AbortSignal){return this.#account('feed?'+accountPage(page),'GET',signal);}
  accountPlaylists(signal?:AbortSignal){return this.#account('playlists','GET',signal);}
  accountPlaylist(id:string,signal?:AbortSignal){return this.#account('playlists/'+checkedPlaylist(id),'GET',signal);}
  accountPlaylistCreate(title:string,signal?:AbortSignal){return this.#account('playlists','POST',signal,{title:checkedTitle(title),privacy:'private'});}
  accountPlaylistRename(id:string,title:string,signal?:AbortSignal){return this.#account('playlists/'+checkedPlaylist(id),'PATCH',signal,{title:checkedTitle(title)});}
  accountPlaylistDelete(id:string,signal?:AbortSignal){return this.#account('playlists/'+checkedPlaylist(id)+'?remote_only=true','DELETE',signal);}
  accountPlaylistAdd(id:string,video:string,signal?:AbortSignal){return this.#account('playlists/'+checkedPlaylist(id)+'/videos','POST',signal,{videoId:checkedVideoId(video)});}
  accountPlaylistRemove(id:string,entry:string,signal?:AbortSignal){if(!/^[0-9a-f]{32}$/.test(entry))throw new Error('Invalid playlist entry');return this.#account('playlists/'+checkedPlaylist(id)+'/videos/'+entry,'DELETE',signal);}
  accountWatchLater(signal?:AbortSignal){return this.#account('watch_later','GET',signal);}
  accountWatchLaterSet(id:string,add:boolean,signal?:AbortSignal){return this.#account('watch_later/'+checkedVideoId(id),add?'PUT':'DELETE',signal);}
  async thumbnail(id: string, signal?: AbortSignal): Promise<Blob> {
    const {bytes,type} = await this.#get(`/vi/${checkedVideoId(id)}/mqdefault.jpg`, undefined, ['image/jpeg','image/webp','image/png'], jsonLimit, signal);
    const buffer = new ArrayBuffer(bytes.byteLength);
    new Uint8Array(buffer).set(bytes);
    return new Blob([buffer], {type});
  }
}
