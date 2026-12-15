'use client';
import {useEffect,type RefObject} from 'react';
import {kidsLibraryKey,startKidsHistory,checkpointKidsHistory} from '@/lib/youtube/directfinKids';
import {readKidsLibrary,editKidsLibrary} from '@/lib/youtube/useDirectfinKids';
import type {DirectfinSearchVideo} from '@/lib/youtube/directfinTransport';
/** Only a child-scoped local record. No account transport or Cloud operations. */
export function useDirectfinKidsProgress(account:string|undefined,profile:string,video:DirectfinSearchVideo,enabled:boolean,media:RefObject<HTMLVideoElement|null>,resume:RefObject<{time:number;play:boolean}>) {
  useEffect(()=>{
    const node=media.current;if(!enabled||!profile||!node)return;
    const key=kidsLibraryKey(account,profile),session=crypto.randomUUID();let started=false,lastTime=0,lastDuration=0,complete=false;
    try{resume.current.time=readKidsLibrary(key).history.find(v=>v.id===video.id)?.position??0;}catch{/* Playback remains available. */}
    function sample(){if(node&&node.readyState>=1&&Number.isFinite(node.currentTime)){lastTime=node.currentTime;lastDuration=node.duration;}}
    function save(){if(!started)return;try{editKidsLibrary(key,lib=>checkpointKidsHistory(lib,video.id,session,lastTime,lastDuration,complete));}catch{/* Local storage unavailable. */}}
    function playing(){if(!started){try{editKidsLibrary(key,lib=>startKidsHistory(lib,video,session));started=true;}catch{return;}}complete=false;sample();save();}
    function pause(){sample();save();}
    function ended(){complete=true;sample();save();}
    const tick=window.setInterval(()=>{if(!node.paused){sample();save();}},10000);
    node.addEventListener('playing',playing);node.addEventListener('timeupdate',sample);node.addEventListener('seeked',sample);node.addEventListener('pause',pause);node.addEventListener('ended',ended);window.addEventListener('pagehide',pause);
    return()=>{window.clearInterval(tick);node.removeEventListener('playing',playing);node.removeEventListener('timeupdate',sample);node.removeEventListener('seeked',sample);node.removeEventListener('pause',pause);node.removeEventListener('ended',ended);window.removeEventListener('pagehide',pause);save();};
  },[account,profile,video,enabled,media,resume]);
}
