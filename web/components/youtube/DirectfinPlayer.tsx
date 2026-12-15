'use client';
import { useEffect, useRef, useState } from 'react';
import { directfinDiagnosticMessage, type DirectfinSearchVideo, type DirectfinYoutubeTransport } from '@/lib/youtube/directfinTransport';
import { directfinProgressiveFormats, type DirectfinProgressiveFormat } from '@/lib/youtube/directfinPlayback';
import { directfinDashAvailable, directfinDashGrants, directfinDashRequestAllowed } from '@/lib/youtube/directfinDash';
import { youtubeQualities, type YoutubeQuality } from '@/lib/youtube/quality';
import './youtube.css';

type PlaybackMode = 'dash' | 'progressive';
/** Static DASH + native MP4. No account writes or upstream fallback. */
export function DirectfinPlayer({client,video,onClose}:{client:DirectfinYoutubeTransport;video:DirectfinSearchVideo;onClose:()=>void}) {
  const dialog=useRef<HTMLDialogElement>(null), media=useRef<HTMLVideoElement>(null);
  const resume=useRef({time:0,play:true});
  const selectDash=useRef<(id:string)=>void>(()=>{});
  const [attempt,setAttempt]=useState(0),[formats,setFormats]=useState<DirectfinProgressiveFormat[]>([]),[index,setIndex]=useState(0),[loading,setLoading]=useState(true),[error,setError]=useState('');
  const [mode,setMode]=useState<PlaybackMode>('dash'),[dashAvailable,setDashAvailable]=useState(false),[dashQualities,setDashQualities]=useState<YoutubeQuality[]>([]),[dashQuality,setDashQuality]=useState('auto'),[status,setStatus]=useState(''),[notice,setNotice]=useState('');
  useEffect(()=>{
    const node=dialog.current, previous=document.activeElement;
    if(node&&!node.open)node.showModal();
    return()=>{if(node?.open)node.close();if(previous instanceof HTMLElement&&previous.isConnected)previous.focus({preventScroll:true});};
  },[]);
  useEffect(()=>{
    const controller=new AbortController();
    setLoading(true);setFormats([]);setDashAvailable(false);setIndex(0);setError('');setNotice('');
    void client.videoMetadata(video.id,controller.signal).then(value=>{
      if(controller.signal.aborted)return;
      const probe=document.createElement('video');
      const supported=directfinProgressiveFormats(value,video.id,client.origin).filter(row=>probe.canPlayType(row.type)!=='');
      const adaptive=(typeof MediaSource !== 'undefined'||'ManagedMediaSource' in window)&&directfinDashAvailable(value,video.id,client.origin);
      setFormats(supported);setDashAvailable(adaptive);
      if(!adaptive&&!supported.length){setError('No compatible DASH or progressive MP4 stream.');return;}
      setMode(adaptive?'dash':'progressive');
    }).catch(cause=>{if(!controller.signal.aborted)setError(directfinDiagnosticMessage(cause,'Could not load Directfin playback metadata.'));}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});
    return()=>controller.abort();
  },[client,video.id,attempt]);
  const stream=loading||error||mode!=='progressive'?undefined:formats[index];
  const adaptive=!loading&&!error&&mode==='dash'&&dashAvailable;
  useEffect(()=>{
    const node=media.current;if(!node||(!stream&&!adaptive))return;
    const controller=new AbortController();let active=true, failedOnce=false, ready=false;
    let dispose:(()=>void)|undefined;let manifestUrl:string|undefined;
    setDashQualities([]);setDashQuality('auto');setStatus(adaptive?'Loading DASH…':'Loading MP4…');
    const loaded=()=>{
      if(!active||failedOnce||ready)return;ready=true;clearTimeout(timer);
      const target=resume.current.time;
      if(Number.isFinite(target)&&target>0&&Number.isFinite(node.duration))node.currentTime=Math.min(target,Math.max(0,node.duration-0.1));
      if(resume.current.play)void node.play().catch(()=>{/* Native controls permit a manual play gesture. */});
      setStatus(adaptive?'DASH':'MP4');
    };
    const failed=()=>{
      if(!active||failedOnce)return;failedOnce=true;clearTimeout(timer);
      if(Number.isFinite(node.currentTime)&&node.currentTime>0)resume.current={time:node.currentTime,play:!node.paused};
      if(adaptive&&formats.length){setNotice('Adaptive playback unavailable. Using progressive MP4.');setMode('progressive');}
      else setError('Directfin media could not be played. Check browser support, CORS and proxy media routes, or retry for fresh grants.');
    };
    const timer=window.setTimeout(failed,45000);
    const size=()=>{if(active&&!failedOnce&&node.videoWidth&&node.videoHeight)setStatus(`${adaptive?'DASH':'MP4'} · ${node.videoHeight}p`);};
    node.addEventListener('loadedmetadata',loaded);node.addEventListener('error',failed);node.addEventListener('resize',size);
    if(stream){
      // Native media GET uses a resource-scoped grant, not the reusable API key.
      node.src=stream.url;node.load();
    } else {
      void (async()=>{
        try {
          const xml=await client.dashManifest(video.id,controller.signal);
          if(!active||failedOnce)return;
          const grants=directfinDashGrants(xml,client.origin);
          const dash=await import('dashjs');
          if(!active||failedOnce)return;
          const engine=dash.MediaPlayer().create();
          dispose=()=>engine.destroy();
          // The reusable key stays inside the transport. The engine only sees an
          // in-memory manifest and the signed URLs explicitly listed in that MPD.
          const source=URL.createObjectURL(new Blob([xml],{type:'application/dash+xml'}));manifestUrl=source;
          engine.initialize(node,undefined,false);
          engine.addRequestInterceptor(async request=>{
            if(!active||failedOnce||!directfinDashRequestAllowed(request.url,source,grants)){failed();throw new Error('Unapproved Directfin DASH request');}
            return request;
          });
          const refresh=()=>{if(active&&!failedOnce){try{setDashQualities(youtubeQualities(engine.getRepresentationsByType('video')));}catch{/* representations not ready */}}};
          selectDash.current=value=>{
            if(!active||failedOnce)return;
            try{
              if(value==='auto')engine.updateSettings({streaming:{abr:{autoSwitchBitrate:{video:true}}}});
              else{
                const target=youtubeQualities(engine.getRepresentationsByType('video')).find(row=>row.id===value);
                if(!target)throw new Error('Unavailable representation');
                engine.updateSettings({streaming:{abr:{autoSwitchBitrate:{video:false}}}});
                engine.setRepresentationForTypeByIndex('video',target.index);
              }
              setDashQuality(value);setNotice('');
            }catch{try{engine.updateSettings({streaming:{abr:{autoSwitchBitrate:{video:true}}}});}catch{/* engine closed */}setDashQuality('auto');setNotice('Quality unavailable; automatic quality restored.');}
          };
          engine.on('error',failed);engine.on('streamInitialized',refresh);engine.on('qualityChangeRendered',refresh);
          engine.attachSource(source);
        }catch{failed();}
      })();
    }
    return()=>{active=false;controller.abort();clearTimeout(timer);selectDash.current=()=>{};node.removeEventListener('loadedmetadata',loaded);node.removeEventListener('error',failed);node.removeEventListener('resize',size);try{dispose?.();}finally{if(manifestUrl)URL.revokeObjectURL(manifestUrl);node.pause();node.removeAttribute('src');node.load();}};
  },[stream,adaptive,client,video.id,formats]);
  function remember(){const node=media.current;if(node&&Number.isFinite(node.currentTime))resume.current={time:node.currentTime,play:!node.paused};}
  function choose(next:number){if(next===index||!formats[next])return;remember();setIndex(next);}
  function chooseMode(next:PlaybackMode){if(next===mode)return;remember();setNotice('');setMode(next);}
  function retry(){if(stream||adaptive)remember();else resume.current.play=true;setAttempt(n=>n+1);}
  const playing=Boolean(stream||adaptive);
  return <dialog ref={dialog} className="yt-dialog yt-directfin-player" aria-label={video.title} onCancel={e=>{e.preventDefault();if(!document.fullscreenElement)onClose();}}>
    <div className="yt-dialog-content"><div className="yt-heading"><h2>{video.title}</h2><button className="yt-button yt-pill" autoFocus onClick={onClose}>Close</button></div>
      <video ref={media} controls playsInline preload="metadata" aria-label="YouTube video player" hidden={!playing}/>
      {loading&&<p role="status">Loading playback…</p>}
      {error&&<div role="alert" className="yt-actions"><span>{error}</span><button className="yt-button yt-pill" onClick={retry}>Retry playback</button></div>}
      {notice&&<p role="status">{notice}</p>}
      {playing&&<div className="yt-actions"><span aria-live="polite">{status}</span>{dashAvailable&&formats.length>0&&<label>Playback <select value={mode} onChange={e=>chooseMode(e.target.value as PlaybackMode)}><option value="dash">Adaptive DASH</option><option value="progressive">Progressive MP4</option></select></label>}
        {adaptive?<label>Quality <select value={dashQuality} onChange={e=>selectDash.current(e.target.value)}><option value="auto">Auto</option>{dashQualities.map(row=><option key={row.id} value={row.id}>{row.label}</option>)}</select></label>:<label>Quality <select value={index} onChange={e=>choose(Number(e.target.value))}>{formats.map((row,i)=><option key={i} value={i}>{row.label}</option>)}</select></label>}
        <button className="yt-button yt-pill" onClick={retry}>Refresh stream</button></div>}
    </div>
  </dialog>;
}
