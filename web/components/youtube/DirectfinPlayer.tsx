'use client';
import { savePlayer } from '@/lib/youtube/settingsCloud';
import { useCallback, useEffect, useRef, useState } from 'react';
import { directfinDiagnosticMessage, type DirectfinSearchVideo, type DirectfinYoutubeTransport } from '@/lib/youtube/directfinTransport';
import { directfinProgressiveFormats, type DirectfinProgressiveFormat } from '@/lib/youtube/directfinPlayback';
import { directfinDashAvailable, directfinDashGrants, directfinDashRequestAllowed } from '@/lib/youtube/directfinDash';
import { youtubeQualities, type YoutubeQuality } from '@/lib/youtube/quality';
import { Maximize, Minimize, Settings, X } from 'lucide-react';
import { useAppPick } from '@/lib/store';
import { directfinOwner } from '@/lib/youtube/directfinConfig';
import { directfinCaptions, preferredDirectfinQuality, readDirectfinPlayerDefaults, saveDirectfinPlayerDefaults, readKidsDirectfinPlayerDefaults, saveKidsDirectfinPlayerDefaults, type DirectfinCaption, type DirectfinPlayerDefaults } from '@/lib/youtube/directfinFeatures';
import { useSponsorPolicy, saveSponsorCategories } from '@/lib/youtube/sponsorSync';
import { parseSponsorSegments, SponsorTracker, sponsorCategories, sponsorLabels, type SponsorCategory, type SponsorPolicy } from '@/lib/youtube/sponsor';
import { YoutubeSponsorTimeline } from './YoutubeSponsorTimeline';
import { useDirectfinProgress } from './useDirectfinProgress';
import { useDirectfinKidsProgress } from './useDirectfinKidsProgress';
import { DirectfinAccountActions } from './DirectfinAccountActions';
import './youtube.css';
import './youtube-web-player.css';

