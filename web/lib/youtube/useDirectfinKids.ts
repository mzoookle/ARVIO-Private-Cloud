'use client';
import {useMemo,useSyncExternalStore} from 'react';
import {decodeKidsLibrary,updateKidsLibrary,kidsLibraryKey,type KidsLibrary} from './directfinKids';
const changed='arvio:youtube-kids-library-changed';
function subscribe(notify:()=>void){window.addEventListener(changed,notify);window.addEventListener('storage',notify);return()=>{window.removeEventListener(changed,notify);window.removeEventListener('storage',notify);};}
export function readKidsLibrary(key:string){return decodeKidsLibrary(window.localStorage.getItem(key));}
export function editKidsLibrary(key:string,edit:(lib:KidsLibrary)=>KidsLibrary){const result=updateKidsLibrary(window.localStorage,key,edit);window.dispatchEvent(new Event(changed));return result;}
export function useDirectfinKids(account:string|undefined,profile:string){
  const key=kidsLibraryKey(account,profile);
  const raw=useSyncExternalStore(subscribe,()=>{try{return window.localStorage.getItem(key);}catch{return null;}},()=>null);
  return {key,library:useMemo(()=>decodeKidsLibrary(raw),[raw])};
}
