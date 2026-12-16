'use client';
import {refreshSettings,saveConnection} from './settingsCloud';
import { useEffect, useMemo, useSyncExternalStore } from 'react';
import { decodeDirectfinPreference, directfinOwner, directfinStorageKey, saveDirectfinPreference, type DirectfinPreference, type YoutubeProfileScope } from './directfinConfig';
import { DirectfinYoutubeTransport } from './directfinTransport';
const changed='arvio:youtube-backend-changed';
function subscribe(notify:()=>void) {
  window.addEventListener('storage',notify);window.addEventListener(changed,notify);
  return()=>{window.removeEventListener('storage',notify);window.removeEventListener(changed,notify);};
}
export function useDirectfinPreference(accountId:string|undefined, profile:YoutubeProfileScope|null|undefined, profiles:readonly YoutubeProfileScope[]) {
  const ownerId=directfinOwner(profile,profiles);
  const storageKey=ownerId?directfinStorageKey(accountId,ownerId):null;
  const id=profile?.id;
  useEffect(()=>{
    if(!accountId||!ownerId||!id)return;
    let generation=0;
    function refresh(){
      const token=++generation;
      void refreshSettings(accountId!,ownerId!,id!,()=>token===generation).catch(()=>{/* retain last good offline cache */});
    }
    refresh();
    const timer=window.setInterval(refresh,15000);
    window.addEventListener('focus',refresh);
    window.addEventListener(changed,refresh);
    return ()=>{generation++;window.clearInterval(timer);window.removeEventListener('focus',refresh);window.removeEventListener(changed,refresh);};
  },[accountId,ownerId,id]);
  const raw=useSyncExternalStore(subscribe,()=>{
    if(!storageKey)return 'unavailable';
    try{return window.localStorage.getItem(storageKey);}catch{return 'unavailable';}
  },()=> 'unavailable' as string|null);
  return useMemo(()=>{
    const preference=decodeDirectfinPreference(raw);
    const connection=preference.backend==='directfin'?preference.connection:null;
    return {preference,client:connection?new DirectfinYoutubeTransport(connection.origin,connection.key):null,revision:connection?.revision??'',ownerId};
  },[raw,ownerId,storageKey]);
}
export async function writeDirectfinPreference(accountId:string|undefined, profile:YoutubeProfileScope, value:DirectfinPreference) {
  if(profile.isKidsProfile||!profile.id)throw Error('Adult profile required');
  if(value.backend==='directfin'&&!value.connection)value={backend:'invidious'};
  const valid=decodeDirectfinPreference(JSON.stringify(value));
  if(valid.backend==='directfin'&&!valid.connection)throw Error('Invalid connection');
  if(accountId)await saveConnection(accountId,profile.id,valid);
  saveDirectfinPreference(window.localStorage,accountId,profile,valid);
  window.dispatchEvent(new Event(changed));
}
