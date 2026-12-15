'use client';
import {useEffect,useRef,useState,type RefObject} from 'react';
import {readYoutubePlaybackLibrary,saveYoutubeCheckpoint} from '@/lib/youtube/sync';
import {YoutubeCheckpointQueue,youtubeCheckpoint,youtubeResumeStart,type YoutubeCheckpoint} from '@/lib/youtube/playbackHistory';
import {remoteVideoId} from '@/lib/youtube/directfinAccount';
import type {YoutubeVideo} from '@/lib/youtube/provider';
import type {DirectfinSearchVideo} from '@/lib/youtube/directfinTransport';
/** Kids use the same ARVIO profile fields as standalone Invidious. Never the Directfin account API. */
export function useDirectfinKidsProgress(account:string|undefined,profile:string,video:DirectfinSearchVideo,enabled:boolean,media:RefObject<HTMLVideoElement|null>,resume:RefObject<{time:number;play:boolean}>) {
  const initial=useRef<Promise<void>>(Promise.resolve());
  const [error,setError]=useState('');
  useEffect(()=>{
    initial.current=Promise.resolve();setError('');
    const node=media.current;if(!enabled||!profile||!node||!remoteVideoId(video.id))return;
    const item:YoutubeVideo={id:video.id,title:video.title.slice(0,500)||video.id,author:video.author.slice(0,200),durationSeconds:null,live:false};
    let active=true,acceptResume=true,started=false,complete=false,last:YoutubeCheckpoint|null=null,finishLookup=()=>{};
    const deadline=new Promise<void>(resolve=>{finishLookup=resolve;});
    const timer=window.setTimeout(()=>{acceptResume=false;if(active)setError('History lookup timed out; playback continues.');finishLookup();},2500);
    const lookup=readYoutubePlaybackLibrary(account,profile).then(lib=>{
      if(active&&acceptResume&&!started)resume.current.time=youtubeResumeStart(lib.history.find(v=>v.id===item.id))/1000;
    },()=>{if(active&&acceptResume)setError('Could not load profile history; playback continues.');});
    initial.current=Promise.race([lookup,deadline]).finally(()=>{acceptResume=false;window.clearTimeout(timer);});
    const queue=new YoutubeCheckpointQueue(async(sample,first)=>{
      const ok=await saveYoutubeCheckpoint(account,profile,item,sample,first);
      if(active)setError(ok?'':'Could not save profile history. Retrying on the next checkpoint.');
      return ok;
    });
    function sample(){if(!started||node!.readyState<1)return;const next=youtubeCheckpoint(node!.currentTime,node!.duration,complete);if(next)last=next;}
    function save(){if(started&&last)queue.submit(last);}
    function playing(){started=true;complete=false;sample();save();}
    function time(){if(!node!.paused)sample();}
    function pause(){sample();save();}
    function ended(){complete=true;sample();save();}
    function seeked(){if(!node!.ended)complete=false;sample();}
    const tick=window.setInterval(()=>{if(!node.paused){sample();save();}},10000);
    node.addEventListener('playing',playing);node.addEventListener('timeupdate',time);node.addEventListener('seeked',seeked);node.addEventListener('pause',pause);node.addEventListener('ended',ended);window.addEventListener('pagehide',pause);
    return()=>{active=false;acceptResume=false;finishLookup();window.clearTimeout(timer);window.clearInterval(tick);node.removeEventListener('playing',playing);node.removeEventListener('timeupdate',time);node.removeEventListener('seeked',seeked);node.removeEventListener('pause',pause);node.removeEventListener('ended',ended);window.removeEventListener('pagehide',pause);save();};
  },[account,profile,video,enabled,media,resume]);
  return {initial,error};
}
