"use client";
import { useCallback, useEffect, useRef, useState } from "react";
import { ExternalLink, Maximize, Minimize, PictureInPicture2, RotateCw, Settings, X } from "lucide-react";
import { isProxiedDashRequest, type InvidiousYoutubeProvider, type YoutubeVideo } from "@/lib/youtube/provider";
import { YoutubeCheckpointQueue, youtubeCheckpoint, type YoutubeCheckpoint } from "@/lib/youtube/playbackHistory";
import { youtubeQualities, type YoutubeQuality } from "@/lib/youtube/quality";
import { useSponsorPolicy } from "@/lib/youtube/sponsorSync";
import { SponsorTracker, type SponsorPolicy } from "@/lib/youtube/sponsor";
import { YoutubeSponsorTimeline } from "./YoutubeSponsorTimeline";
import { YoutubeCommentsPanel } from "./YoutubeCommentsPanel";
import { readScopedYoutubePlaybackDefaults, saveScopedYoutubePlaybackDefaults, preferredYoutubeQuality, type KidsPlaybackScope } from "@/lib/youtube/playbackDefaults";
import "./youtube.css";
import "./youtube-web-player.css";

type Props = { provider: InvidiousYoutubeProvider; origin: string; video: YoutubeVideo; onClose: () => void;
  accountId?: string; profileId: string; kids: boolean;
  historyAvailable: boolean; initialPositionMs?: number; onCheckpoint?: (sample: YoutubeCheckpoint, first: boolean) => Promise<boolean> };
const fullscreenKey = "arvio.web.youtube.start-fullscreen.v1";

/** One playback session across retries. Never store resolved stream URLs. */
export function YoutubeWebPlayer({provider, origin, video, onClose, accountId, profileId, kids, historyAvailable, initialPositionMs = 0, onCheckpoint}: Props) {
  const kidsScope=kids?{account:accountId,profile:profileId}:undefined;
  const dialog = useRef<HTMLDialogElement>(null);
  const sponsor = useSponsorPolicy(accountId, profileId, kids);
  const [tracker] = useState(() => new SponsorTracker());
  const [sponsorAuto,setSponsorAuto] = useState(true);
  const [attempt, setAttempt] = useState(0);
  const [failure, setFailure] = useState("");
  const [syncFailed, setSyncFailed] = useState(false);
  const [startFullscreen, setStartFullscreen] = useState(false);
  const position = useRef(initialPositionMs);
  // A session opened without a trustworthy history snapshot must never overwrite
  // an unseen resume position if Cloud recovers while the video is playing.
  const [historyEnabled] = useState(() => historyAvailable && !video.live && Boolean(onCheckpoint));
  const checkpoint = useRef(onCheckpoint);
  checkpoint.current = onCheckpoint;
  const [queue] = useState(() => new YoutubeCheckpointQueue(async (sample, first) => {
    if (!checkpoint.current) return true;
    const ok = await checkpoint.current(sample, first);
    setSyncFailed(!ok);
    return ok;
  }, historyEnabled));
  useEffect(() => {
    try { setStartFullscreen(kidsScope?readScopedYoutubePlaybackDefaults(kidsScope).startFullscreen:localStorage.getItem(fullscreenKey) === "true"); } catch { /* optional device preference */ }
    const node = dialog.current;
    if (!node) return;
    const previous = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    if (!node.open) node.showModal();
    return () => {
      if (node.open) node.close();
      if (previous?.isConnected) previous.focus({preventScroll: true});
    };
  }, []);
  function rememberFullscreen(value: boolean) {
    setStartFullscreen(value);
    try { if(kidsScope)saveScopedYoutubePlaybackDefaults({...readScopedYoutubePlaybackDefaults(kidsScope),startFullscreen:value},false,kidsScope);else localStorage.setItem(fullscreenKey, String(value)); } catch { /* optional device preference */ }
  }
  return <dialog ref={dialog} className={`yt-web-player${failure ? " is-failure" : ""}`} aria-label={video.title}
    onCancel={event=>{event.preventDefault();if(!document.fullscreenElement)onClose();}} onKeyDown={event=>{
      if(event.key==="Escape"&&!document.fullscreenElement){event.preventDefault();event.stopPropagation();onClose();}
    }}>
    {failure ? <><header className="yt-heading"><h2>{video.title}</h2><button type="button" className="yt-button" autoFocus onClick={onClose}><X size={18}/>Close</button></header><div role="alert" className="yt-web-failure"><p>{failure}</p>
      <button type="button" className="yt-button" onClick={()=>{setFailure("");setAttempt(n=>n+1);}}><RotateCw size={16}/>Retry playback</button></div><div className="yt-actions"><a className="yt-button" href={provider.watchUrl(video)} target="_blank" rel="noopener noreferrer"><ExternalLink size={16}/>Open in Invidious</a></div></>
      : <DashSurface kidsScope={kidsScope} key={attempt} provider={provider} origin={origin} video={video} onFailure={setFailure}
          onClose={onClose} allowComments={!kids && !video.live} historyEnabled={historyEnabled} syncFailed={syncFailed} sponsorError={sponsor.error} position={position} queue={queue} sponsorPolicy={sponsor.policy} sponsorTracker={tracker} sponsorAuto={sponsorAuto} onSponsorAuto={setSponsorAuto} startFullscreen={startFullscreen} onStartFullscreen={rememberFullscreen}/>}
  </dialog>;
}

