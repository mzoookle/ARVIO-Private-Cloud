'use client';
import {useEffect,useRef,type RefObject} from 'react';
import {accountLease,accountPosition,progressSample} from '@/lib/youtube/directfinAccount';
import type {DirectfinYoutubeTransport,DirectfinProgressWrite} from '@/lib/youtube/directfinTransport';

/** Adult-only history and lease-based resume. A failed account request never prevents playback. */
export function useDirectfinProgress(client:DirectfinYoutubeTransport,id:string,enabled:boolean,media:RefObject<HTMLVideoElement|null>,resume:RefObject<{time:number;play:boolean}>) {
  const initial=useRef<Promise<void>>(Promise.resolve());
  useEffect(()=>{
    initial.current=Promise.resolve();
    const node=media.current;if(!enabled||!node)return;
    const c=new AbortController(),lookup=new AbortController();
    const timeout=window.setTimeout(()=>lookup.abort(),2500);
    let active=true,started=false,lease:string|null=null,seq=0,failed=false,lastSent=-1,lastSample:DirectfinProgressWrite|null=null,inflight=false,pending=false;
    initial.current=client.accountProgress(id,false,lookup.signal).then(raw=>{if(active&&!lookup.signal.aborted&&!started)resume.current.time=accountPosition(raw);},()=>{}).finally(()=>window.clearTimeout(timeout));
    const sample=()=>{if(!active||!lease||failed||node.readyState<1)return;const row=progressSample(node.currentTime,node.duration,lease,seq+1);if(row)lastSample=row;};
    function send(final=false){
      if(!lease||failed||!lastSample||(lastSample.positionMs===lastSent&&!(final&&inflight)))return;
      if(inflight&&!final){pending=true;return;}
      // Sequence numbers are monotonic even if a final request races the previous one.
      const row={...lastSample,sequence:++seq};lastSent=row.positionMs;inflight=true;
      void client.accountProgressWrite(id,row,final?undefined:c.signal).catch(()=>{failed=true;}).finally(()=>{inflight=false;if(active&&pending){pending=false;send();}});
    }
    const playing=()=>{
      if(started||!active)return;started=true;
      void (async()=>{
        await client.accountHistoryAdd(id,c.signal);
        if(!active)return;
        lease=accountLease(await client.accountProgress(id,true,c.signal));
        if(active&&lease){sample();send();}
      })().catch(()=>{failed=true;});
    };
    const time=()=>{if(!node.paused||node.seeking)sample();};
    const paused=()=>{sample();send();};
    const ended=()=>{sample();send();};
    const tick=window.setInterval(()=>{if(!node.paused){sample();send();}},10000);
    const leaving=()=>{sample();send(true);};
    node.addEventListener('playing',playing);node.addEventListener('timeupdate',time);node.addEventListener('seeked',sample);node.addEventListener('pause',paused);node.addEventListener('ended',ended);window.addEventListener('pagehide',leaving);
    return()=>{
      // The last valid sample is captured before the player clears its source.
      active=false;lookup.abort();window.clearTimeout(timeout);window.clearInterval(tick);
      node.removeEventListener('playing',playing);node.removeEventListener('timeupdate',time);node.removeEventListener('seeked',sample);node.removeEventListener('pause',paused);node.removeEventListener('ended',ended);window.removeEventListener('pagehide',leaving);
      send(true);c.abort();
    };
  },[client,id,enabled,media,resume]);
  return initial;
}
