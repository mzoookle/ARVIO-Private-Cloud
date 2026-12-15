'use client';
import { useEffect, useRef, useState } from 'react';
import { Search, Settings } from 'lucide-react';
import { DirectfinYoutubeTransport, directfinDiagnosticMessage, type DirectfinSearchVideo } from '@/lib/youtube/directfinTransport';
import { DirectfinPlayer } from './DirectfinPlayer';
import './youtube.css';

/** Directfin search and progressive playback; account APIs are separate. */
export function DirectfinYoutubeScreen({client,onConfigure,kids}:{client:DirectfinYoutubeTransport|null;onConfigure:()=>void;kids:boolean}) {
  const [draft,setDraft]=useState(''),[query,setQuery]=useState(''),[attempt,setAttempt]=useState(0);
  return <section className="screen yt-screen">
    <div className="yt-heading"><h1>YouTube</h1>{!kids&&<button className="yt-button yt-pill" onClick={onConfigure} aria-label="YouTube instance settings"><Settings size={18}/> Settings</button>}</div>
    <form className="yt-search" onSubmit={e=>{e.preventDefault();setQuery(draft.trim().slice(0,200));setAttempt(n=>n+1);}}><label><Search size={20}/><input aria-label="Search YouTube videos" value={draft} maxLength={200} onChange={e=>setDraft(e.target.value)} placeholder="Search YouTube videos"/></label><button className="yt-button yt-pill" type="submit" disabled={!client||!draft.trim()}>Search</button></form>
    <DirectfinSearch key={JSON.stringify([query,attempt])} client={client} query={query} onConfigure={kids?undefined:onConfigure}/>
  </section>;
}
export function DirectfinSearch({client,query,onConfigure,onRemember}:{client:DirectfinYoutubeTransport|null;query:string;onConfigure?:()=>void;onRemember?:(query:string)=>void}) {
  const term=query.trim().slice(0,200);
  if(!client)return <div className="yt-status"><p>No Directfin connection is configured for this profile.</p>{onConfigure&&<button className="yt-button" onClick={onConfigure}>Instance settings</button>}</div>;
  if(!term)return <p className="yt-status">Search for a video to get started.</p>;
  return <DirectfinQuery key={term} client={client} query={term} onRemember={onRemember}/>;
}
function DirectfinQuery({client,query,onRemember}:{client:DirectfinYoutubeTransport;query:string;onRemember?:(query:string)=>void}) {
  const [page,setPage]=useState(1),[retry,setRetry]=useState(0);
  return <DirectfinPage key={`${page}:${retry}`} client={client} query={query} page={page} onPage={setPage} onRetry={()=>setRetry(n=>n+1)} onRemember={onRemember}/>;
}
function DirectfinPage({client,query,page,onPage,onRetry,onRemember}:{client:DirectfinYoutubeTransport;query:string;page:number;onPage:(page:number)=>void;onRetry:()=>void;onRemember?:(query:string)=>void}) {
  const [videos,setVideos]=useState<DirectfinSearchVideo[]>([]),[loading,setLoading]=useState(true),[error,setError]=useState(''),[selected,setSelected]=useState<DirectfinSearchVideo|null>(null),[playing,setPlaying]=useState<DirectfinSearchVideo|null>(null);
  useEffect(()=>{
    const controller=new AbortController();
    const timer=setTimeout(()=>{void client.search(query,page,controller.signal).then(rows=>{if(!controller.signal.aborted)setVideos(rows);},error=>{if(!controller.signal.aborted)setError(directfinDiagnosticMessage(error,'Directfin search failed.'));}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});},260);
    return()=>{clearTimeout(timer);controller.abort();};
  },[client,query,page]);
  return <>
    <p className="yt-status">Progressive MP4 playback is available. Adaptive playback and account libraries are not enabled yet.</p>
    {loading&&<p role="status">Loading…</p>}
    {error&&<div role="alert" className="yt-actions"><span>{error}</span><button className="yt-button" onClick={onRetry}>Retry</button></div>}
    {!loading&&!error&&!videos.length&&<p role="status">No videos to display.</p>}
    {!loading&&!error&&<div className="yt-grid">{videos.map(video=><article className="yt-card" key={video.id}>
      <button type="button" className="yt-card-play" aria-label={`Play ${video.title}`} onClick={()=>{onRemember?.(query);setPlaying(video);}}><DirectfinThumbnail client={client} id={video.id}/><strong>{video.title}</strong><small className="yt-author">{video.author}</small></button>
      <div className="yt-actions"><button className="yt-button yt-pill" onClick={()=>{onRemember?.(query);setSelected(video);}}>Details</button></div>
    </article>)}</div>}
    {!loading&&(page>1||videos.length>0)&&<div className="yt-actions"><button className="yt-button yt-pill" disabled={page<=1} onClick={()=>onPage(page-1)}>Previous</button><span aria-live="polite">{page}</span><button className="yt-button yt-pill" disabled={!!error||!videos.length||page>=100} onClick={()=>onPage(page+1)}>Next</button></div>}
    {selected&&<DirectfinDetails key={selected.id} client={client} video={selected} onClose={()=>setSelected(null)} onPlay={()=>{setSelected(null);setPlaying(selected);}}/>}
    {playing&&<DirectfinPlayer key={playing.id} client={client} video={playing} onClose={()=>setPlaying(null)}/>}
  </>;
}
function DirectfinThumbnail({client,id}:{client:DirectfinYoutubeTransport;id:string}) {
  const host=useRef<HTMLDivElement>(null);const [visible,setVisible]=useState(false),[src,setSrc]=useState('');
  useEffect(()=>{
    if(!host.current)return;
    if(typeof IntersectionObserver==='undefined'){setVisible(true);return;}
    const observer=new IntersectionObserver(entries=>{if(entries.some(e=>e.isIntersecting)){setVisible(true);observer.disconnect();}},{rootMargin:'100px'});
    observer.observe(host.current);return()=>observer.disconnect();
  },[]);
  useEffect(()=>{
    if(!visible)return;
    const controller=new AbortController();let objectUrl='';
    setSrc('');
    void client.thumbnail(id,controller.signal).then(blob=>{if(!controller.signal.aborted){objectUrl=URL.createObjectURL(blob);setSrc(objectUrl);}},()=>{});
    return()=>{controller.abort();if(objectUrl)URL.revokeObjectURL(objectUrl);};
  },[client,id,visible]);
  return <div ref={host} className="yt-thumbnail">{src&&<img src={src} alt="" decoding="async"/>}</div>;
}
function DirectfinDetails({client,video,onClose,onPlay}:{client:DirectfinYoutubeTransport;video:DirectfinSearchVideo;onClose:()=>void;onPlay:()=>void}) {
  const dialog=useRef<HTMLDialogElement>(null);const [description,setDescription]=useState(''),[loading,setLoading]=useState(true),[error,setError]=useState('');
  useEffect(()=>{
    const element=dialog.current,previous=document.activeElement;
    element?.showModal();
    return()=>{element?.close();if(previous instanceof HTMLElement&&previous.isConnected)previous.focus();};
  },[]);
  useEffect(()=>{
    const controller=new AbortController();
    void client.videoMetadata(video.id,controller.signal).then(value=>{
      if(controller.signal.aborted)return;
      const row=value&&typeof value==='object'?value as Record<string,unknown>:{};
      if(row.videoId!==video.id)throw Error('Unexpected video metadata');
      setDescription(typeof row.description==='string'?row.description.slice(0,12000):'');
    }).catch(error=>{if(!controller.signal.aborted)setError(directfinDiagnosticMessage(error,'Could not load video details.'));}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});
    return()=>controller.abort();
  },[client,video.id]);
  return <dialog ref={dialog} className="yt-dialog" aria-label="Video details" onCancel={e=>{e.preventDefault();onClose();}}><div className="yt-dialog-content"><div className="yt-heading"><h2>{video.title}</h2><button className="yt-button" autoFocus onClick={onClose}>Close</button></div><p>{video.author}</p>{loading&&<p role="status">Loading…</p>}{error&&<p role="alert">{error}</p>}{description&&<div className="yt-description yt-directfin-description" tabIndex={0} aria-label="Video description">{description}</div>}<div className="yt-actions"><button className="yt-button yt-pill" onClick={onPlay}>Play</button></div></div></dialog>;
}