type PlaybackMode = 'dash' | 'progressive';
/** Static DASH + MP4, with adult-only account progress and no upstream fallback. */
export function DirectfinPlayer({client,video,onClose}:{client:DirectfinYoutubeTransport;video:DirectfinSearchVideo;onClose:()=>void}) {
  const dialog=useRef<HTMLDialogElement>(null), media=useRef<HTMLVideoElement>(null), surface=useRef<HTMLDivElement>(null);
  const {auth,activeProfile,profiles}=useAppPick('auth','activeProfile','profiles');
  const accountId=auth?.userId,profileId=activeProfile?.id??'',kids=activeProfile?.isKidsProfile===true;
  const owner=directfinOwner(activeProfile,profiles);
  const [defaults,setDefaults]=useState(()=>kids?readKidsDirectfinPlayerDefaults(accountId,profileId,owner):readDirectfinPlayerDefaults(accountId,owner));
  const initialDefaults=useRef(defaults);
  const [autoSkip,setAutoSkip]=useState(defaults.autoSkip),[tracker]=useState(()=>new SponsorTracker());
  const sponsor=useSponsorPolicy(accountId,profileId,kids);
  const [draftCategories,setDraftCategories]=useState<SponsorCategory[]|null>(null),[saving,setSaving]=useState(false),[settingsMessage,setSettingsMessage]=useState('');
  const [captions,setCaptions]=useState<DirectfinCaption[]>([]),[caption,setCaption]=useState(''),[captionNotice,setCaptionNotice]=useState('');
  const [captionLoading,setCaptionLoading]=useState(false),[menuOpen,setMenuOpen]=useState(false),[fullscreen,setFullscreen]=useState(false),[visible,setVisible]=useState(true),[paused,setPaused]=useState(true);
  const hideTimer=useRef<number|undefined>(undefined);
  const reveal=useCallback(()=>{setVisible(true);window.clearTimeout(hideTimer.current);hideTimer.current=window.setTimeout(()=>{const focus=document.activeElement;if(!surface.current?.contains(focus)||focus===media.current||!focus?.matches(':focus-visible'))setVisible(false);},3000);},[]);
  const loadSegments=useCallback(async(policy:SponsorPolicy,id:string,signal:AbortSignal)=>{
    if(!sponsor.ready||sponsor.error||!policy.categories.length)return [];
    return parseSponsorSegments(await client.sponsorSegments(id,signal),id,policy.categories);
  },[client,sponsor.ready,sponsor.error]);
  useEffect(()=>{
    const node=media.current,stage=surface.current;
    const sync=()=>{setFullscreen(document.fullscreenElement===stage);reveal();};
    const update=()=>{setPaused(node?.paused??true);reveal();};
    document.addEventListener('fullscreenchange',sync);node?.addEventListener('play',update);node?.addEventListener('pause',update);
    return()=>{document.removeEventListener('fullscreenchange',sync);node?.removeEventListener('play',update);node?.removeEventListener('pause',update);window.clearTimeout(hideTimer.current);if(stage&&document.fullscreenElement===stage)void document.exitFullscreen().catch(()=>{});};
  },[reveal]);
  useEffect(()=>{
    const controller=new AbortController();setCaptions([]);setCaption('');setCaptionNotice('');setCaptionLoading(true);
    void client.captionTracks(video.id,controller.signal).then(raw=>{
      if(controller.signal.aborted)return;
      const rows=directfinCaptions(raw);setCaptions(rows);
      const preferred=initialDefaults.current.caption;
      if(preferred)setCaption(rows.find(row=>row.language===preferred)?.label??'');
    }).catch(()=>{if(!controller.signal.aborted)setCaptionNotice('Caption tracks unavailable; playback continues.');}).finally(()=>{if(!controller.signal.aborted)setCaptionLoading(false);});
    return()=>controller.abort();
  },[client,video.id]);
  const resume=useRef({time:0,play:true});
  const accountResume=useDirectfinProgress(client,video.id,!!activeProfile&&!kids,media,resume);
  const kidsProgress=useDirectfinKidsProgress(accountId,profileId,video,kids,media,resume);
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
    void client.videoMetadata(video.id,controller.signal).then(async value=>{
      await Promise.all([accountResume.current,kidsProgress.initial.current]);
      if(controller.signal.aborted)return;
      const probe=document.createElement('video');
      const supported=directfinProgressiveFormats(value,video.id,client.origin).filter(row=>probe.canPlayType(row.type)!=='');
      const adaptive=(typeof MediaSource !== 'undefined'||'ManagedMediaSource' in window)&&directfinDashAvailable(value,video.id,client.origin);
      setFormats(supported);setDashAvailable(adaptive);
      const preferred=initialDefaults.current.height;
      if(preferred!==null){const i=supported.findIndex(row=>row.height>0&&row.height<=preferred);if(i>=0)setIndex(i);}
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
      if(resume.current.play)void node.play().catch(()=>{/* Overlay controls permit a manual play gesture. */});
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
          let preferenceApplied=false;
          engine.on('error',failed);engine.on('streamInitialized',()=>{
            refresh();if(!active||failedOnce||preferenceApplied)return;preferenceApplied=true;
            try{const preferred=preferredDirectfinQuality(initialDefaults.current,youtubeQualities(engine.getRepresentationsByType('video')));if(preferred)selectDash.current(preferred.id);}catch{/* keep Auto */}
          });engine.on('qualityChangeRendered',refresh);
          engine.attachSource(source);
        }catch{failed();}
      })();
    }
    return()=>{active=false;controller.abort();clearTimeout(timer);selectDash.current=()=>{};node.removeEventListener('loadedmetadata',loaded);node.removeEventListener('error',failed);node.removeEventListener('resize',size);try{dispose?.();}finally{if(manifestUrl)URL.revokeObjectURL(manifestUrl);node.pause();node.removeAttribute('src');node.load();}};
  },[stream,adaptive,client,video.id,formats]);
  // Attach a browser-owned VTT track only after the current source is ready.
  // Never hand an advertised caption URL or reusable key to the media engine.
  useEffect(()=>{
    const node=media.current,selected=captions.find(row=>row.label===caption);
    if(!node||(!stream&&!adaptive)||!selected)return;
    const controller=new AbortController();let objectUrl:string|undefined,track:HTMLTrackElement|undefined;
    setCaptionNotice('');
    const show=()=>{if(track&&!controller.signal.aborted)track.track.mode='showing';};
    const failed=()=>{if(!controller.signal.aborted)setCaptionNotice('Selected captions unavailable; playback continues.');};
    void client.captionTrack(video.id,selected.label,controller.signal).then(blob=>{
      if(controller.signal.aborted)return;
      objectUrl=URL.createObjectURL(blob);track=document.createElement('track');track.kind='subtitles';track.label=selected.label;track.srclang=selected.language||'und';track.src=objectUrl;
      track.addEventListener('load',show);track.addEventListener('error',failed);node.addEventListener('loadedmetadata',show);node.append(track);show();
    }).catch(failed);
    return()=>{controller.abort();node.removeEventListener('loadedmetadata',show);if(track){track.removeEventListener('load',show);track.removeEventListener('error',failed);track.track.mode='disabled';track.remove();}if(objectUrl)URL.revokeObjectURL(objectUrl);};
  },[client,video.id,caption,captions,stream,adaptive]);
  function toggleFullscreen(){
    const stage=surface.current;if(!stage)return;
    if(document.fullscreenElement===stage)void document.exitFullscreen().catch(()=>setSettingsMessage('Could not exit fullscreen.'));
    else if(stage.requestFullscreen)void stage.requestFullscreen().catch(()=>setSettingsMessage('Fullscreen unavailable.'));
  }
  async function persist(){try{await savePlayer({account:accountId,profile:profileId,adult:!kids},{quality:defaults.height},{...defaults,autoSkip});setSettingsMessage('Playback defaults saved.');}catch{setSettingsMessage('Could not save playback defaults.');}}
  function saveCategories(){if(kids||!sponsor.ready||sponsor.error||!draftCategories)return;setSaving(true);setSettingsMessage('');void saveSponsorCategories(accountId,profileId,false,draftCategories).then(()=>{setDraftCategories(null);setSettingsMessage('SponsorBlock categories saved.');},()=>setSettingsMessage('Could not save SponsorBlock categories.')).finally(()=>setSaving(false));}
  function remember(){const node=media.current;if(node&&Number.isFinite(node.currentTime))resume.current={time:node.currentTime,play:!node.paused};}
  function choose(next:number){if(next===index||!formats[next])return;remember();setIndex(next);}
  function chooseMode(next:PlaybackMode){if(next===mode)return;remember();setNotice('');setMode(next);}
  function retry(){if(stream||adaptive)remember();else resume.current.play=true;setAttempt(n=>n+1);}
  const playing=Boolean(stream||adaptive);
  const settings=<>
    {dashAvailable&&formats.length>0&&<label>Playback <select value={mode} onChange={e=>chooseMode(e.target.value as PlaybackMode)}><option value="dash">Adaptive DASH</option><option value="progressive">Progressive MP4</option></select></label>}
    {adaptive?<label>Quality <select value={dashQuality} onChange={e=>selectDash.current(e.target.value)}><option value="auto">Auto</option>{dashQualities.map(row=><option key={row.id} value={row.id}>{row.label}</option>)}</select></label>:<label>Quality <select value={index} onChange={e=>choose(Number(e.target.value))}>{formats.map((row,i)=><option key={i} value={i}>{row.label}</option>)}</select></label>}
    <label>Captions <select value={caption} disabled={captionLoading} onChange={e=>{setCaptionNotice('');setCaption(e.target.value);}}><option value="">Off</option>{captions.map(row=><option key={row.label} value={row.label}>{row.label}</option>)}</select></label>
    <button className="yt-player-action" type="button" onClick={retry}>Refresh stream</button>
    <><div className="yt-web-status">Defaults for this browser and profile</div>
      <label>Preferred quality <select value={defaults.height??'auto'} onChange={e=>setDefaults(v=>({...v,height:e.target.value==='auto'?null:Number(e.target.value)}))}><option value="auto">Auto</option>{[2160,1440,1080,720,480,360,240,144].map(q=><option key={q} value={q}>{q}p</option>)}</select></label>
      <label>Preferred codec <select value={defaults.codec} onChange={e=>setDefaults(v=>({...v,codec:e.target.value as DirectfinPlayerDefaults['codec']}))}>{['auto','H.264','VP9','AV1'].map(c=><option key={c} value={c}>{c}</option>)}</select></label>
      <label>Preferred captions <select value={defaults.caption} onChange={e=>setDefaults(v=>({...v,caption:e.target.value}))}><option value="">Off</option>{Array.from(new Set([defaults.caption,...captions.map(row=>row.language)].filter(Boolean))).map(lang=><option key={lang} value={lang}>{lang}</option>)}</select></label>
      {!kids&&<label><input type="checkbox" checked={autoSkip} onChange={e=>setAutoSkip(e.target.checked)}/> Auto skip SponsorBlock</label>}
      <button type="button" className="yt-player-action" onClick={persist}>Save playback defaults</button>
      </>
    {!kids&&<><div className="yt-web-status">SponsorBlock categories</div>
      {sponsorCategories.map(c=><label key={c}><input type="checkbox" disabled={!sponsor.ready||!!sponsor.error||saving} checked={(draftCategories??sponsor.policy.categories).includes(c)} onChange={e=>{const checked=e.target.checked;setDraftCategories(prior=>{const value=prior??sponsor.policy.categories;return checked?[...value,c]:value.filter(x=>x!==c);});}}/>{sponsorLabels[c]}</label>)}
      <button type="button" className="yt-player-action" disabled={!draftCategories||saving||!sponsor.ready||!!sponsor.error} onClick={saveCategories}>Save categories</button>
    </>}
    {settingsMessage&&<p role="status">{settingsMessage}</p>}
  </>;
  return <dialog ref={dialog} className="yt-dialog yt-directfin-player" aria-label={video.title} onCancel={e=>{e.preventDefault();if(menuOpen)setMenuOpen(false);else if(!document.fullscreenElement)onClose();}}>
    <div className="yt-dialog-content">
      <div ref={surface} className={`yt-web-surface yt-directfin-surface${fullscreen&&!visible&&!menuOpen&&!paused?' controls-hidden':''}`} onPointerMove={reveal} onPointerDown={reveal} onFocusCapture={reveal} onBlurCapture={reveal} onKeyDown={e=>{reveal();if(e.key==='Escape'&&menuOpen){e.preventDefault();e.stopPropagation();setMenuOpen(false);}}}>
        <video ref={media} controls={false} playsInline preload="metadata" aria-label="YouTube video player" tabIndex={0} hidden={!playing} onClick={()=>{const node=media.current;if(!visible&&fullscreen){reveal();return;}if(node?.paused)void node.play().catch(()=>{});else node?.pause();}} onKeyDown={e=>{if(e.key===' '||e.key==='Enter'){e.preventDefault();const node=media.current;if(node?.paused)void node.play().catch(()=>{});else node?.pause();}}}/>
        <header className="yt-overlay-top"><h2>{video.title}</h2><span className="yt-player-resolution" aria-live="polite">{status}</span><button type="button" className="yt-player-icon" autoFocus aria-label="Close player" title="Close player" onClick={onClose}><X size={22}/></button></header>
        {loading&&<div className="yt-player-loading" role="status">Loading playback…</div>}
        {playing&&<div className="yt-overlay-bottom"><YoutubeSponsorTimeline mediaRef={media} policy={sponsor.policy} videoId={video.id} tracker={tracker} auto={autoSkip} onAuto={setAutoSkip} showAutoToggle={false} loadSegments={loadSegments} live={false} menuOpen={menuOpen} settings={settings} onNotice={reveal} actions={<><button type="button" className="yt-player-icon" aria-label="Playback settings" aria-expanded={menuOpen} onClick={()=>setMenuOpen(v=>!v)}><Settings size={20}/></button>{typeof document!=='undefined'&&document.fullscreenEnabled&&<button type="button" className="yt-player-icon" aria-label={fullscreen?'Exit fullscreen':'Fullscreen'} onClick={toggleFullscreen}>{fullscreen?<Minimize size={20}/>:<Maximize size={20}/>}</button>}</>}/>
          {captionNotice&&<p className="yt-player-message" role="status">{captionNotice}</p>}{sponsor.error&&<p className="yt-player-message" role="status">{sponsor.error}</p>}{kidsProgress.error&&<p className="yt-player-message" role="status">{kidsProgress.error}</p>}{notice&&<p className="yt-player-message" role="status">{notice}</p>}
        </div>}
      </div>
      <DirectfinAccountActions client={client} video={video}/>
      {error&&<div role="alert" className="yt-actions"><span>{error}</span><button className="yt-button yt-pill" onClick={retry}>Retry playback</button></div>}
    </div>
  </dialog>;
}