function DashSurface({kidsScope,provider, origin, video, onFailure, onClose, allowComments, historyEnabled, syncFailed, sponsorError, position, queue, sponsorPolicy, sponsorTracker, sponsorAuto, onSponsorAuto, startFullscreen, onStartFullscreen}: Pick<Props,"provider"|"origin"|"video"> & {
  kidsScope?: KidsPlaybackScope; onFailure: (message: string)=>void; onClose:()=>void; allowComments:boolean; historyEnabled:boolean; syncFailed:boolean; sponsorError?:string; position: {current: number}; queue: YoutubeCheckpointQueue;
  sponsorPolicy: SponsorPolicy; sponsorTracker: SponsorTracker; sponsorAuto: boolean; onSponsorAuto: (value:boolean)=>void;
  startFullscreen: boolean; onStartFullscreen: (value: boolean) => void;
}) {
  const element = useRef<HTMLVideoElement>(null);
  const surface = useRef<HTMLDivElement>(null);
  const selectQuality = useRef<(value: string)=>void>(()=>{});
  const autoFullscreen = useRef(startFullscreen);
  autoFullscreen.current = startFullscreen;
  const [ready, setReady] = useState(false);
  const [resolution, setResolution] = useState("");
  const [codec, setCodec] = useState("");
  const [qualities, setQualities] = useState<YoutubeQuality[]>([]);
  const [quality, setQuality] = useState("auto");
  const [controlError, setControlError] = useState("");
  const [fullscreen, setFullscreen] = useState(false);
  const [canFullscreen, setCanFullscreen] = useState(false);
  const [canPip, setCanPip] = useState(false);
  const [pip, setPip] = useState(false);
  const fullscreenAttempted = useRef(false);
  const fullscreenGestureAttempted = useRef(false);
  const [playing, setPlaying] = useState(false);
  const [controlsVisible, setControlsVisible] = useState(true);
  const [menuOpen, setMenuOpen] = useState(false);
  const [playbackDefaults] = useState(()=>readScopedYoutubePlaybackDefaults(kidsScope));
  const [commentsOpen, setCommentsOpen] = useState(playbackDefaults.showComments);
  const showComments = allowComments && commentsOpen && !fullscreen;
  const hideTimer = useRef<number | undefined>(undefined);
  const gear = useRef<HTMLButtonElement>(null);
  const revealOnly = useRef(false);
  const reveal = useCallback(() => {
    window.clearTimeout(hideTimer.current);
    setControlsVisible(true);
    if (playing && !menuOpen) hideTimer.current = window.setTimeout(() => {
      // Keep keyboard/remote focus visible; mouse clicks do not pin the overlay.
      if (!surface.current?.querySelector(".yt-overlay-controls :focus-visible, .yt-overlay-top :focus-visible")) setControlsVisible(false);
    }, 3000);
  }, [playing, menuOpen]);
  useEffect(() => { reveal(); return () => window.clearTimeout(hideTimer.current); }, [reveal]);
  function dismissMenu() { setMenuOpen(false); gear.current?.focus({preventScroll:true}); }

  async function enterFullscreen(automatic = false) {
    if (!surface.current?.requestFullscreen || !document.fullscreenEnabled || document.fullscreenElement) return;
    try { await surface.current.requestFullscreen(); } catch { if (!automatic) setControlError("Fullscreen is unavailable or was blocked by the browser."); }
  }
  async function toggleFullscreen() {
    setControlError("");
    try { if (document.fullscreenElement === surface.current) await document.exitFullscreen(); else await enterFullscreen(); }
    catch { setControlError("Could not change fullscreen mode."); }
  }
  async function togglePip() {
    const media = element.current;
    if (!media) return;
    setControlError("");
    try {
      if (document.pictureInPictureElement === media) await document.exitPictureInPicture();
      else await media.requestPictureInPicture();
    } catch { setControlError("Picture-in-picture is unavailable or was blocked by the browser."); }
  }
  useEffect(() => {
    const media = element.current;
    if (!media) return;
    const abort = new AbortController();
    let dispose: (()=>void) | undefined;
    let failed = false, started = false, completed = false;
    const fullscreenTarget = surface.current;
    const startMs = position.current;
    const sample = (ended = false) => {
      if (!started || video.live || media.seeking && !ended) return;
      const next = youtubeCheckpoint(media.currentTime, Number.isFinite(media.duration) ? media.duration : (video.durationSeconds ?? NaN), ended || completed);
      if (!next) return;
      position.current = next.positionMs;
      queue.submit(next);
    };
    const fail = (message: string) => {
      if (abort.signal.aborted || failed) return;
      sample(); failed = true;
      onFailure(message);
    };
    const timer = window.setTimeout(()=>fail("Playback timed out. Check the Invidious manifest and media proxy routes."), 45000);
    const size = () => { if(media.videoWidth && media.videoHeight) setResolution(`${media.videoWidth} × ${media.videoHeight}`); };
    const canPlay = () => { window.clearTimeout(timer); setReady(true); size(); };
    const mediaError = () => fail("The browser could not decode or load the media. Try Invidious directly.");
    const playing = () => {
      started = true; completed = false; setPlaying(true); sample();
      if (autoFullscreen.current && !fullscreenAttempted.current) { fullscreenAttempted.current = true; void enterFullscreen(true); }
    };
    const pause = () => { setPlaying(false); sample(); };
    const seeked = () => { completed = false; sample(); };
    const ended = () => { setPlaying(false); completed = true; sample(true); };
    const background = () => { if (document.hidden) sample(); };
    const pagehide = () => sample();
    const fsChanged = () => setFullscreen(document.fullscreenElement === surface.current);
    const pipChanged = () => setPip(document.pictureInPictureElement === media);
    const interval = window.setInterval(()=>{ if (!media.paused) sample(); },15000);
    setCanFullscreen(Boolean(document.fullscreenEnabled && surface.current?.requestFullscreen));
    setCanPip(Boolean(document.pictureInPictureEnabled && typeof media.requestPictureInPicture === "function"));
    media.addEventListener("canplay",canPlay);
    media.addEventListener("resize",size);
    media.addEventListener("error",mediaError);
    media.addEventListener("playing",playing);
    media.addEventListener("pause",pause);
    media.addEventListener("seeked",seeked);
    media.addEventListener("ended",ended);
    media.addEventListener("enterpictureinpicture",pipChanged);
    media.addEventListener("leavepictureinpicture",pipChanged);
    document.addEventListener("fullscreenchange",fsChanged);
    document.addEventListener("visibilitychange",background);
    window.addEventListener("pagehide",pagehide);
    void (async()=>{
      try {
        if(video.live) {
          const manifest = await provider.liveManifest(video, abort.signal);
          if(abort.signal.aborted || failed) return;
          const {default: Hls} = await import("hls.js");
          if(abort.signal.aborted || failed) return;
          if(!Hls.isSupported()) throw new Error("HLS Media Source Extensions unavailable");
          const engine = new Hls({xhrSetup: (xhr, url) => {
            if(!isProxiedDashRequest(origin,url)) {fail("HLS requested an unapproved media origin. Open Invidious directly.");throw new Error("Unapproved HLS origin");}
            xhr.withCredentials=false;
          },fetchSetup: (context, init) => {
            if(!isProxiedDashRequest(origin,context.url)) {fail("HLS requested an unapproved media origin. Open Invidious directly.");throw new Error("Unapproved HLS origin");}
            return new Request(context.url,{...init,credentials:"omit",redirect:"error"});
          }});
          dispose=()=>engine.destroy();
          engine.on(Hls.Events.ERROR,(_event,data)=>{if(data.fatal)fail("Live HLS playback failed. Check the manifest, media proxy and CORS.");});
          engine.on(Hls.Events.MANIFEST_PARSED,()=>{if(!abort.signal.aborted&&!failed)void media.play().catch(()=>{});});
          engine.attachMedia(media);engine.loadSource(manifest);
          return;
        }
        if(typeof MediaSource === "undefined" && !("ManagedMediaSource" in window)) throw new Error("This browser has no Media Source Extensions support");
        const manifest = await provider.dashManifest(video,abort.signal);
        if(abort.signal.aborted || failed) return;
        const dash = await import("dashjs");
        if(abort.signal.aborted || failed) return;
        const engine = dash.MediaPlayer().create();
        dispose = () => engine.destroy();
        engine.initialize(media,undefined,false);
        engine.addRequestInterceptor(async request => {
          if(!isProxiedDashRequest(origin,request.url)) {
            fail("DASH requested an unapproved media origin. Use the configured Invidious proxy or open Invidious directly.");
            throw new Error("Unapproved DASH request origin");
          }
          return request;
        });
        const refreshQuality = () => {
          if (abort.signal.aborted || failed) return;
          try {
            setQualities(youtubeQualities(engine.getRepresentationsByType("video")));
            const current = engine.getCurrentRepresentationForType("video");
            setCodec(youtubeQualities(current ? [current] : [])[0]?.label.split(" · ")[1] ?? "");
          } catch { /* playback still works if the representation list is not ready */ }
        };
        selectQuality.current = value => {
          if (abort.signal.aborted || failed) return;
          try {
            if (value === "auto") engine.updateSettings({streaming:{abr:{autoSwitchBitrate:{video:true}}}});
            else {
              const target = youtubeQualities(engine.getRepresentationsByType("video")).find(q=>q.id===value);
              if (!target) throw new Error("Representation no longer available");
              engine.updateSettings({streaming:{abr:{autoSwitchBitrate:{video:false}}}});
              engine.setRepresentationForTypeByIndex("video",target.index);
            }
            setQuality(value); setControlError("");
          } catch {
            try { engine.updateSettings({streaming:{abr:{autoSwitchBitrate:{video:true}}}}); } catch { /* engine closed */ }
            setQuality("auto"); setControlError("That quality is unavailable; automatic quality restored.");
          }
        };
        engine.on("error",()=>fail("DASH playback failed. Check the manifest, media proxy, CORS and browser codec support."));
        let defaultQualityApplied = false;
        engine.on("streamInitialized",()=>{
          refreshQuality();
          if(abort.signal.aborted || failed) return;
          if(!defaultQualityApplied){
            defaultQualityApplied=true;
            try {
              const preferred = preferredYoutubeQuality(playbackDefaults.quality, youtubeQualities(engine.getRepresentationsByType("video")));
              if(preferred) selectQuality.current(preferred.id);
            } catch { /* keep Auto if the browser has no compatible representation */ }
          }
          void media.play().catch(()=>{});
        });
        engine.on("qualityChangeRendered",refreshQuality);
        engine.attachSource(manifest, startMs / 1000);
      } catch {
        fail("Could not start proxied playback. Check the Invidious API, manifest, CORS and browser support.");
      }
    })();
    return () => {
      if (!failed) sample();
      abort.abort();
      window.clearTimeout(timer); window.clearInterval(interval);
      media.removeEventListener("canplay",canPlay);
      media.removeEventListener("resize",size);
      media.removeEventListener("error",mediaError);
      media.removeEventListener("playing",playing);
      media.removeEventListener("pause",pause);
      media.removeEventListener("seeked",seeked);
      media.removeEventListener("ended",ended);
      media.removeEventListener("enterpictureinpicture",pipChanged);
      media.removeEventListener("leavepictureinpicture",pipChanged);
      document.removeEventListener("fullscreenchange",fsChanged);
      document.removeEventListener("visibilitychange",background);
      window.removeEventListener("pagehide",pagehide);
      selectQuality.current = ()=>{};
      if (document.pictureInPictureElement === media) void document.exitPictureInPicture().catch(()=>{});
      if (fullscreenTarget && document.fullscreenElement === fullscreenTarget) void document.exitFullscreen().catch(()=>{});
      media.pause();
      try { dispose?.(); } finally { media.removeAttribute("src"); media.load(); }
    };
  }, [provider,origin,video,onFailure,position,queue]);
  const status = ready ? `${video.live ? "HLS · LIVE" : `DASH · ${quality === "auto" ? "Auto" : "Manual"}`}${resolution ? ` · ${resolution}` : ""}${codec ? ` · ${codec}` : ""}` : video.live ? "Loading proxied live HLS…" : "Loading proxied DASH…";
  return <div className={`yt-watch-layout${showComments ? " has-comments" : ""}`}><div className={`yt-web-surface${controlsVisible || menuOpen || !playing ? "" : " controls-hidden"}`} ref={surface}
    onPointerMove={reveal} onPointerDown={reveal} onFocusCapture={reveal} onBlurCapture={reveal} onKeyDown={event=>{
      reveal();
      if(event.key==="Escape"&&menuOpen){event.preventDefault();event.stopPropagation();dismissMenu();}
    }}>
    <video ref={element} controls={false} playsInline preload="metadata" aria-label={video.title} tabIndex={0}
      onClick={()=>{if(revealOnly.current){revealOnly.current=false;reveal();return;}const media=element.current;if(media?.paused)void media.play().catch(()=>setControlError("Press play again to start playback."));else media?.pause();}}
      onKeyDown={event=>{if(event.key===" "||event.key==="Enter"){event.preventDefault();const media=element.current;if(media?.paused)void media.play().catch(()=>{});else media?.pause();}}}
      onPointerDown={()=>{revealOnly.current=!controlsVisible;if(startFullscreen&&!fullscreenGestureAttempted.current){fullscreenGestureAttempted.current=true;void enterFullscreen(true);}}}/>
    <header className="yt-overlay-top"><h2>{video.title}</h2>{resolution&&<span className="yt-player-resolution">{resolution}</span>}<button type="button" className="yt-player-icon" aria-label="Close player" title="Close player" onClick={onClose}><X size={22}/></button></header>
    {!ready && <div className="yt-player-loading" role="status">{status}</div>}
    <div className="yt-overlay-bottom">
      <YoutubeSponsorTimeline mediaRef={element} policy={sponsorPolicy} videoId={video.id} live={video.live} tracker={sponsorTracker} auto={sponsorAuto} onAuto={onSponsorAuto}
        menuOpen={menuOpen} onNotice={reveal} settings={<>
          {!video.live&&<label>Quality <select aria-label="Video quality" value={quality} disabled={!ready || !qualities.length} onChange={event=>selectQuality.current(event.target.value)}>
            <option value="auto">Auto</option>{qualities.map(q=><option key={q.id} value={q.id}>{q.label}{qualities.filter(other=>other.label===q.label).length>1 ? ` · ${q.bitrate}` : ""}</option>)}
          </select></label>}
          {canFullscreen && <label><input type="checkbox" checked={startFullscreen} onChange={event=>onStartFullscreen(event.target.checked)}/> Start fullscreen</label>}
          {allowComments && <button type="button" className="yt-button" aria-expanded={commentsOpen} onClick={()=>{setCommentsOpen(value=>!value);dismissMenu();}}>{commentsOpen?"Hide comments":"Show comments"}</button>}
          <a className="yt-button" href={provider.watchUrl(video)} target="_blank" rel="noopener noreferrer"><ExternalLink size={16}/>Open in Invidious</a>
          <div className="yt-web-status">{status}</div>
          <span className="yt-web-status">{video.live?"Live · No resume or SponsorBlock":historyEnabled?"Playback history and resume enabled":"Playback history unavailable"}</span>
        </>} actions={<>
          <button ref={gear} type="button" className="yt-player-icon" aria-label="Playback settings" aria-expanded={menuOpen} title="Playback settings" onClick={()=>setMenuOpen(value=>!value)}><Settings size={20}/></button>
          {canPip && <button type="button" className="yt-player-icon" disabled={!ready} aria-label={pip?"Exit picture-in-picture":"Picture-in-picture"} title={pip?"Exit PiP":"Picture-in-picture"} onClick={()=>void togglePip()}><PictureInPicture2 size={20}/></button>}
          {canFullscreen && <button type="button" className="yt-player-icon" aria-label={fullscreen?"Exit fullscreen":"Fullscreen"} title={fullscreen?"Exit fullscreen":"Fullscreen"} onClick={()=>void toggleFullscreen()}>{fullscreen?<Minimize size={20}/>:<Maximize size={20}/>}</button>}
        </>}/>
      {controlError && <p className="yt-player-message" role="status">{controlError}</p>}
      {!video.live && !historyEnabled && <p className="yt-player-message" role="status">History was unavailable at startup. Progress will not be saved for this session; reopen after sync recovers.</p>}
      {syncFailed && <p className="yt-player-message" role="alert">Could not save YouTube playback progress. The next checkpoint will retry.</p>}
      {!video.live&&sponsorError&&<p className="yt-player-message" role="status">{sponsorError}</p>}
    </div>
  </div>{allowComments && commentsOpen && <YoutubeCommentsPanel key={video.id} provider={provider} video={video} hidden={fullscreen}
      onHide={()=>{setCommentsOpen(false);surface.current?.querySelector<HTMLButtonElement>('[aria-label="Playback settings"]')?.focus({preventScroll:true});}}/>}</div>;
}
