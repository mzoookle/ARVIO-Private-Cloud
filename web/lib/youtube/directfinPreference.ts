'use client';
import { useMemo, useSyncExternalStore } from 'react';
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
export function writeDirectfinPreference(accountId:string|undefined, profile:YoutubeProfileScope, value:DirectfinPreference) {
  saveDirectfinPreference(window.localStorage,accountId,profile,value);
  window.dispatchEvent(new Event(changed));
}
