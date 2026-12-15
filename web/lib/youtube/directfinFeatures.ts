import type { YoutubeQuality } from './quality';
export interface DirectfinCaption {label:string; language:string;}
export function directfinCaptions(value:unknown):DirectfinCaption[] {
  const rows=(value as {captions?:unknown}|null)?.captions;
  if(!Array.isArray(rows))throw Error('Invalid caption listing');
  const seen=new Set<string>();const result:DirectfinCaption[]=[];
  for(const row of rows.slice(0,100)){
    if(!row||typeof row.label!=='string'||!row.label.trim()||row.label.length>256||/[\u0000-\u001f\u007f]/.test(row.label)||seen.has(row.label))continue;
    const language=typeof row.languageCode==='string'&&/^[a-z]{2,8}(?:-[a-z0-9]{1,8})*$/i.test(row.languageCode)?row.languageCode.toLowerCase():'';
    seen.add(row.label);result.push({label:row.label,language});
  }
  return result;
}
export type DirectfinPlayerDefaults={height:number|null;codec:'auto'|'H.264'|'VP9'|'AV1';caption:string;autoSkip:boolean};
export function parseDirectfinPlayerDefaults(raw:string|null):DirectfinPlayerDefaults {
  const defaults:DirectfinPlayerDefaults={height:null,codec:'auto',caption:'',autoSkip:true};
  try {
    const value=JSON.parse(raw??'null');if(!value)return defaults;
    return {height:[2160,1440,1080,720,480,360,240,144].includes(value.height)?value.height:null,
      codec:['H.264','VP9','AV1'].includes(value.codec)?value.codec:'auto',
      caption:typeof value.caption==='string'&&/^[a-z]{2,8}(?:-[a-z0-9]{1,8})*$/i.test(value.caption)?value.caption.toLowerCase():'',autoSkip:value.autoSkip!==false};
  }catch{return defaults;}
}
function preferenceKey(account:string|undefined,owner:string){return 'arvio.web.directfin.player.v1:'+JSON.stringify([account??null,owner]);}
export function readDirectfinPlayerDefaults(account:string|undefined,owner:string|undefined){
  try{return parseDirectfinPlayerDefaults(owner?localStorage.getItem(preferenceKey(account,owner)):null);}catch{return parseDirectfinPlayerDefaults(null);}
}
export function saveDirectfinPlayerDefaults(account:string|undefined,owner:string|undefined,kids:boolean,defaults:DirectfinPlayerDefaults){
  if(!owner||kids)throw Error('Adult profile required');localStorage.setItem(preferenceKey(account,owner),JSON.stringify(parseDirectfinPlayerDefaults(JSON.stringify(defaults))));
}
// Child settings use a separate key. SponsorBlock policy stays inherited.
function kidsPreferenceKey(account:string|undefined,profile:string){return 'arvio.web.directfin.kids.player.v1:'+JSON.stringify([account??null,profile]);}
export function readKidsDirectfinPlayerDefaults(account:string|undefined,profile:string,owner:string|undefined):DirectfinPlayerDefaults {
  const inherited=readDirectfinPlayerDefaults(account,owner);
  try{const raw=localStorage.getItem(kidsPreferenceKey(account,profile));return raw?{...parseDirectfinPlayerDefaults(raw),autoSkip:inherited.autoSkip}:inherited;}catch{return inherited;}
}
export function saveKidsDirectfinPlayerDefaults(account:string|undefined,profile:string,defaults:DirectfinPlayerDefaults){
  if(!profile)throw Error('Child profile required');const {height,codec,caption}=parseDirectfinPlayerDefaults(JSON.stringify(defaults));
  localStorage.setItem(kidsPreferenceKey(account,profile),JSON.stringify({height,codec,caption}));
}
/** Only select from representations already filtered by dash.js/browser. */
export function preferredDirectfinQuality(defaults:DirectfinPlayerDefaults,rows:YoutubeQuality[]):YoutubeQuality|undefined {
  if(defaults.height===null&&defaults.codec==='auto')return undefined;
  const candidates=rows.filter(q=>defaults.height===null||q.height<=defaults.height);
  const preferred=defaults.codec==='auto'?candidates:candidates.filter(q=>q.label.endsWith(' · '+defaults.codec));
  return [...(preferred.length?preferred:candidates)].sort((a,b)=>b.height-a.height||b.bitrate-a.bitrate)[0];
}
