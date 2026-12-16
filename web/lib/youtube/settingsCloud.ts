import {mutateCloudPayload, pullRawPayload} from '../cloud';
import {authClient} from '../store/clients';
import {record, stamp} from './library';
import {decodeDirectfinPreference, directfinStorageKey, saveDirectfinPreference, type DirectfinPreference} from './directfinConfig';
import {readScopedYoutubePlaybackDefaults, saveScopedYoutubePlaybackDefaults, parseDefaultQuality, type KidsPlaybackScope, type YoutubePlaybackDefaults} from './playbackDefaults';
import {readDirectfinPlayerDefaults, readKidsDirectfinPlayerDefaults, saveDirectfinPlayerDefaults, saveKidsDirectfinPlayerDefaults, type DirectfinPlayerDefaults} from './directfinFeatures';

type Root = Record<string,unknown>;
const connection='youtubeConnectionJson', playback='youtubePlaybackJson';
const event='arvio:youtube-backend-changed';
function check(account:string) {
  if(authClient.session?.userId!==account) throw Error('Account changed');
}
function settings(root:Root,id:string,kids:boolean) {
  const profiles=Array.isArray(root.profiles)?root.profiles.map(record):[];
  const p=profiles.find(row=>row.id===id);
  if(!p || (p.isKidsProfile===true)!==kids || (Array.isArray(root.deletedProfileIds)&&root.deletedProfileIds.includes(id)))
    throw Error('Profile changed');
  return record(record(root.profileSettingsById)[id]);
}
function put(root:Root,id:string,prior:Root,field:string,value:unknown,legacy=false) {
  root.profileSettingsById={...record(root.profileSettingsById),[id]:{...prior,[field]:JSON.stringify(value)}};
  const key='p:'+id+':'+field;
  if(legacy) root.fieldUpdatedAt={...record(root.fieldUpdatedAt),[key]:1};
  else stamp(root,key);
}

export async function saveConnection(account:string,id:string,value:DirectfinPreference) {
  check(account);
  await mutateCloudPayload(authClient,root=>{
    check(account);
    put(root,id,settings(root,id,false),connection,value);
  });
  check(account);
}

function storePlayback(scope:KidsPlaybackScope,player:YoutubePlaybackDefaults,extra?:DirectfinPlayerDefaults) {
  const {account,profile,adult}=scope;
  saveScopedYoutubePlaybackDefaults(player,!!adult,scope);
  const current=extra??(adult?readDirectfinPlayerDefaults(account,profile):readKidsDirectfinPlayerDefaults(account,profile,undefined));
  const next={...current,height:player.quality};
  if(adult)saveDirectfinPlayerDefaults(account,profile,false,next);
  else saveKidsDirectfinPlayerDefaults(account,profile,next);
}
export async function savePlayer(scope:KidsPlaybackScope,player:Partial<YoutubePlaybackDefaults>,extra?:DirectfinPlayerDefaults) {
  const {account,profile,adult}=scope;
  let next={...readScopedYoutubePlaybackDefaults(scope),...player};
  if(account){
    check(account);
    await mutateCloudPayload(authClient,root=>{
      check(account);
      const prior=settings(root,profile,!adult);
      const old=prior[playback];
      const saved=typeof old==='string'?record(JSON.parse(old)):{};
      next={...next,...saved,...player};
      if(!adult)next.showComments=false;
      put(root,profile,prior,playback,next);
      if(extra)put(root,profile,settings(root,profile,!adult),'youtubeWebPlayerJson',extra);
    });
    check(account);
  }
  storePlayback(scope,next,extra);
}

export async function refreshSettings(account:string,owner:string,id:string,active:()=>boolean) {
  check(account);
  const root=await pullRawPayload(authClient);
  check(account);
  if(!active())return;
  const prior=settings(root,owner,false);
  const key=directfinStorageKey(account,owner);
  const before=window.localStorage.getItem(key);
  const raw=prior[connection];
  if(typeof raw==='string'){
    const value=decodeDirectfinPreference(raw);
    if(value.backend==='directfin'&&!value.connection)throw Error('Invalid cloud connection');
    if(JSON.stringify(value)!==before){
      saveDirectfinPreference(window.localStorage,account,{id:owner},value);
      window.dispatchEvent(new Event(event));
    }
  } else if(raw===undefined && id===owner && before){
    const legacy=decodeDirectfinPreference(before);
    if(legacy.backend==='directfin'&&legacy.connection){
      await mutateCloudPayload(authClient,fresh=>{
        check(account);
        const current=settings(fresh,owner,false);
        if(active() && current[connection]===undefined && window.localStorage.getItem(key)===before)
          put(fresh,owner,current,connection,legacy,true);
      });
      return;
    }
  }
  for(const profile of new Set([owner,id])){
    const data=settings(root,profile,profile!==owner);
    const json=data[playback],extra=data.youtubeWebPlayerJson;
    if(typeof json!=='string')continue;
    const value=record(JSON.parse(json));
    if(typeof value.startFullscreen!=='boolean'||typeof value.showComments!=='boolean')continue;
    storePlayback({account,profile,adult:profile===owner},{
      startFullscreen:value.startFullscreen,quality:parseDefaultQuality(value.quality),
      showComments:profile===owner && value.showComments
    },typeof extra==='string'?JSON.parse(extra):undefined);
  }
}
