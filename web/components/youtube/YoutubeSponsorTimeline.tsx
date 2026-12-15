"use client";
import {useEffect,useMemo,useRef,useState,type RefObject,type ReactNode} from 'react';
import {Play,Pause,Volume2,VolumeX} from 'lucide-react';
import {loadSponsorSegments,sponsorColors,sponsorLabels,sponsorMarkers,sponsorWindows,SponsorTracker,type SponsorPolicy,type SponsorSegment} from '@/lib/youtube/sponsor';
const format=(seconds:number)=>{const s=Math.max(0,Math.floor(seconds||0)),m=Math.floor(s/60);return m>=60?`${Math.floor(m/60)}:${String(m%60).padStart(2,'0')}:${String(s%60).padStart(2,'0')}`:`${m}:${String(s%60).padStart(2,'0')}`;};
export function YoutubeSponsorTimeline({mediaRef,policy,videoId,tracker,auto,onAuto,live,menuOpen,settings,actions,onNotice,loadSegments,showAutoToggle=true}:{mediaRef:RefObject<HTMLVideoElement|null>;policy:SponsorPolicy;videoId:string;tracker:SponsorTracker;auto:boolean;onAuto:(value:boolean)=>void;live:boolean;menuOpen:boolean;settings:ReactNode;actions:ReactNode;onNotice:()=>void;loadSegments?:typeof loadSponsorSegments;showAutoToggle?:boolean}){
  const [segmentResult,setSegmentResult]=useState<{key:string;segments:SponsorSegment[]}>({key:'',segments:[]}),[error,setError]=useState('');
  const [time,setTime]=useState(0),[duration,setDuration]=useState(0),[paused,setPaused]=useState(true),[volume,setVolume]=useState(1),[muted,setMuted]=useState(false),[seekable,setSeekable]=useState(false),[notice,setNotice]=useState(''),[undoable,setUndoable]=useState(false);
  const noticeUntil=useRef(0);
  const policyKey=JSON.stringify(policy);
  useEffect(()=>{const controller=new AbortController();setSegmentResult({key:policyKey,segments:[]});setError('');
    if(live)return()=>controller.abort();
    void (loadSegments??loadSponsorSegments)(policy,videoId,controller.signal).then(value=>{if(!controller.signal.aborted)setSegmentResult({key:policyKey,segments:value});},()=>{if(!controller.signal.aborted)setError('SponsorBlock unavailable; playback continues.');});
    return()=>controller.abort();
    // The serialized policy is stable across identical Cloud refreshes.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  },[policyKey,videoId,live,loadSegments]);
  const markers=useMemo(()=>sponsorMarkers(segmentResult.key===policyKey?segmentResult.segments:[],duration*1000),[segmentResult,policyKey,duration]);
  const windows=useMemo(()=>sponsorWindows(markers),[markers]);
  const seek=(seconds:number)=>{const media=mediaRef.current;if(!media||!Number.isFinite(media.duration)||!media.seekable.length)return;try{media.currentTime=Math.max(0,Math.min(media.duration,seconds));}catch{/* not seekable yet */}};
  const skip=(automatic:boolean)=>{const media=mediaRef.current;if(!media||!media.seekable.length||media.seeking||media.ended)return;
    const target=tracker.skip(media.currentTime*1000,windows,automatic);if(target===undefined)return;
    seek(target/1000);setUndoable(true);setNotice('Segment skipped');noticeUntil.current=Date.now()+3000;onNotice();};
  useEffect(()=>{const media=mediaRef.current;if(!media)return;
    const update=()=>{setTime(media.currentTime);setDuration(Number.isFinite(media.duration)?media.duration:0);setPaused(media.paused);setVolume(media.volume);setMuted(media.muted);setSeekable(media.seekable.length>0);setUndoable(tracker.last!==null);};
    const tick=()=>{update();if(auto&&!media.paused&&!media.seeking&&media.readyState>=2)skip(true);if(noticeUntil.current&&Date.now()>noticeUntil.current){noticeUntil.current=0;setNotice('');}};
    const events=['timeupdate','durationchange','loadedmetadata','progress','play','pause','volumechange','seeked','ended'];events.forEach(e=>media.addEventListener(e,update));update();const timer=window.setInterval(tick,150);
    return()=>{clearInterval(timer);events.forEach(e=>media.removeEventListener(e,update));};
    // eslint-disable-next-line react-hooks/exhaustive-deps
  },[mediaRef,auto,windows,tracker,onNotice]);
  const active=tracker.active(time*1000,windows);
  return <div className="yt-sponsor-timeline">
    {notice&&<span className="yt-player-notice" role="status">{notice}</span>}
    <div className="yt-overlay-controls">
      {menuOpen&&<div className="yt-settings-panel" role="group" aria-label="Playback settings">
        {settings}
        {!live&&!!markers.length&&<>{showAutoToggle&&<label><input type="checkbox" checked={auto} onChange={e=>onAuto(e.target.checked)}/>Auto skip</label>}
          <div className="yt-sponsor-legend">{Array.from(new Set(markers.map(m=>m.category))).map(c=><span key={c} style={{color:sponsorColors[c]}}>{sponsorLabels[c]}</span>)}</div></>}
      </div>}
      {!live&&<div className="yt-sponsor-track" dir="ltr">
        <div className="yt-sponsor-rail" aria-hidden="true">
          <div className="yt-sponsor-played" style={{width:`${duration?Math.min(100,time/duration*100):0}%`}}/>
          {markers.map((s,i)=><span key={`${s.startMs}:${s.endMs}:${s.category}:${i}`} title={sponsorLabels[s.category]} style={{left:`${s.startMs/duration/10}%`,width:`${(s.endMs-s.startMs)/duration/10}%`,background:sponsorColors[s.category]}}/>)}
        </div>
        <input aria-label="Seek video" type="range" min={0} max={duration||1} step={0.1} value={Math.min(time,duration||1)} disabled={!seekable||!duration} onChange={e=>{seek(Number(e.target.value));setTime(Number(e.target.value));}}/>
      </div>}
      <div className="yt-web-controls yt-sponsor-buttons">
        <button className="yt-player-icon" type="button" aria-label={paused?'Play':'Pause'} title={paused?'Play':'Pause'} onClick={()=>{const media=mediaRef.current;if(!media)return;if(media.paused)void media.play().catch(()=>setError('Press play again to start playback.'));else media.pause();}}>{paused?<Play size={22}/>:<Pause size={22}/>}</button>
        <button className="yt-player-icon" type="button" aria-label={muted?'Unmute':'Mute'} title={muted?'Unmute':'Mute'} onClick={()=>{const media=mediaRef.current;if(media)media.muted=!media.muted;}}>{muted?<VolumeX size={20}/>:<Volume2 size={20}/>}</button>
        <input className="yt-player-volume" aria-label="Volume" type="range" min={0} max={1} step={0.05} value={muted?0:volume} onChange={e=>{const media=mediaRef.current;if(media){media.volume=Number(e.target.value);media.muted=false;}}}/>
        <span className="yt-player-time">{live?'LIVE':`${format(time)} / ${format(duration)}`}</span>
        <span className="yt-player-spacer"/>
        {!live&&!!markers.length&&<><button className="yt-player-action" type="button" disabled={!active||!seekable} onClick={()=>skip(false)}>Skip segment</button><button className="yt-player-action" type="button" disabled={!undoable||!seekable} onClick={()=>{const from=tracker.undo();if(from!==null)seek(from/1000);setUndoable(false);setNotice('Skip undone');noticeUntil.current=Date.now()+3000;onNotice();}}>Undo skip</button></>}
        {actions}
      </div>
    </div>
    {error&&<p className="yt-player-message" role="status">{error}</p>}
  </div>;
}
