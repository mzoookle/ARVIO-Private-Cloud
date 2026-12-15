import type {DirectfinSearchVideo} from './directfinTransport';
export type KidsHistory = DirectfinSearchVideo & {position:number; session:string};
export type KidsSubscription = {id:string;title:string};
export type KidsLibrary = {history:KidsHistory[];subscriptions:KidsSubscription[]};
const empty=():KidsLibrary=>({history:[],subscriptions:[]});
const videoId=(id:unknown):id is string=>typeof id==='string'&&/^[A-Za-z0-9_-]{11}$/.test(id)&&!/^df[A-Za-z0-9_-]{8}B$/.test(id);
const channelId=(id:unknown):id is string=>typeof id==='string'&&/^UC[A-Za-z0-9_-]{22}$/.test(id);
const str=(v:unknown)=>typeof v==='string'?v.slice(0,500):'';
const position=(v:unknown)=>typeof v==='number'&&Number.isFinite(v)&&v>=0&&v<=604800?v:0;
export function kidsLibraryKey(account:string|undefined,profile:string){if(!profile)throw Error('Child profile required');return 'arvio.web.directfin.kids.v1:'+JSON.stringify([account??null,profile]);}
export function decodeKidsLibrary(raw:string|null):KidsLibrary {
  try {
    const r=JSON.parse(raw??'null');if(!r)return empty();
    const seen=new Set<string>(),channels=new Set<string>();
    return {history:(Array.isArray(r.history)?r.history:[]).slice(0,200).flatMap((v:Partial<KidsHistory>|null)=>{
      if(!v||!videoId(v.id)||seen.has(v.id))return [];seen.add(v.id);return [{id:v.id,title:str(v.title)||v.id,author:str(v.author),position:position(v.position),session:str(v.session).slice(0,64)}];
    }),subscriptions:(Array.isArray(r.subscriptions)?r.subscriptions:[]).slice(0,200).flatMap((v:Partial<KidsSubscription>|null)=>{
      if(!v||!channelId(v.id)||channels.has(v.id))return [];channels.add(v.id);return [{id:v.id,title:str(v.title)||v.id}];
    })};
  }catch{return empty();}
}
export function updateKidsLibrary(storage:Pick<Storage,'getItem'|'setItem'>,key:string,edit:(lib:KidsLibrary)=>KidsLibrary){const next=edit(decodeKidsLibrary(storage.getItem(key)));storage.setItem(key,JSON.stringify(next));return next;}
export function startKidsHistory(lib:KidsLibrary,video:DirectfinSearchVideo,session:string):KidsLibrary {
  if(!videoId(video.id)||!session)return lib;
  return {...lib,history:[{id:video.id,title:str(video.title)||video.id,author:str(video.author),position:lib.history.find(v=>v.id===video.id)?.position??0,session},...lib.history.filter(v=>v.id!==video.id)].slice(0,200)};
}
export function checkpointKidsHistory(lib:KidsLibrary,id:string,session:string,time:number,duration:number,ended=false):KidsLibrary {
  if(!Number.isFinite(time)||time<0||time>604800)return lib;
  const row=lib.history.find(v=>v.id===id);if(!row||row.session!==session)return lib;
  const next=ended?0:Number.isFinite(duration)&&duration>0?Math.min(time,duration):time;
  return {...lib,history:lib.history.map(v=>v.id===id?{...v,position:next}:v)};
}
export function setKidsSubscription(lib:KidsLibrary,id:string,title:string,subscribed:boolean):KidsLibrary {
  if(!channelId(id))return lib;
  if(!subscribed)return {...lib,subscriptions:lib.subscriptions.filter(s=>s.id!==id)};
  if(lib.subscriptions.some(s=>s.id===id)||lib.subscriptions.length>=200)return lib;
  return {...lib,subscriptions:[...lib.subscriptions,{id,title:str(title)||id}]};
}
